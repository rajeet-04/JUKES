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

    data class Entry(val lufs: Float, val peakDb: Float)

    private val prefs = context.getSharedPreferences("track_loudness", Context.MODE_PRIVATE)
    private val map = ConcurrentHashMap<String, Entry>()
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
                parse(value as? String)?.let { map[key] = it }
            }
            libraryTargetLufs = GainPlanner.libraryTarget(map.values.map { it.lufs })
            onChanged?.invoke()
        }
    }

    operator fun get(mediaId: String): Entry? = map[mediaId]

    fun record(mediaId: String, result: LoudnessResult) {
        io.execute {
            val e = Entry(result.integratedLufs, result.peakDb)
            map[mediaId] = e
            prefs.edit { putString(mediaId, "${e.lufs}|${e.peakDb}") }
            libraryTargetLufs = GainPlanner.libraryTarget(map.values.map { it.lufs })
            onChanged?.invoke()
        }
    }

    private fun parse(s: String?): Entry? {
        val parts = s?.split('|') ?: return null
        if (parts.size < 2) return null
        val lufs = parts[0].toFloatOrNull() ?: return null
        val peak = parts[1].toFloatOrNull() ?: return null
        return Entry(lufs, peak)
    }
}
