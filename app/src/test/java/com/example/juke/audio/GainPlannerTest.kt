package com.example.juke.audio

import org.junit.Assert.assertEquals
import org.junit.Test

class GainPlannerTest {

    @Test
    fun `loud track is turned down to the target`() {
        assertEquals(-6f, GainPlanner.gainDb(-8f, -0.1f, -14f, allowBoost = true), 0.001f)
    }

    @Test
    fun `quiet track is boosted only up to the peak ceiling`() {
        // wants +6 dB, peak -4 dBFS allows +3 dB to reach -1 dBFS
        assertEquals(3f, GainPlanner.gainDb(-20f, -4f, -14f, allowBoost = true), 0.001f)
    }

    @Test
    fun `quiet track with plenty of headroom gets the full boost`() {
        assertEquals(6f, GainPlanner.gainDb(-20f, -10f, -14f, allowBoost = true), 0.001f)
    }

    @Test
    fun `no boost when boosting is off`() {
        assertEquals(0f, GainPlanner.gainDb(-20f, -10f, -14f, allowBoost = false), 0.001f)
    }

    @Test
    fun `peak already above the ceiling means no boost`() {
        assertEquals(0f, GainPlanner.gainDb(-20f, -0.2f, -14f, allowBoost = true), 0.001f)
    }

    @Test
    fun `unknown loudness leaves the track alone`() {
        assertEquals(0f, GainPlanner.gainDb(null, null, -14f, allowBoost = true), 0.001f)
    }

    @Test
    fun `unknown peak never boosts`() {
        assertEquals(0f, GainPlanner.gainDb(-20f, null, -14f, allowBoost = true), 0.001f)
    }

    @Test
    fun `library target is the default until enough samples`() {
        assertEquals(-14f, GainPlanner.libraryTarget(List(19) { -9f }), 0.001f)
    }

    @Test
    fun `library target is the median and ignores outliers`() {
        val values = List(20) { -11f } + listOf(-30f, -3f)
        assertEquals(-11f, GainPlanner.libraryTarget(values), 0.001f)
    }

    @Test
    fun `library target is clamped`() {
        assertEquals(-10f, GainPlanner.libraryTarget(List(30) { -6f }), 0.001f)
        assertEquals(-18f, GainPlanner.libraryTarget(List(30) { -25f }), 0.001f)
    }
}
