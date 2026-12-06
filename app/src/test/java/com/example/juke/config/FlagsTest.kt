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
    private fun boot(c: StoredConfig?, on: Boolean = true) = Flags.init(FakeStore(c), on, listOf(picks, layout))
    private val sentinel = Flags.SENTINEL to FlagResult()
    private fun answer(errors: Boolean, vararg f: Pair<String, FlagResult?>) = PostHogAnswer(errors, mapOf(*f))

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

    private fun ph(a: PostHogAnswer): StoredConfig { val st = FakeStore(); Flags.init(st, true, listOf(picks, layout)); Flags.onPostHogFlags(a); return st.stored!! }

    @Test fun `a good answer is stored with last good values`() {
        val c = ph(answer(false, sentinel, cfg("quick_picks", 12), "home-layout" to FlagResult(variant = "releases-first")))
        assertEquals(JsonPrimitive(12), c.lastGood["feed.quick_picks"])
        assertEquals(JsonPrimitive("releases-first"), c.lastGood["home.layout"])
        assertEquals(setOf(Flags.SENTINEL, "cfg-feed", "home-layout"), c.answer!!.flags.keys)
    }

    @Test fun `errors loading keeps the previous answer`() {
        val st = FakeStore(); Flags.init(st, true, listOf(picks))
        Flags.onPostHogFlags(answer(false, sentinel, cfg("quick_picks", 12)))
        Flags.onPostHogFlags(answer(true, sentinel, cfg("quick_picks", 5)))
        assertEquals(JsonPrimitive(12), st.stored!!.answer!!.flags["cfg-feed"]!!.payload!!.let { (it as JsonObject)["quick_picks"] })
    }

    @Test fun `an answer without the sentinel is dropped`() {
        val st = FakeStore(); Flags.init(st, true, listOf(picks))
        Flags.onPostHogFlags(answer(false, cfg("quick_picks", 12)))
        assertEquals(null, st.stored)
        Flags.onPostHogFlags(answer(false, sentinel, "cfg-feed" to null))
        assertEquals(null, st.stored!!.answer!!.flags["cfg-feed"])
    }

    @Test fun `an invalid value does not replace last good, an absent flag keeps it too`() {
        val st = FakeStore(); Flags.init(st, true, listOf(picks))
        Flags.onPostHogFlags(answer(false, sentinel, cfg("quick_picks", 12)))
        Flags.onPostHogFlags(answer(false, sentinel, cfg("quick_picks", 999)))
        assertEquals(JsonPrimitive(12), st.stored!!.lastGood["feed.quick_picks"])
        Flags.onPostHogFlags(answer(false, sentinel, "cfg-feed" to null))
        assertEquals(JsonPrimitive(12), st.stored!!.lastGood["feed.quick_picks"])
        Flags.init(st, true, listOf(picks))
        assertEquals(20, Flags[picks])
    }

    @Test fun `a new answer does not change the running snapshot`() {
        val st = FakeStore(); Flags.init(st, true, listOf(picks))
        Flags.onPostHogFlags(answer(false, sentinel, cfg("quick_picks", 12)))
        assertEquals(20, Flags[picks])
        Flags.init(st, true, listOf(picks))
        assertEquals(12, Flags[picks])
    }

    private fun lay(variant: String?, gen: Int = 1) =
        "home-layout" to variant?.let { FlagResult(it, JsonObject(mapOf("gen" to JsonPrimitive(gen)))) }
    private fun run(st: FakeStore, a: PostHogAnswer? = null, on: Boolean = true): String {
        Flags.init(st, on, listOf(layout)); a?.let { Flags.onPostHogFlags(it) }
        Flags.init(st, on, listOf(layout)); return Flags[layout]
    }

    @Test fun `an experiment flag keeps its first variant across new answers`() {
        val st = FakeStore()
        assertEquals("default", run(st))
        run(st, answer(false, sentinel, lay("a")))            // first answer arrives; shows next start
        assertEquals("a", run(st))                             // applied and pinned
        assertEquals("a", run(st, answer(false, sentinel, lay("b"))))  // login/logout reshuffle: pin holds
        assertEquals("a", Flags[layout]); assertEquals(Source.POSTHOG, Flags.source(layout))
    }

    @Test fun `bumping gen re-randomizes`() {
        val st = FakeStore()
        run(st, answer(false, sentinel, lay("a"))); run(st)
        assertEquals("b", run(st, answer(false, sentinel, lay("b", gen = 2))))
    }

    @Test fun `a removed flag drops the pin and goes back to default`() {
        val st = FakeStore()
        run(st, answer(false, sentinel, lay("a"))); run(st)
        assertEquals("default", run(st, answer(false, sentinel, lay(null))))
        assertEquals("c", run(st, answer(false, sentinel, lay("c"))))
    }

    @Test fun `a non-experiment flag follows every answer`() {
        val st = FakeStore(); Flags.init(st, true, listOf(picks))
        Flags.onPostHogFlags(answer(false, sentinel, cfg("quick_picks", 12))); Flags.init(st, true, listOf(picks))
        Flags.onPostHogFlags(answer(false, sentinel, cfg("quick_picks", 8))); Flags.init(st, true, listOf(picks))
        assertEquals(8, Flags[picks])
    }

    @Test fun `opted out ignores pins`() {
        val st = FakeStore()
        run(st, answer(false, sentinel, lay("a"))); run(st)
        assertEquals("default", run(st, on = false))
    }

    private val seen = mutableListOf<Pair<String, Map<String, Any>>>()
    private fun exposeSetup(c: StoredConfig, on: Boolean = true) { seen.clear(); boot(c, on); Flags.capture = { n, p -> seen += n to p } }
    private val pinned = StoredConfig(answer = answer(lay("a")), pins = mapOf("home.layout" to Pin(JsonPrimitive("a"), 1)))

    @Test fun `expose reports the applied variant once`() {
        exposeSetup(StoredConfig(answer = answer(lay("b")), pins = pinned.pins))
        Flags.expose(layout); Flags.expose(layout)
        assertEquals(listOf("\$feature_flag_called" to mapOf<String, Any>("\$feature_flag" to "home-layout", "\$feature_flag_response" to "a")), seen)
    }

    @Test fun `expose skips defaults, overrides, non-experiments and opted out`() {
        exposeSetup(StoredConfig()); Flags.expose(layout)
        exposeSetup(StoredConfig(overrides = mapOf("home.layout" to JsonPrimitive("x")))); Flags.expose(layout)
        exposeSetup(StoredConfig(answer = answer(cfg("quick_picks", 12)))); Flags.expose(picks)
        exposeSetup(pinned, on = false); Flags.expose(layout)
        assertEquals(emptyList<Any>(), seen)
    }

    @Test fun `next shows what the next cold start will use`() {
        val st = FakeStore(); Flags.init(st, true, listOf(picks))
        Flags.onPostHogFlags(answer(false, sentinel, cfg("quick_picks", 12)))
        assertEquals(20, Flags[picks]); assertEquals(12, Flags.next(picks))
    }
}
