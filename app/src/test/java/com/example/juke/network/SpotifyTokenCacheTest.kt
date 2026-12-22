package com.example.juke.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpotifyTokenCacheTest {
    private var clock = 1_000_000L
    private var saved: Pair<String, Long>? = null

    private fun cache(stored: Pair<String, Long>? = null) =
        SpotifyTokenCache(load = { stored }, save = { t, e -> saved = t to e }, now = { clock })

    @Test fun emptyHasNoToken() = assertNull(cache().valid())

    @Test fun putSavesAndServesTheToken() {
        val c = cache()
        c.put("abc", 3600)
        assertEquals("abc", c.valid())
        assertEquals("abc" to clock + 3_600_000, saved)
    }

    @Test fun aSavedTokenSurvivesARestart() = assertEquals("old", cache("old" to clock + 3_600_000).valid())

    @Test fun anExpiredSavedTokenIsIgnored() = assertNull(cache("old" to clock - 1).valid())

    @Test fun tokenWithinTheMarginCountsAsExpired() {
        val c = cache("old" to clock + SpotifyTokenCache.MARGIN_MS)
        assertNull(c.valid())
        clock -= 1
        assertEquals("old", c.valid())
    }

    @Test fun aFreshPutReplacesTheSavedOne() {
        val c = cache("old" to clock - 1)
        c.put("new", 3600)
        assertEquals("new", c.valid())
    }
}
