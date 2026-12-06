package com.example.juke.home.layout

import com.example.juke.home.HomeSection
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class DebugSamplesTest {
    @Test fun `the v2 valid-tree fixture becomes RemoteCards for its static nodes`() {
        val text = File("../spotdown-kv-worker/test/fixtures/layouts-v2/valid-tree.json").readText()
        val cards = DebugSamples.cardsFrom(text)
        assertEquals(listOf("moods", "spun", "picks", "hero", "note", "card"), cards.map { it.id })
        assertEquals(true, cards.all { it is HomeSection.RemoteCard })
    }
}
