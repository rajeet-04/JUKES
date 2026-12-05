@file:androidx.annotation.OptIn(markerClass = [UnstableApi::class])

package com.example.juke.wrapped

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * The Wrapped player's own audio tap. It knows the clip time of every sample it handles (frames since the clip
 * started), so the muffle on a countdown song lifts on the hook's exact sample, whatever the sink buffers ahead, and
 * the levels it records can be read back by clip time to line visuals up with what is heard.
 */

/** Cutoff of the muffle before the hook, and the sweep that opens it. */
private const val MUFFLED_HZ = 320.0
private const val OPEN_HZ = 18_000.0
internal const val SWEEP_MS = 520L
/** One level slot per this many ms of clip time. */
internal const val SLOT_MS = 20

internal class WrappedTap : BaseAudioProcessor() {
    // Set on the main thread when a clip is loaded; the audio thread picks it up by the generation.
    @Volatile private var armedOpenAt: Long? = null
    @Volatile private var armedLenMs: Long = 30_000
    @Volatile private var armedGen = 0
    private var gen = -1
    private var openAt: Long? = null
    private var lenMs = 30_000L
    private var opened = true

    private var rate = 44_100
    private var channels = 2
    private var frames = 0L

    // Biquad low-pass, one state per channel (direct form I).
    private var b0 = 1.0; private var b1 = 0.0; private var b2 = 0.0; private var a1 = 0.0; private var a2 = 0.0
    private var x1 = DoubleArray(2); private var x2 = DoubleArray(2); private var y1 = DoubleArray(2); private var y2 = DoubleArray(2)
    private var cutoff = -1.0

    // Level tape by clip time: loudness and the low band (kick drums), 0..1.
    private val slots = (32_000 / SLOT_MS) + 1
    private val rms = FloatArray(slots)
    private val low = FloatArray(slots)
    private var acc = 0.0; private var accLow = 0.0; private var accN = 0; private var lowState = 0.0

    /** Muffle the next clip until [openAtMs] of clip time (null: never), [lenMs] long. Call before preparing it. */
    fun arm(openAtMs: Long?, lenMs: Long) {
        armedOpenAt = openAtMs; armedLenMs = lenMs.coerceAtLeast(1_000); armedGen++
    }

    /** Loudness at [clipMs], 0..1. */
    fun level(clipMs: Long): Float = rms[slot(clipMs)]

    /** How sharply the low band jumps at [clipMs] over the 300 ms before it, 0..1: a kick drum reads near 1. */
    fun kick(clipMs: Long): Float {
        val now = low[slot(clipMs)]
        var sum = 0f
        for (k in 1..15) sum += low[slot(clipMs - k * SLOT_MS)]
        val before = sum / 15f
        return ((now - before * 1.35f) / (now + 1e-4f)).coerceIn(0f, 1f) * (if (now > 0.04f) 1f else 0f)
    }

    private fun slot(clipMs: Long): Int = ((((clipMs % lenMs) + lenMs) % lenMs) / SLOT_MS).toInt().coerceIn(0, slots - 1)

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        rate = inputAudioFormat.sampleRate
        channels = inputAudioFormat.channelCount
        x1 = DoubleArray(channels); x2 = DoubleArray(channels); y1 = DoubleArray(channels); y2 = DoubleArray(channels)
        cutoff = -1.0
        return inputAudioFormat
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        // A new clip arrives with a flush; a flush with no new arm is the clip looping, which plays open.
        if (gen != armedGen) {
            gen = armedGen; openAt = armedOpenAt; lenMs = armedLenMs; opened = openAt == null
            rms.fill(0f); low.fill(0f)
        }
        frames = 0
        x1.fill(0.0); x2.fill(0.0); y1.fill(0.0); y2.fill(0.0)
        acc = 0.0; accLow = 0.0; accN = 0
    }

    private fun setCutoff(hz: Double) {
        if (hz == cutoff) return
        cutoff = hz
        val w0 = 2 * PI * hz.coerceAtMost(rate * 0.45) / rate
        val alpha = sin(w0) / (2 * 0.7071)
        val c = cos(w0)
        val a0 = 1 + alpha
        b0 = (1 - c) / 2 / a0; b1 = (1 - c) / a0; b2 = b0; a1 = -2 * c / a0; a2 = (1 - alpha) / a0
    }

    /** The cutoff at [clipMs], or null once the hook has opened (or for a clip with no muffle). */
    private fun cutoffAt(clipMs: Long): Double? {
        val at = openAt ?: return null
        if (opened) return null
        return when {
            clipMs < at -> MUFFLED_HZ
            clipMs < at + SWEEP_MS -> MUFFLED_HZ * (OPEN_HZ / MUFFLED_HZ).pow((clipMs - at).toDouble() / SWEEP_MS)
            else -> { opened = true; null }
        }
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        val out = replaceOutputBuffer(size)
        val frameCount = size / (2 * channels)
        val lowK = 1 - kotlin.math.exp(-2 * PI * 140.0 / rate) // one-pole low band for kicks
        var pos = inputBuffer.position()
        for (f in 0 until frameCount) {
            if (f % 128 == 0) cutoffAt(frames * 1000 / rate)?.let(::setCutoff)
            val filtering = !opened && openAt != null
            var mono = 0.0
            for (ch in 0 until channels) {
                val x = inputBuffer.getShort(pos).toDouble()
                pos += 2
                mono += x
                val y = if (filtering) {
                    val v = b0 * x + b1 * x1[ch] + b2 * x2[ch] - a1 * y1[ch] - a2 * y2[ch]
                    x2[ch] = x1[ch]; x1[ch] = x; y2[ch] = y1[ch]; y1[ch] = v; v
                } else x
                out.putShort(y.coerceIn(-32768.0, 32767.0).toInt().toShort())
            }
            mono /= channels * 32768.0
            lowState += lowK * (mono - lowState)
            acc += mono * mono; accLow += lowState * lowState; accN++
            frames++
            if (accN >= rate * SLOT_MS / 1000) {
                val s = slot((frames - 1) * 1000 / rate)
                rms[s] = (sqrt(acc / accN) * 2.2).toFloat().coerceIn(0f, 1f)
                low[s] = (sqrt(accLow / accN) * 3.0).toFloat().coerceIn(0f, 1f)
                acc = 0.0; accLow = 0.0; accN = 0
            }
        }
        inputBuffer.position(inputBuffer.limit())
        out.flip()
    }
}
