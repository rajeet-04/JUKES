package com.example.juke.home.layout

import com.example.juke.config.AppliedLayout
import com.example.juke.home.FeedSong
import com.example.juke.home.HomeSection
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class HomeTelemetryTest {
    private val sent = mutableListOf<Pair<String, Map<String, Any>>>()
    private val applied = AppliedLayout("rf", "rf", DEFAULT_LAYOUT, "\"e\"", emptyList())
    private val section = HomeSection.Ranked("trending", "Trending songs", listOf(FeedSong("a", "a", "b", "", null), FeedSong("c", "c", "d", "", null)))

    @Before fun setUp() { HomeTelemetry.reset(); sent.clear(); HomeTelemetry.emit = { n, p -> sent += n to p } }

    @Test fun `an impression carries slot, shape, layout and variant`() {
        HomeTelemetry.impression(section, Slot("trend", "ytm_trending", 6), applied)
        assertEquals(
            listOf("section_impression" to mapOf<String, Any>("section_id" to "trend", "source" to "ytm_trending", "shape" to "ranked",
                "position" to 6, "layout_id" to "rf", "variant" to "rf", "items" to 2)), sent)
    }

    @Test fun `an impression is once per section per process, however much the list scrolls`() {
        repeat(50) { HomeTelemetry.impression(section, Slot("trend", "ytm_trending", 6), applied) }
        HomeTelemetry.impression(section, Slot("other", "ytm_trending", 7), applied)
        assertEquals(listOf("trend", "other"), sent.map { it.second["section_id"] })
    }

    @Test fun `positions past 20 are not logged`() {
        HomeTelemetry.impression(section, Slot("late", "radio_tail", 21), applied)
        HomeTelemetry.impression(section, Slot("edge", "radio_tail", 20), applied)
        assertEquals(listOf("edge"), sent.map { it.second["section_id"] })
    }

    @Test fun `a click adds action and item index`() {
        HomeTelemetry.click(section, Slot("trend", "ytm_trending", 6), applied, "play", 1)
        HomeTelemetry.click(section, Slot("trend", "ytm_trending", 6), applied, "play_all", null)
        assertEquals("section_click", sent[0].first)
        assertEquals("play" to 1, sent[0].second["action"] to sent[0].second["item_index"])
        assertEquals(null, sent[1].second["item_index"])
    }

    @Test fun `ui errors are once per kind and section and cut to 100 characters`() {
        HomeTelemetry.uiError("bad_section", "x", "rf", "\"e\"", "y".repeat(300))
        HomeTelemetry.uiError("bad_section", "x", "rf", "\"e\"", "again")
        HomeTelemetry.uiError("bad_section", "z", "rf", null, "other section")
        assertEquals(2, sent.size)
        assertEquals(100, (sent[0].second["detail"] as String).length)
        assertEquals(mapOf<String, Any>("kind" to "bad_section", "layout_id" to "rf", "detail" to "other section", "section_id" to "z"), sent[1].second)
    }

    @Test fun `report sends every issue of the chosen layout`() {
        val a = AppliedLayout("rf", "default", DEFAULT_LAYOUT, null, listOf(LayoutIssue("layout_invalid", null, "no section survives"), LayoutIssue("crash_loop", null, "rf@e")))
        HomeTelemetry.report(a)
        assertEquals(listOf("layout_invalid", "crash_loop"), sent.map { it.second["kind"] })
        assertEquals("rf", sent[0].second["layout_id"])
    }

    @Test fun `unknown actions are reported once per verb`() {
        HomeTelemetry.uiError("unknown_action", null, "rf", null, "teleport", dedupe = "teleport")
        HomeTelemetry.uiError("unknown_action", null, "rf", null, "teleport", dedupe = "teleport")
        HomeTelemetry.uiError("unknown_action", null, "rf", null, "warp", dedupe = "warp")
        assertEquals(listOf("teleport", "warp"), sent.map { it.second["detail"] })
    }

    @Test fun `a dropped node is reported once per layout, kind and node with its type and reason`() {
        HomeTelemetry.nodeError("style", "chip", "card", "card/c", "rf", "\"e\"", "chip only inside a shelf")
        HomeTelemetry.nodeError("style", "chip", "card", "card/c", "rf", "\"e\"", "chip only inside a shelf")
        HomeTelemetry.nodeError("style", "chip", "card", "card/c", "other", null, "chip only inside a shelf")
        HomeTelemetry.nodeError("bad_section", "chip", "card", "card/c", "rf", null, "data.label required")
        assertEquals(3, sent.size)
        assertEquals(mapOf<String, Any>("kind" to "style", "layout_id" to "rf", "node_type" to "chip", "reason" to "chip only inside a shelf", "section_id" to "card", "etag" to "\"e\""), sent[0].second)
    }

    @Test fun `report sends decoder drops as node errors`() {
        val p = HomeLayoutParser.parse(
            """{"v":2,"id":"t","screen":"home","sections":[{"type":"column","id":"card","min_app":36,"children":[{"type":"text","id":"t","data":{"text":"hi"}},{"type":"chip","id":"c","data":{"label":"x"}}]}]}""",
            36, java.time.Instant.EPOCH,
        )
        HomeTelemetry.report(AppliedLayout("rf", "rf", p.layout!!, null, p.issues))
        assertEquals(listOf("style"), sent.map { it.second["kind"] })
        assertEquals(listOf("chip" to "card"), sent.map { it.second["node_type"] to it.second["section_id"] })
    }
}
