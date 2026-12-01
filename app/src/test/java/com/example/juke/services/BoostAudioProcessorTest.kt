package com.example.juke.services

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import androidx.media3.exoplayer.source.SinglePeriodTimeline
import com.example.juke.audio.LoudnessResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@UnstableApi
class BoostAudioProcessorTest {
    private fun peak(enabled: Boolean, hz: Double): Int {
        val p = BoostAudioProcessor()
        p.configure(enabled, 10f, 9f)
        p.configure(AudioFormat(44100, 1, C.ENCODING_PCM_16BIT))
        p.flush(androidx.media3.common.audio.AudioProcessor.StreamMetadata.DEFAULT)
        val n = 4410
        val buf = ByteBuffer.allocateDirect(n * 2).order(ByteOrder.nativeOrder())
        repeat(n) { buf.putShort((sin(2 * PI * hz * it / 44100) * 8000).toInt().toShort()) }
        buf.flip()
        p.queueInput(buf)
        val out = p.output
        var max = 0
        while (out.remaining() >= 2) max = maxOf(max, abs(out.short.toInt()))
        return max
    }

    @Test
    fun boostRaisesLevelAndOffIsUnity() {
        assertTrue(peak(true, 60.0) > 8000 * 2)   // bass + gain clearly louder
        assertTrue(abs(peak(false, 60.0) - 8000) < 50) // disabled passes through
    }

    private fun stablePeak(amp: Int): Int {
        val p = BoostAudioProcessor()
        p.configure(false, 0f, 0f, evenOut = true)
        p.configure(AudioFormat(44100, 1, C.ENCODING_PCM_16BIT))
        p.flush(androidx.media3.common.audio.AudioProcessor.StreamMetadata.DEFAULT)
        val n = 44100 * 6
        val buf = ByteBuffer.allocateDirect(n * 2).order(ByteOrder.nativeOrder())
        repeat(n) { buf.putShort((sin(2 * PI * 440.0 * it / 44100) * amp).toInt().toShort()) }
        buf.flip()
        p.queueInput(buf)
        val out = p.output
        var max = 0
        var i = 0
        while (out.remaining() >= 2) { val v = abs(out.short.toInt()); if (i++ > n - 4410) max = maxOf(max, v) }
        return max
    }

    @Test
    fun stableVolumeMovesQuietUpAndLoudDown() {
        assertTrue(stablePeak(1500) > 1500 * 2)
        assertTrue(stablePeak(30000) < 30000)
    }

    private fun trackMeta(id: String, seconds: Long): StreamMetadata {
        val tl = SinglePeriodTimeline(
            seconds * 1_000_000, true, false, false, null, MediaItem.Builder().setMediaId(id).build()
        )
        return StreamMetadata.Builder().setTimeline(tl).setPeriodUid(tl.getUidOfPeriod(0)).build()
    }

    private fun pcm(vararg parts: Pair<Int, Int>): ByteBuffer {
        val n = parts.sumOf { it.second }
        val buf = ByteBuffer.allocateDirect(n * 2).order(ByteOrder.nativeOrder())
        var i = 0
        for ((amp, len) in parts) repeat(len) { buf.putShort((sin(2 * PI * 440.0 * i++ / 44100) * amp).toInt().toShort()) }
        buf.flip()
        return buf
    }

    @Test
    fun normalizationIsOneStaticGainThatKeepsDynamics() {
        val p = BoostAudioProcessor()
        p.gainProvider = { ref -> if (ref.mediaId == "a") -6.0206f else 0f }
        p.configure(false, 0f, 0f, normalize = true)
        p.configure(AudioFormat(44100, 1, C.ENCODING_PCM_16BIT))
        p.flush(trackMeta("a", 200))
        // quiet then loud: both must come out at exactly half amplitude, from the first sample on
        p.queueInput(pcm(2000 to 44100, 16000 to 44100))
        val out = p.output
        var maxQuiet = 0; var maxLoud = 0; var i = 0
        while (out.remaining() >= 2) {
            val v = abs(out.short.toInt())
            if (i < 44100) maxQuiet = maxOf(maxQuiet, v) else maxLoud = maxOf(maxLoud, v)
            i++
        }
        assertTrue("quiet $maxQuiet", abs(maxQuiet - 1000) <= 3)
        assertTrue("loud $maxLoud", abs(maxLoud - 8000) <= 3)
    }

    @Test
    fun fullPlayIsMeasuredWhenTheNextTrackStarts() {
        val p = BoostAudioProcessor()
        val measured = mutableListOf<Pair<String, LoudnessResult>>()
        p.gainProvider = { 0f }
        p.onMeasured = { ref, r -> measured += ref.mediaId to r }
        p.configure(false, 0f, 0f, normalize = true)
        p.configure(AudioFormat(44100, 1, C.ENCODING_PCM_16BIT))
        p.flush(trackMeta("a", 40))
        repeat(40) { p.queueInput(pcm(8000 to 44100)); p.output }
        p.flush(trackMeta("b", 40))
        assertEquals(measured.map { it.first + ":" + it.second }.toString(), 1, measured.size)
        assertEquals("a", measured[0].first)
        // mono 440 Hz sine at 8000/32768 = -12.25 dBFS: -3 dB for one channel, ~-0.7 dB K-weighting at 440 Hz
        assertEquals(-15.9f, measured[0].second.integratedLufs, 0.2f)

        // b is skipped after 10 s: no measurement
        repeat(10) { p.queueInput(pcm(8000 to 44100)); p.output }
        p.flush(trackMeta("c", 40))
        assertEquals(measured.map { it.first + ":" + it.second }.toString(), 1, measured.size)
    }

    @Test
    fun albumRunNeedsThreeInARowOfTheSameAlbum() {
        val albums = listOf("x", "a", "a", "a", "b", "b", null)
        fun run(i: Int) = BoostAudioProcessor.albumRun(i, albums.size) { albums[it] }
        assertEquals(1..3, run(2))
        assertEquals(1..3, run(1))
        assertEquals(null, run(4)) // only two of b
        assertEquals(null, run(6)) // no album
        assertEquals(null, run(0))
    }
}
