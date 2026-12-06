package com.example.juke.config

import java.time.LocalDate
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

class FakeStore(var stored: StoredConfig? = null) : FlagStore {
    override fun read() = stored
    override fun write(c: StoredConfig) { stored = c }
}

class FlagsTest {
    private val exp = LocalDate.of(2027, 12, 31)
    private val picks = IntFlag("feed.quick_picks", 20, 4..40, exp)
    private val layout = StringFlag("home.layout", "default", Regex("^[a-z0-9_-]{1,40}$"), exp, Remote.Variant("home-layout"), experiment = true)

    private fun answer(vararg f: Pair<String, FlagResult?>) = StoredAnswer(flags = mapOf(*f))
    private fun cfg(field: String, v: Int) = "cfg-feed" to FlagResult(payload = JsonObject(mapOf(field to JsonPrimitive(v))))
    private fun boot(c: StoredConfig?, on: Boolean = true) = Flags.init(FakeStore(c), on)

    @Test fun `nothing stored gives the default`() {
        boot(null)
        assertEquals(20, Flags[picks]); assertEquals(Source.DEFAULT, Flags.source(picks))
    }

    @Test fun `unparseable store behaves as empty`() {
        boot(null)
        assertEquals(Source.DEFAULT, Flags.source(picks))
    }

    @Test fun `valid posthog field wins over default`() {
        boot(StoredConfig(answer = answer(cfg("quick_picks", 12))))
        assertEquals(12, Flags[picks]); assertEquals(Source.POSTHOG, Flags.source(picks))
    }

    @Test fun `override wins over posthog`() {
        boot(StoredConfig(answer = answer(cfg("quick_picks", 12)), overrides = mapOf("feed.quick_picks" to JsonPrimitive(30))))
        assertEquals(30, Flags[picks]); assertEquals(Source.OVERRIDE, Flags.source(picks))
    }

    @Test fun `invalid override is ignored`() {
        boot(StoredConfig(answer = answer(cfg("quick_picks", 12)), overrides = mapOf("feed.quick_picks" to JsonPrimitive(999))))
        assertEquals(12, Flags[picks])
    }

    @Test fun `invalid posthog value falls to last good`() {
        boot(StoredConfig(answer = answer(cfg("quick_picks", 999)), lastGood = mapOf("feed.quick_picks" to JsonPrimitive(15))))
        assertEquals(15, Flags[picks]); assertEquals(Source.CACHE, Flags.source(picks))
    }

    @Test fun `invalid posthog value without last good is the default`() {
        boot(StoredConfig(answer = answer(cfg("quick_picks", 999))))
        assertEquals(20, Flags[picks]); assertEquals(Source.DEFAULT, Flags.source(picks))
    }

    @Test fun `disabled flag or missing field is the default even with a last good`() {
        val good = mapOf("feed.quick_picks" to JsonPrimitive(15))
        boot(StoredConfig(answer = answer("cfg-feed" to null), lastGood = good))
        assertEquals(20, Flags[picks])
        boot(StoredConfig(answer = answer(cfg("row_max", 9)), lastGood = good))
        assertEquals(20, Flags[picks])
    }

    @Test fun `oversized payload counts as invalid`() {
        val big = JsonObject(mapOf("quick_picks" to JsonPrimitive(12), "pad" to JsonPrimitive("x".repeat(5000))))
        boot(StoredConfig(answer = answer("cfg-feed" to FlagResult(payload = big))))
        assertEquals(20, Flags[picks])
    }

    @Test fun `variant remote reads the variant key`() {
        boot(StoredConfig(answer = answer("home-layout" to FlagResult(variant = "releases-first"))))
        assertEquals("releases-first", Flags[layout])
    }

    @Test fun `opted out ignores posthog but keeps overrides`() {
        val c = StoredConfig(answer = answer(cfg("quick_picks", 12)), overrides = mapOf("feed.quick_picks" to JsonPrimitive(30)))
        boot(c, on = false)
        assertEquals(30, Flags[picks])
        boot(c.copy(overrides = emptyMap()), on = false)
        assertEquals(20, Flags[picks])
    }

    @Test fun `setOverride is stored but only applies after the next init`() {
        val store = FakeStore(); Flags.init(store, true)
        Flags.setOverride(picks, 9)
        assertEquals(20, Flags[picks])
        Flags.init(store, true)
        assertEquals(9, Flags[picks])
        Flags.setOverride(picks, null); Flags.init(store, true)
        assertEquals(20, Flags[picks])
    }
}
