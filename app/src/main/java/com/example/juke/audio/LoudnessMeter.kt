package com.example.juke.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.tan

/** Integrated loudness (LUFS) and sample peak (dBFS) of one measured track. */
data class LoudnessResult(val integratedLufs: Float, val peakDb: Float, val measuredSeconds: Float)

/**
 * ITU-R BS.1770-4 integrated loudness meter (the EBU R128 / LUFS measure), fed one frame at a time.
 *
 * K-weighting (high shelf + high-pass, coefficients derived for any sample rate as in libebur128),
 * 400 ms blocks with 75% overlap built from 100 ms sub-blocks, absolute gate at -70 LUFS and
 * relative gate 10 LU below the absolute-gated level. Only block energies are kept (one float per
 * 100 ms, ~10 KB for a 4 minute track), so the integrated value is computed once at the end.
 *
 * Not thread-safe; the caller owns synchronization.
 */
class LoudnessMeter(sampleRate: Int, private val channels: Int) {

    private val subBlockFrames = max(1, sampleRate / 10)
    private val rate = sampleRate

    // Biquad coefficients: stage 1 (shelf) and stage 2 (high-pass)
    private val s1b0: Double; private val s1b1: Double; private val s1b2: Double
    private val s1a1: Double; private val s1a2: Double
    private val s2a1: Double; private val s2a2: Double

    // Per-channel filter state: s1 x1,x2,y1,y2 then s2 x1,x2,y1,y2
    private val st = DoubleArray(channels * 8)

    private var subEnergy = 0.0
    private var subFrames = 0
    private val lastSubs = DoubleArray(4)
    private var subCount = 0
    private var blocks = FloatArray(1024)
    private var blockCount = 0
    private var peak = 0f
    private var frames = 0L

    init {
        var f0 = 1681.974450955533
        val g = 3.999843853973347
        var q = 0.7071752369554196
        var k = tan(PI * f0 / sampleRate)
        val vh = 10.0.pow(g / 20.0)
        val vb = vh.pow(0.4996667741545416)
        var a0 = 1.0 + k / q + k * k
        s1b0 = (vh + vb * k / q + k * k) / a0
        s1b1 = 2.0 * (k * k - vh) / a0
        s1b2 = (vh - vb * k / q + k * k) / a0
        s1a1 = 2.0 * (k * k - 1.0) / a0
        s1a2 = (1.0 - k / q + k * k) / a0

        f0 = 38.13547087602444
        q = 0.5003270373238773
        k = tan(PI * f0 / sampleRate)
        a0 = 1.0 + k / q + k * k
        s2a1 = 2.0 * (k * k - 1.0) / a0
        s2a2 = (1.0 - k / q + k * k) / a0
    }

    /** Add one interleaved frame; [frame] holds [channels] samples in -1..1. */
    fun add(frame: FloatArray) {
        var e = 0.0
        for (ch in 0 until channels) {
            val x = frame[ch].toDouble()
            val ax = abs(frame[ch])
            if (ax > peak) peak = ax
            val i = ch * 8
            val y1 = s1b0 * x + s1b1 * st[i] + s1b2 * st[i + 1] - s1a1 * st[i + 2] - s1a2 * st[i + 3]
            st[i + 1] = st[i]; st[i] = x; st[i + 3] = st[i + 2]; st[i + 2] = y1
            val y2 = y1 - 2.0 * st[i + 4] + st[i + 5] - s2a1 * st[i + 6] - s2a2 * st[i + 7]
            st[i + 5] = st[i + 4]; st[i + 4] = y1; st[i + 7] = st[i + 6]; st[i + 6] = y2
            e += y2 * y2
        }
        subEnergy += e
        frames++
        if (++subFrames == subBlockFrames) {
            lastSubs[subCount % 4] = subEnergy / subBlockFrames
            subCount++
            subEnergy = 0.0
            subFrames = 0
            if (subCount >= 4) {
                if (blockCount == blocks.size) blocks = blocks.copyOf(blocks.size * 2)
                blocks[blockCount++] = ((lastSubs[0] + lastSubs[1] + lastSubs[2] + lastSubs[3]) / 4.0).toFloat()
            }
        }
    }

    val measuredSeconds: Float get() = frames.toFloat() / rate

    /** Integrated loudness, or null when nothing above the absolute gate was heard. */
    fun result(): LoudnessResult? {
        val absGate = energyOf(-70.0)
        var sum = 0.0
        var n = 0
        for (i in 0 until blockCount) if (blocks[i] > absGate) { sum += blocks[i]; n++ }
        if (n == 0) return null
        val relGate = energyOf(loudnessOf(sum / n) - 10.0)
        sum = 0.0; n = 0
        for (i in 0 until blockCount) if (blocks[i] > absGate && blocks[i] > relGate) { sum += blocks[i]; n++ }
        if (n == 0) return null
        val peakDb = if (peak > 0f) (20.0 * log10(peak.toDouble())).toFloat() else -120f
        return LoudnessResult(loudnessOf(sum / n).toFloat(), peakDb, measuredSeconds)
    }

    private fun loudnessOf(energy: Double) = -0.691 + 10.0 * log10(energy)
    private fun energyOf(lufs: Double) = 10.0.pow((lufs + 0.691) / 10.0)
}
