package com.example.juke.home.layout

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UiNodeTest {
    private val now = java.time.Instant.parse("2026-12-06T12:00:00Z")
    private fun dec(app: Int = 36) = UiNodeDecoder(app, now)
    private fun obj(s: String) = Json.parseToJsonElement(s) as JsonObject
    private fun text(extra: String = "", id: String = "t") = """{"type":"text","id":"$id","data":{"text":"hi"}${if (extra.isEmpty()) "" else ",$extra"}}"""
    private fun col(vararg kids: String, extra: String = "") = """{"type":"column","id":"c","children":[${kids.joinToString(",")}]${if (extra.isEmpty()) "" else ",$extra"}}"""
    /** A shelf has no card rules, so the size and depth limits can be tested alone. */
    private fun shelf(vararg kids: String) = """{"type":"shelf","id":"c","children":[${kids.joinToString(",")}]}"""

    @Test fun `a leaf keeps its data and only known style tokens`() {
        val n = dec().decode(obj(text("\"style\":{\"text\":\"title.lg\",\"color\":\"neon\",\"wiggle\":\"yes\",\"padding\":\"m\"}"))) as UiNode.Leaf
        assertEquals("hi", n.data["text"])
        assertEquals(mapOf("text" to "title.lg", "padding" to "m"), n.style)
    }

    @Test fun `unknown child types are skipped and the rest kept`() {
        val n = dec().decode(obj(col(text(id = "a"), """{"type":"sparkle","id":"x"}""", text(id = "b")))) as UiNode.Container
        assertEquals(listOf("a", "b"), n.children.map { it.id })
    }

    @Test fun `children outside min_app or max_app are skipped`() {
        val n = dec().decode(obj(col(text("\"min_app\":99", "a"), text("\"max_app\":10", "b"), text("\"min_app\":36", "c")))) as UiNode.Container
        assertEquals(listOf("c"), n.children.map { it.id })
    }

    @Test fun `a node deeper than 8 is dropped with its subtree, the rest stays`() {
        fun nest(d: Int): String = if (d == 1) text() else shelf(nest(d - 1))
        val d = dec()
        assertNotNull(d.decode(obj(nest(8))))
        val n = d.decode(obj(nest(9))) as UiNode.Container // 9 deep: the text leaf at depth 9 is gone
        var c: UiNode = n; var depth = 1
        while (c is UiNode.Container && c.children.isNotEmpty()) { c = c.children.single(); depth++ }
        assertEquals(8, depth)
    }

    @Test fun `children past 50 are dropped and a document over 500 nodes overflows`() {
        val n = dec().decode(obj(shelf(*Array(51) { text(id = "n$it") }))) as UiNode.Container
        assertEquals(50, n.children.size)
        val d = dec()
        repeat(9) { d.decode(obj(shelf(*Array(50) { text(id = "n$it") }))) } // 9 x 51 = 459
        assertEquals(false, d.overflow)
        d.decode(obj(shelf(*Array(50) { text(id = "n$it") })))
        assertEquals(true, d.overflow)
    }

    @Test fun `duplicate sibling ids and a non-object style drop the later node`() {
        val n = dec().decode(obj(col(text(id = "a"), text(id = "a"), """{"type":"text","id":"s","data":{"text":"x"},"style":"big"}"""))) as UiNode.Container
        assertEquals(listOf("a"), n.children.map { it.id })
    }

    @Test fun `an action that does not parse is kept off the node and reported`() {
        val d = dec()
        val n = d.decode(obj(text("\"action\":\"juke://teleport/mars\""))) as UiNode.Leaf
        assertNull(n.action); assertEquals(listOf("t"), d.noAction)
    }

    @Test fun `images only from https on the allowed hosts`() {
        val n = dec().decode(obj("""{"type":"image","id":"i","data":{"url":"https://evil.example/p.png"}}""")) as UiNode.Leaf
        assertNull(n.data["url"])
        val t = dec().decode(obj("""{"type":"tile","id":"i","data":{"title":"x","image":"https://i.ytimg.com/vi/x/hq.jpg"}}""")) as UiNode.Leaf
        assertEquals("https://i.ytimg.com/vi/x/hq.jpg", t.data["image"])
        val h = dec().decode(obj("""{"type":"tile","id":"i","data":{"title":"x","image":"http://i.ytimg.com/a.jpg"}}""")) as UiNode.Leaf
        assertNull(h.data["image"])
    }

    @Test fun `bad data, long strings and bad actions drop the node`() {
        assertNull(dec().decode(obj("""{"type":"text","id":"t","data":{"text":{"a":1}}}""")))
        assertNull(dec().decode(obj("""{"type":"text","id":"t","data":{"text":"${"x".repeat(501)}"}}""")))
        assertNull(dec().decode(obj("""{"type":"tile","id":"t","data":{"title":"${"x".repeat(121)}"}}""")))
        assertNull(dec().decode(obj(text("\"action\":\"https://x.example\""))))
        assertNull(dec().decode(obj("""{"type":"text","id":"BAD ID","data":{}}""")))
        assertNull(dec().decode(obj("""{"type":"tile","id":"t","data":{}}"""))) // title required
    }

    @Test fun `a bad child is dropped without losing its siblings`() {
        val n = dec().decode(obj(col(text(id = "a"), """{"type":"text","id":"b","data":{"text":[1]}}"""))) as UiNode.Container
        assertEquals(listOf("a"), n.children.map { it.id })
    }

    @Test fun `containers keep title and params`() {
        val n = dec().decode(obj("""{"type":"shelf","id":"s","title":"Hi","params":{"layout":"row"},"children":[]}""")) as UiNode.Container
        assertEquals("Hi", n.title); assertEquals(mapOf("layout" to "row"), n.params)
    }

    // --- parser integration ---
    private fun parse(vararg s: String) = HomeLayoutParser.parse("""{"v":2,"id":"t","screen":"home","sections":[${s.joinToString(",")}]}""", 36, now)

    @Test fun `the parser keeps a static node section without a source`() {
        val p = parse(col(text(id = "a")))
        val s = p.layout!!.sections.single()
        assertEquals("c", s.id); assertTrue(s.node is UiNode.Container)
        assertEquals(emptyList<LayoutIssue>(), p.issues)
    }

    @Test fun `an undecodable static node is a bad_section and a gated one is quiet`() {
        val bad = parse(text(), """{"type":"text","id":"z","data":{"text":5,"x":{}}}""")
        assertEquals(listOf("bad_section"), bad.issues.map { it.kind })
        val gated = parse(text(), text("\"min_app\":99", "g"))
        assertEquals(emptyList<LayoutIssue>(), gated.issues)
        assertEquals(listOf("t"), gated.layout!!.sections.map { it.id })
    }

    @Test fun `the parser keeps chips and spun_card as chrome nodes`() {
        val p = parse("""{"type":"chips","id":"moods","source":"ytm_moods","min_app":36}""", """{"type":"spun_card","id":"spun","min_app":36}""", """{"type":"chips","id":"bad","source":"ytm_trending","min_app":36}""")
        assertEquals(listOf("moods", "spun"), p.layout!!.sections.map { it.id })
        assertEquals(listOf("chips", "spun_card"), p.layout!!.sections.map { it.node!!.type })
        assertEquals(listOf("bad_section"), p.issues.map { it.kind })
    }

    @Test fun `chip and wide_card live only directly in a shelf, display text only at the top`() {
        val chip = { id: String -> """{"type":"chip","id":"$id","data":{"label":"x"}}""" }
        val shelf = """{"type":"shelf","id":"s","children":[${chip("a")},${chip("b")}]}"""
        assertEquals(listOf("a", "b"), (dec().decode(obj(shelf)) as UiNode.Container).children.map { it.id })
        assertNull(dec().decode(obj(chip("a"))))
        val col = dec().decode(obj(col(text(id = "t"), chip("c"), extra = "\"style\":{\"surface\":\"glass\"}"))) as UiNode.Container
        assertEquals(listOf("t"), col.children.map { it.id })
        val d = dec()
        val blk = """{"type":"text_block","id":"b","style":{"text":"display"},"data":{"body":"x"}}"""
        assertEquals("display", d.decode(obj(blk))!!.style["text"])
        val nested = d.decode(obj("""{"type":"shelf","id":"s2","children":[$blk,{"type":"text_block","id":"c","data":{"body":"y"}}]}""")) as UiNode.Container
        assertNull(nested.children[0].style["text"]); assertEquals(listOf("s2/b:text"), d.styleDropped)
    }

    @Test fun `a primitive card that breaks a card rule is dropped whole with what it reported`() {
        val d = dec()
        assertNull(d.decode(obj("""{"type":"box","id":"c","children":[{"type":"image","id":"i","data":{"url":"https://evil.example/x.png"}}]}""")))
        assertEquals(emptyList<String>(), d.surviving); assertEquals(emptyList<String>(), d.imageOmitted)
        assertEquals("c: no text", d.why)
    }
}
