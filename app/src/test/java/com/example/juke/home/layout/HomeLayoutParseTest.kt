package com.example.juke.home.layout

import java.io.File
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeLayoutParseTest {
    private val now = Instant.parse("2026-12-06T12:00:00Z")
    private fun parse(json: String, app: Int = 36) = HomeLayoutParser.parse(json, app, now)
    private fun doc(vararg sections: String) = """{"v":1,"id":"t","screen":"home","sections":[${sections.joinToString(",")}]}"""
    private fun sec(extra: String = "", id: String = "a", type: String = "auto", source: String = "radio_page:0") =
        """{"id":"$id","type":"$type","source":"$source"${if (extra.isEmpty()) "" else ",$extra"}}"""
    private fun ids(p: ParsedLayout) = p.layout?.sections?.map { it.id }
    private fun kinds(p: ParsedLayout) = p.issues.map { it.kind }

    /** The shared corpus the Worker's validator also runs: both sides must agree on which sections survive. */
    @Test fun `shared corpus`() {
        val dir = File("../spotdown-kv-worker/test/fixtures/layouts")
        val cases = dir.listFiles { f -> f.name.endsWith(".json") && !f.name.endsWith(".expect.json") && !f.name.startsWith("bundled-") }!!
        assertTrue("corpus not found at ${dir.absolutePath}", cases.isNotEmpty())
        for (f in cases) {
            val e = Json.parseToJsonElement(File(dir, f.name.removeSuffix(".json") + ".expect.json").readText()).jsonObject
            val p = HomeLayoutParser.parse(f.readText(), e["app"]!!.jsonPrimitive.int, Instant.parse(e["now"]!!.jsonPrimitive.content))
            assertEquals("${f.name} rejected", e["rejected"]!!.jsonPrimitive.boolean, p.layout == null)
            assertEquals("${f.name} surviving", e["surviving"]!!.jsonArray.map { it.jsonPrimitive.content }, ids(p).orEmpty())
        }
    }

    @Test fun `unknown fields and a newer v are ignored without a report`() {
        val p = parse("""{"v":9,"id":"t","screen":"home","zzz":1,"sections":[${sec("\"future\":{\"a\":1}")}]}""")
        assertEquals(listOf("a"), ids(p)); assertEquals(emptyList<String>(), kinds(p))
    }

    @Test fun `unknown type or source is skipped and reported`() {
        val p = parse(doc(sec(), sec(id = "b", type = "carousel"), sec(id = "c", source = "ytm_moods")))
        assertEquals(listOf("a"), ids(p)); assertEquals(listOf("unknown_type", "unknown_type"), kinds(p))
    }

    @Test fun `unknown type for a newer app or outside max_app is skipped quietly`() {
        val p = parse(doc(sec(), sec("\"min_app\":99", id = "b", type = "carousel"), sec("\"max_app\":10", id = "c", type = "carousel")))
        assertEquals(listOf("a"), ids(p)); assertEquals(emptyList<String>(), kinds(p))
    }

    @Test fun `bad ids, duplicates, missing source, wrong json types are bad_section`() {
        val p = parse(doc(sec(), sec(id = "A b"), sec(), """{"id":"x","type":"auto"}""", sec("\"min_items\":\"2\"", id = "y"), sec("\"title\":5", id = "z")))
        assertEquals(listOf("a"), ids(p)); assertEquals(List(5) { "bad_section" }, kinds(p))
    }

    @Test fun `a type that does not fit its source is bad_section`() {
        val p = parse(doc(sec(), sec(id = "b", type = "releases", source = "ytm_trending")))
        assertEquals(listOf("a"), ids(p)); assertEquals(listOf("bad_section"), kinds(p))
    }

    @Test fun `start and end gate on the clock quietly`() {
        val p = parse(doc(sec(), sec("\"start\":\"2027-01-01T00:00:00Z\"", id = "b"), sec("\"end\":\"2026-12-06T12:00:00Z\"", id = "c"),
            sec("\"end\":\"2026-12-06T18:30:00+05:30\"", id = "d")))
        assertEquals(listOf("a", "d"), ids(p)); assertEquals(emptyList<String>(), kinds(p))
    }

    @Test fun `params and fields are carried`() {
        val s = parse(doc(sec("\"title\":\"T\",\"min_items\":4,\"params\":{\"limit\":10,\"see_all\":true,\"play_all\":false,\"x\":\"y\"}"))).layout!!.sections.single()
        assertEquals(LayoutSection("a", "auto", "radio_page:0", "T", 4, 10, true, false), s)
    }

    @Test fun `unparseable, no sections, zero survivors, oversized reject the document`() {
        for (bad in listOf("{", "[]", """{"sections":{}}""", doc(sec(type = "nope")), "x".repeat(70_000))) {
            val p = parse(bad); assertEquals(null, p.layout); assertEquals("layout_invalid", p.issues.last().kind)
        }
    }

    @Test fun `only the first 40 sections count`() {
        val p = parse(doc(*(1..45).map { sec(id = "s$it") }.toTypedArray()))
        assertEquals(40, p.layout!!.sections.size)
    }

    private fun banner(data: String = "{\"title\":\"T\"}", extra: String = "", id: String = "b") =
        """{"id":"$id","type":"banner","min_app":36,"data":$data${if (extra.isEmpty()) "" else ",$extra"}}"""

    @Test fun `a banner is a static section with data and an action, no source`() {
        val p = parse(doc(sec(), banner("""{"title":"Your 2026","body":"b","image":"https://i.ytimg.com/x.jpg","button":"Open"}""", "\"action\":\"juke://screen/spun\"")))
        assertEquals(listOf("a", "b"), ids(p)); assertEquals(emptyList<String>(), kinds(p))
        val b = p.layout!!.sections[1]
        assertEquals(BannerData("Your 2026", "b", "https://i.ytimg.com/x.jpg", "Open"), b.banner)
        assertEquals("juke://screen/spun", b.action)
    }

    @Test fun `a banner survives an action the app does not know, and an image on any host`() {
        val p = parse(doc(banner(extra = "\"action\":\"juke://teleport/mars\"", id = "x"), banner("""{"title":"T","image":"https://evil.example/p.png"}""", id = "y")))
        assertEquals(listOf("x", "y"), ids(p)); assertEquals(emptyList<String>(), kinds(p))
    }

    @Test fun `malformed banners are bad_section`() {
        val long = "x".repeat(121)
        val p = parse(doc(sec(), """{"id":"n","type":"banner","min_app":36}""", banner("""{"body":"x"}""", id = "o"), banner("""{"title":5}""", id = "q"),
            banner(extra = "\"action\":\"https://example.com\"", id = "r"), banner(extra = "\"action\":7", id = "s"),
            banner("""{"title":"$long"}""", id = "t"), banner("""{"title":"T","x":{"a":1}}""", id = "u")))
        assertEquals(listOf("a"), ids(p)); assertEquals(List(7) { "bad_section" }, kinds(p))
    }
}
