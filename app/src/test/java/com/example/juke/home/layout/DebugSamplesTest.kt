package com.example.juke.home.layout

import com.example.juke.home.HomeSection
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class DebugSamplesTest {
    @Test fun `the v2 valid-tree fixture becomes cards for its static nodes and banner`() {
        val text = File("../spotdown-kv-worker/test/fixtures/layouts-v2/valid-tree.json").readText()
        val cards = DebugSamples.cardsFrom(text)
        assertEquals(listOf("moods", "promo", "spun", "picks", "fresh", "hero", "note", "card"), cards.map { it.id })
        assertEquals(true, cards.all { it is HomeSection.RemoteCard || it is HomeSection.Banner })
    }

    @Test fun `the showcase gives every renderer a card and keeps its banner`() {
        val cards = DebugSamples.cardsFrom(File("../spotdown-kv-worker/test/fixtures/layouts-v2/debug-showcase.json").readText())
        assertEquals(listOf("intro", "moods", "picks", "new_this_week", "moods_row", "mix", "spun_promo", "spun", "note", "promo_card"), cards.map { it.id })
        assertEquals(true, cards.single { it.id == "spun_promo" } is HomeSection.Banner)
    }
}
