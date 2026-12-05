package com.example.juke.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

class LoudnessMeterTest {

    private fun feedSine(m: LoudnessMeter, rate: Int, channels: Int, dbfs: Double, seconds: Double, phase: IntArray) {
        val amp = 10.0.pow(dbfs / 20.0)
        val frame = FloatArray(channels)
        val n = (rate * seconds).toInt()
        repeat(n) {
            val v = (amp * sin(2.0 * PI * 1000.0 * phase[0] / rate)).toFloat()
            for (c in 0 until channels) frame[c] = v
            m.add(frame)
            phase[0]++
        }
    }

    private fun feedSilence(m: LoudnessMeter, rate: Int, channels: Int, seconds: Double) {
        val frame = FloatArray(channels)
        repeat((rate * seconds).toInt()) { m.add(frame) }
    }

    @Test
    fun `EBU 3341 case 1 stereo 1 kHz at -23 dBFS reads -23 LUFS at 48 kHz`() {
        val m = LoudnessMeter(48000, 2)
        feedSine(m, 48000, 2, -23.0, 20.0, intArrayOf(0))
        val r = m.result()!!
        assertEquals(-23f, r.integratedLufs, 0.1f)
        assertEquals(-23f, r.peakDb, 0.05f)
        assertEquals(20f, r.measuredSeconds, 0.01f)
    }

    @Test
    fun `same signal at 44_1 kHz reads the same`() {
        val m = LoudnessMeter(44100, 2)
        feedSine(m, 44100, 2, -23.0, 20.0, intArrayOf(0))
        assertEquals(-23f, m.result()!!.integratedLufs, 0.1f)
    }

    @Test
    fun `EBU 3341 case 2 -33 dBFS reads -33 LUFS`() {
        val m = LoudnessMeter(48000, 2)
        feedSine(m, 48000, 2, -33.0, 20.0, intArrayOf(0))
        assertEquals(-33f, m.result()!!.integratedLufs, 0.1f)
    }

    @Test
    fun `silence is removed by the absolute gate`() {
        val m = LoudnessMeter(48000, 2)
        val p = intArrayOf(0)
        feedSilence(m, 48000, 2, 10.0)
        feedSine(m, 48000, 2, -23.0, 20.0, p)
        feedSilence(m, 48000, 2, 10.0)
        assertEquals(-23f, m.result()!!.integratedLufs, 0.1f)
    }

    @Test
    fun `parts 20 LU below the rest are removed by the relative gate`() {
        val m = LoudnessMeter(48000, 2)
        val p = intArrayOf(0)
        feedSine(m, 48000, 2, -20.0, 10.0, p)
        feedSine(m, 48000, 2, -40.0, 10.0, p)
        assertEquals(-20f, m.result()!!.integratedLufs, 0.2f)
    }

    @Test
    fun `parts within 10 LU are averaged by energy`() {
        val m = LoudnessMeter(48000, 2)
        val p = intArrayOf(0)
        feedSine(m, 48000, 2, -20.0, 10.0, p)
        feedSine(m, 48000, 2, -30.0, 10.0, p)
        // mean of 10^-2 and 10^-3 energy = -22.6 LUFS
        assertEquals(-22.6f, m.result()!!.integratedLufs, 0.2f)
    }

    @Test
    fun `pure silence gives no result`() {
        val m = LoudnessMeter(48000, 2)
        feedSilence(m, 48000, 2, 5.0)
        assertNull(m.result())
    }
}
