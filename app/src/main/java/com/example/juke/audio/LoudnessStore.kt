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
 * Values are only written from full on-device plays of the exact file that was heard; nothing here is
 * ever sent anywhere else.
 */
class LoudnessStore(private val context: Context) {

    private val prefs = context.getSharedPreferences("track_loudness", Context.MODE_PRIVATE)
    private val map = ConcurrentHashMap<String, Loudness>()
    private val hints = ConcurrentHashMap<String, Float>()
    private val offsets = ConcurrentHashMap<String, Float>()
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
                val e = parse(value as? String) ?: continue
                when {
                    key.startsWith(HINT) -> hints[key.removePrefix(HINT)] = e.lufs
                    key.startsWith(OFFSET) -> offsets[key.removePrefix(OFFSET)] = e.lufs
                    else -> map[key] = e
                }
            }
            libraryTargetLufs = GainPlanner.libraryTarget(map.values.map { it.lufs })
            onChanged?.invoke()
        }
    }

    operator fun get(mediaId: String): Loudness? = map[mediaId]

    /**
     * YouTube's loudness by video id (or by media id, once copied there), used until the song has
     * been measured on this device.
     */
    fun hint(videoId: String): Loudness? = hints[videoId]?.let { Loudness(it, null) }

    /** The user's own +/- dB for one song, on top of normalization. */
    fun offset(mediaId: String): Float = offsets[mediaId] ?: 0f

    fun setOffset(mediaId: String, db: Float) {
        val v = db.coerceIn(-12f, 12f)
        if (v == 0f) offsets.remove(mediaId) else offsets[mediaId] = v
        io.execute { prefs.edit { if (v == 0f) remove(OFFSET + mediaId) else putString(OFFSET + mediaId, "$v|") } }
    }

    fun recordHint(videoId: String, lufs: Float) {
        if (lufs !in -70f..5f || hints[videoId] == lufs) return
        hints[videoId] = lufs
        io.execute { prefs.edit { putString(HINT + videoId, "$lufs|") } }
    }

    fun record(mediaId: String, result: LoudnessResult) {
        io.execute {
            val e = Loudness(result.integratedLufs, result.peakDb)
            map[mediaId] = e
            prefs.edit { putString(mediaId, "${e.lufs}|${e.peakDb}") }
            libraryTargetLufs = GainPlanner.libraryTarget(map.values.map { it.lufs })
            onChanged?.invoke()
        }
    }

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
    }
}
