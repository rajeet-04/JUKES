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

    @Test
    fun `album loudness is the energy mean`() {
        assertEquals(-22.6f, GainPlanner.albumLufs(listOf(-20f, -30f))!!, 0.05f)
        assertEquals(null, GainPlanner.albumLufs(emptyList()))
    }

    @Test
    fun `album gain is shared so a quiet song stays quieter than its neighbours`() {
        val album = listOf(Loudness(-10f, -1f), Loudness(-20f, -12f), Loudness(-10f, -1.5f))
        val loud = GainPlanner.plan(album[0], album, -14f, allowBoost = true)
        val quiet = GainPlanner.plan(album[1], album, -14f, allowBoost = true)
        assertEquals(loud, quiet, 0.001f)
        // album energy mean -11.55 LUFS -> -2.45 dB for every song
        assertEquals(-2.45f, quiet, 0.01f)
        // track mode would have boosted the quiet song instead
        assertEquals(6f, GainPlanner.plan(album[1], null, -14f, allowBoost = true), 0.001f)
    }

    @Test
    fun `album with too few known songs falls back to the song itself`() {
        val album = listOf(Loudness(-10f, -1f), null, null)
        assertEquals(-4f, GainPlanner.plan(album[0], album, -14f, allowBoost = true), 0.001f)
    }

    @Test
    fun `album with an unknown peak never boosts`() {
        val album = listOf(Loudness(-20f, -10f), Loudness(-20f, null), Loudness(-20f, -10f))
        assertEquals(0f, GainPlanner.plan(album[0], album, -14f, allowBoost = true), 0.001f)
    }

    @Test
    fun `user offset adds on top and a positive one stops at the peak ceiling`() {
        val song = Loudness(-10f, -3f)
        assertEquals(-2f, GainPlanner.plan(song, null, -14f, true, userOffsetDb = 2f), 0.001f)
        assertEquals(-7f, GainPlanner.plan(song, null, -14f, true, userOffsetDb = -3f), 0.001f)
        // wants -4 + 6 = +2, but the peak -3 dBFS allows only +2 -> exactly +2
        assertEquals(2f, GainPlanner.plan(song, null, -14f, true, userOffsetDb = 6f), 0.001f)
        assertEquals(2f, GainPlanner.plan(song, null, -14f, true, userOffsetDb = 9f), 0.001f)
    }

    @Test
    fun `YouTube figure without peak only turns down`() {
        assertEquals(-5.8f, GainPlanner.plan(Loudness(-8.2f, null), null, -14f, true), 0.001f)
        assertEquals(0f, GainPlanner.plan(Loudness(-20f, null), null, -14f, true), 0.001f)
    }

    @Test
    fun `album played from its page counts the album's size, not only the known songs`() {
        val known = listOf(Loudness(-10f, -1f), Loudness(-12f, -2f))
        val album = GainPlanner.albumList(known, size = 6)!!
        assertEquals(6, album.size)
        assertEquals(2, album.count { it != null })
        // 2 of 6 known is less than half: the song keeps its own gain
        assertEquals(-4f, GainPlanner.plan(known[0], album, -14f, true), 0.001f)
        // 3 of 4 known: album gain
        val more = GainPlanner.albumList(known + Loudness(-20f, -10f), size = 4)!!
        assertEquals(GainPlanner.plan(known[1], more, -14f, true), GainPlanner.plan(known[0], more, -14f, true), 0.001f)
    }

    @Test
    fun `too short to be an album`() {
        assertEquals(null, GainPlanner.albumList(listOf(Loudness(-10f, -1f)), size = 2))
    }
}
