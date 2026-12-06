package com.example.juke.analytics

import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogGateTest {
    private class Mem(override var day: String = "", override var count: Int = 0, override var capSent: Boolean = false) : LogGate.Counter

    private val now = Instant.parse("2026-12-07T00:00:00Z")
    private fun obj(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject
    private fun gate(rules: String = "{}", cap: Int = 2000, debug: String = "{}", mem: Mem = Mem(), day: String = "d1") =
        LogGate(obj(rules), cap, obj(debug), "install-1", mem, { now }, { day })

    @Test fun `empty rules send everything untouched`() {
        val v = gate().check("song_played", mapOf("a" to 1))
        assertTrue(v.send); assertEquals(mapOf<String, Any>("a" to 1), v.props); assertFalse(v.capHit)
    }

    @Test fun `on false drops the event`() {
        assertFalse(gate("""{"screen_viewed":{"on":false}}""").check("screen_viewed", emptyMap()).send)
    }

    @Test fun `sampling is deterministic per device and event, kept events carry the rate`() {
        val g = gate("""{"section_impression":{"sample":0.5}}""")
        val a = g.check("section_impression", emptyMap())
        assertEquals(a.send, g.check("section_impression", emptyMap()).send)
        val none = gate("""{"section_impression":{"sample":0.0}}""").check("section_impression", emptyMap())
        assertFalse(none.send)
        // sample 1.0 keeps and carries no rate; 0.999 over many installs keeps most
        assertTrue(gate("""{"x":{"sample":1.0}}""").check("x", emptyMap()).props.isEmpty())
        val kept = (1..200).count { LogGate(obj("""{"x":{"sample":0.5}}"""), 2000, obj("{}"), "i$it", Mem(), { now }, { "d" }).check("x", emptyMap()).send }
        assertTrue("kept $kept of 200", kept in 70..130)
        val k = (1..200).map { LogGate(obj("""{"x":{"sample":0.5}}"""), 2000, obj("{}"), "i$it", Mem(), { now }, { "d" }).check("x", emptyMap()) }.first { it.send }
        assertEquals(0.5, k.props["\$sample_rate"])
    }

    @Test fun `exempt events ignore rules and cap`() {
        val rules = """{"ui_error":{"on":false},"daily_listening_report":{"on":false},"${'$'}exception":{"on":false},"log_cap_hit":{"on":false}}"""
        val g = gate(rules, cap = 0)
        listOf("ui_error", "daily_listening_report", "\$exception", "\$feature_flag_called", "log_cap_hit").forEach {
            assertTrue(it, g.check(it, emptyMap()).send)
        }
    }

    @Test fun `cap drops after the limit and reports once per day`() {
        val mem = Mem()
        val g = gate(cap = 2, mem = mem)
        assertTrue(g.check("a", emptyMap()).send); assertTrue(g.check("a", emptyMap()).send)
        val third = g.check("a", emptyMap())
        assertFalse(third.send); assertTrue(third.capHit)
        val fourth = g.check("a", emptyMap())
        assertFalse(fourth.send); assertFalse(fourth.capHit)
        // next day resets
        assertTrue(gate(cap = 2, mem = mem, day = "d2").check("a", emptyMap()).send)
    }

    @Test fun `dropped by rule does not use the cap`() {
        val mem = Mem()
        gate("""{"a":{"on":false}}""", cap = 1, mem = mem).check("a", emptyMap())
        assertEquals(0, mem.count)
    }

    @Test fun `debug for this install bypasses rules and cap until expiry, at most 24 hours`() {
        val rules = """{"a":{"on":false}}"""
        fun dbg(id: String, until: String) = """{"install_id":"$id","until":"$until"}"""
        assertTrue(gate(rules, cap = 0, debug = dbg("install-1", "2026-12-07T10:00:00Z")).check("a", emptyMap()).send)
        assertFalse(gate(rules, debug = dbg("other", "2026-12-07T10:00:00Z")).check("a", emptyMap()).send)
        assertFalse(gate(rules, debug = dbg("install-1", "2026-12-06T23:00:00Z")).check("a", emptyMap()).send)
        assertFalse(gate(rules, debug = dbg("install-1", "2026-12-09T00:00:00Z")).check("a", emptyMap()).send)
        assertFalse(gate(rules, debug = dbg("install-1", "garbage")).check("a", emptyMap()).send)
        assertTrue(gate(rules, debug = dbg("install-1", "2026-12-07T10:00:00Z")).debugActive)
        assertFalse(gate(rules).debugActive)
    }
}
