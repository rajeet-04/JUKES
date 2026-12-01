package com.example.juke.audio

import kotlin.math.max
import kotlin.math.min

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

    /** Library target: median of the measured tracks, clamped; default until enough samples. */
    fun libraryTarget(measured: Collection<Float>): Float {
        if (measured.size < MIN_SAMPLES_FOR_MEDIAN) return DEFAULT_TARGET_LUFS
        val sorted = measured.sorted()
        val mid = sorted.size / 2
        val median = if (sorted.size % 2 == 0) (sorted[mid - 1] + sorted[mid]) / 2f else sorted[mid]
        return median.coerceIn(MIN_TARGET_LUFS, MAX_TARGET_LUFS)
    }
}

/** User-facing level presets, offsets from the adaptive library target. */
enum class LoudnessLevel(val offsetDb: Float) { QUIET(-4f), BALANCED(0f), LOUD(3f) }
