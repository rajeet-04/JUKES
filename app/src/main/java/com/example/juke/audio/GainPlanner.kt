package com.example.juke.audio

import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Turns a track's measured loudness into one static gain for the whole track.
 *
 * Cuts are always allowed. Boosts stop where the track's peak would pass -1 dBFS, so normalization
 * never needs a limiter or compressor: a quiet, dynamic track that can't reach the target stays a
 * little quiet instead of being squashed.
 */
object GainPlanner {
    const val PEAK_CEILING_DB = -1f
    const val DEFAULT_TARGET_LUFS = -14f
    const val MIN_TARGET_LUFS = -18f
    const val MAX_TARGET_LUFS = -10f
    /** Measurements needed before the library median replaces the default target. */
    const val MIN_SAMPLES_FOR_MEDIAN = 20
    /** Fewest songs that count as an album (in the queue or played from the album page). */
    const val MIN_ALBUM_SIZE = 3

    fun gainDb(lufs: Float?, peakDb: Float?, targetLufs: Float, allowBoost: Boolean): Float {
        if (lufs == null || lufs.isNaN()) return 0f
        var g = targetLufs - lufs
        if (g > 0f) {
            if (!allowBoost) g = 0f
            val headroom = if (peakDb != null) PEAK_CEILING_DB - peakDb else 0f
            g = min(g, max(headroom, 0f))
        }
        return g.coerceIn(-15f, 12f)
    }

    /**
     * Loudness of an album from its tracks: the energy mean (what BS.1770 would give for the album
     * played through), so a quiet interlude doesn't drag the album gain up.
     */
    fun albumLufs(tracks: Collection<Float>): Float? {
        if (tracks.isEmpty()) return null
        val energy = tracks.sumOf { 10.0.pow(it / 10.0) } / tracks.size
        return (10.0 * log10(energy)).toFloat()
    }

    /**
     * The whole decision for one song: album gain when [album] is given and at least half of it (and
     * two songs) is known, else the song's own; then the user's per-song offset. A positive offset
     * may use the song's headroom but never pushes peaks past the ceiling when the peak is known.
     */
    fun plan(self: Loudness?, album: List<Loudness?>?, targetLufs: Float, allowBoost: Boolean, userOffsetDb: Float = 0f): Float {
        var lufs = self?.lufs
        var peak = self?.peakDb
        if (album != null) {
            val known = album.filterNotNull()
            if (known.size >= 2 && known.size * 2 >= album.size) {
                lufs = albumLufs(known.map { it.lufs })
                // Boosting the album is safe only if every song's peak is known.
                peak = if (known.size == album.size && known.all { it.peakDb != null }) known.maxOf { it.peakDb!! } else null
            }
        }
        val base = gainDb(lufs, peak, targetLufs, allowBoost)
        var g = base + userOffsetDb
        if (userOffsetDb > 0f && peak != null) g = min(g, max(base, PEAK_CEILING_DB - peak))
        return g.coerceIn(-20f, 12f)
    }

    /**
     * The album for [plan] when the album is played from its own page: the songs of it with a known
     * loudness, padded with unknowns up to the album's [size]. Null when it is too short to count as one.
     */
    fun albumList(known: Collection<Loudness>, size: Int): List<Loudness?>? {
        val n = maxOf(size, known.size)
        if (n < MIN_ALBUM_SIZE) return null
        return known.toList() + List(n - known.size) { null }
    }

    /** Library target: median of the measured tracks, clamped; default until enough samples. */
    fun libraryTarget(measured: Collection<Float>): Float {
        if (measured.size < MIN_SAMPLES_FOR_MEDIAN) return DEFAULT_TARGET_LUFS
        val sorted = measured.sorted()
        val mid = sorted.size / 2
        val median = if (sorted.size % 2 == 0) (sorted[mid - 1] + sorted[mid]) / 2f else sorted[mid]
        return median.coerceIn(MIN_TARGET_LUFS, MAX_TARGET_LUFS)
    }
}

/** A song's integrated loudness; [peakDb] is null for YouTube's figure (no peak), meaning "never boost". */
data class Loudness(val lufs: Float, val peakDb: Float?)

/** User-facing level presets, offsets from the adaptive library target. */
enum class LoudnessLevel(val offsetDb: Float) { QUIET(-4f), BALANCED(0f), LOUD(3f) }

/** Track: each song at the target. Album: one gain for an album played in order. Auto: album when not shuffled. */
enum class LoudnessMode { AUTO, TRACK, ALBUM }

/**
 * The song the audio pipeline is about to play. [albumRun] lists it and its neighbours in the queue
 * that belong to the same album (3 or more in a row), in queue order; null otherwise.
 */
data class TrackRef(
    val mediaId: String,
    val uri: String?,
    val albumRun: List<TrackRef>? = null,
    /** The song's album (Spotify album id), when known. */
    val albumKey: String? = null,
)
