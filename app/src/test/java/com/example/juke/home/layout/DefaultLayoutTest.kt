package com.example.juke.home.layout

import org.junit.Assert.assertEquals
import org.junit.Test

class DefaultLayoutTest {
    @Test fun `default layout parses whole, in today's order`() {
        assertEquals("default", DEFAULT_LAYOUT.id)
        assertEquals(
            listOf("moods:ytm_moods", "spun:static", "radio_0:radio_page:0", "speed_dial:local_speed_dial", "radio_1:radio_page:1", "forgotten:local_forgotten",
                "releases:spotify_releases", "radio_2:radio_page:2", "trending:ytm_trending", "rotation:local_rotation"),
            DEFAULT_LAYOUT.sections.map { "${it.id}:${it.source}" })
    }

    @Test fun `default carries today's limits`() {
        val by = DEFAULT_LAYOUT.sections.associateBy { it.id }
        assertEquals(4, by["speed_dial"]!!.minItems)
        assertEquals(3, by["forgotten"]!!.minItems)
        assertEquals(10, by["trending"]!!.limit)
        assertEquals(true, by["rotation"]!!.seeAll)
    }
}
