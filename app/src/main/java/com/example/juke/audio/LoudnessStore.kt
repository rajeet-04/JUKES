package com.example.juke.audio

import android.content.Context
import androidx.core.content.edit
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Measured loudness per track (key = media id), kept in its own SharedPreferences file rather
 * than the music database, so this feature never needs a schema bump.
 *
 * Everything is loaded into memory once on a background thread; the audio thread only ever reads
 * the map. A track played before the load finishes gets 0 dB (left alone), same as an unmeasured one.
 *
 * Measured values are only written from full on-device plays of the exact file that was heard; hints
 * come from the server (its own measurement of the file, or YouTube's figure). Nothing here is ever
 * sent anywhere else.
 */
class LoudnessStore(private val context: Context) {

    private val prefs = context.getSharedPreferences("track_loudness", Context.MODE_PRIVATE)
    private val map = ConcurrentHashMap<String, Loudness>()
    private val hints = ConcurrentHashMap<String, Loudness>()
    private val offsets = ConcurrentHashMap<String, Float>()
    /** Media id -> the backend video its saved file was downloaded from. */
    private val links = ConcurrentHashMap<String, String>()
    /** Album key -> media ids of its songs with a measurement or a hint. */
    private val albums = ConcurrentHashMap<String, MutableSet<String>>()
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "loudness-store").apply { isDaemon = true } }

    /** Adaptive target before the user's level offset: median of the measured library. */
    @Volatile var libraryTargetLufs: Float = GainPlanner.DEFAULT_TARGET_LUFS
        private set

    /** Called after the initial load and after each new measurement. */
    @Volatile var onChanged: (() -> Unit)? = null

    val measuredCount: Int get() = map.size


    /** Load the stored values in the background; [onChanged] fires when done. Call once. */
    fun load() {
        io.execute {
            // Gains the old stable-volume AGC remembered per track; meaningless for static normalization.
            context.deleteSharedPreferences("agc_gains")
            for ((key, value) in prefs.all) {
                val s = value as? String
                if (key.startsWith(LINK)) { if (s != null) links[key.removePrefix(LINK)] = s; continue }
                val e = parse(s) ?: continue
                when {
                    key.startsWith(HINT) -> { val id = key.removePrefix(HINT); hints[id] = e; addToAlbum(id, albumOf(s)) }
                    key.startsWith(OFFSET) -> offsets[key.removePrefix(OFFSET)] = e.lufs
                    else -> { map[key] = e; addToAlbum(key, albumOf(s)) }
                }
            }
            libraryTargetLufs = GainPlanner.libraryTarget(map.values.map { it.lufs })
            onChanged?.invoke()
        }
    }

    operator fun get(mediaId: String): Loudness? = map[mediaId]

    /**
     * The server's loudness by video id (or by media id, once copied there), used until the song has
     * been measured on this device. Its peak is null for YouTube's figure.
     */
    fun hint(videoId: String): Loudness? = hints[videoId]

    /** The backend video a saved file of [mediaId] came from, if it came from the backend. */
    fun videoOf(mediaId: String): String? = links[mediaId]

    /**
     * Remember which backend video [mediaId]'s saved file came from; null (another source supplied
     * the file) forgets it, since the server's figure would then describe a different file.
     */
    fun link(mediaId: String, videoId: String?) {
        if (links[mediaId] == videoId) return
        if (videoId == null) links.remove(mediaId) else links[mediaId] = videoId
        io.execute { prefs.edit { if (videoId == null) remove(LINK + mediaId) else putString(LINK + mediaId, videoId) } }
    }

    /** Videos of saved songs that are not measured on this device and have no server figure with a peak. */
    fun videosNeedingServerFigure(): List<String> =
        links.entries.filter { (mediaId, videoId) -> map[mediaId] == null && hints[videoId]?.peakDb == null }
            .map { it.value }.distinct()

    /** The user's own +/- dB for one song, on top of normalization. */
    fun offset(mediaId: String): Float = offsets[mediaId] ?: 0f

    fun setOffset(mediaId: String, db: Float) {
        val v = db.coerceIn(-12f, 12f)
        if (v == 0f) offsets.remove(mediaId) else offsets[mediaId] = v
        io.execute { prefs.edit { if (v == 0f) remove(OFFSET + mediaId) else putString(OFFSET + mediaId, "$v|") } }
    }

    fun recordHint(id: String, lufs: Float, peakDb: Float? = null, albumKey: String? = null) {
        val e = Loudness(lufs, peakDb)
        if (lufs !in -70f..5f || hints[id] == e) return
        hints[id] = e
        addToAlbum(id, albumKey)
        io.execute { prefs.edit { putString(HINT + id, "$lufs|${peakDb ?: ""}|${albumKey.orEmpty()}") } }
    }

    fun record(mediaId: String, result: LoudnessResult, albumKey: String? = null) {
        io.execute {
            val e = Loudness(result.integratedLufs, result.peakDb)
            map[mediaId] = e
            addToAlbum(mediaId, albumKey)
            prefs.edit { putString(mediaId, "${e.lufs}|${e.peakDb}|${albumKey.orEmpty()}") }
            libraryTargetLufs = GainPlanner.libraryTarget(map.values.map { it.lufs })
            onChanged?.invoke()
        }
    }

    /** Known loudness of every song of [albumKey], measured or YouTube's, by media id. */
    fun albumSongs(albumKey: String): Map<String, Loudness> =
        albums[albumKey].orEmpty().mapNotNull { id -> (map[id] ?: hint(id))?.let { id to it } }.toMap()

    private fun addToAlbum(id: String, albumKey: String?) {
        if (!albumKey.isNullOrEmpty()) albums.getOrPut(albumKey) { ConcurrentHashMap.newKeySet() }.add(id)
    }

    /** Stored as "lufs|peak|album"; the album part is missing in values saved before it existed. */
    private fun albumOf(s: String?): String? = s?.split('|')?.getOrNull(2)?.takeIf { it.isNotEmpty() }

    private fun parse(s: String?): Loudness? {
        val parts = s?.split('|') ?: return null
        if (parts.size < 2) return null
        val lufs = parts[0].toFloatOrNull() ?: return null
        return Loudness(lufs, parts[1].toFloatOrNull())
    }

    private companion object {
        /** Key prefix for YouTube's figures; measured entries are keyed by media id. */
        const val HINT = "yt:"
        /** Key prefix for per-song user offsets (dB stored in the lufs slot). */
        const val OFFSET = "o:"
        /** Key prefix for media id -> backend video id of its saved file. */
        const val LINK = "v:"
    }
}
