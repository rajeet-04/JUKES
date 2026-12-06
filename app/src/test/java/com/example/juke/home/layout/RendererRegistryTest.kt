package com.example.juke.home.layout

import com.example.juke.home.HomeSection
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RendererRegistryTest {
    private fun leaf(type: String, id: String = "n") = UiNode.Leaf(type, id, emptyMap(), null, null, emptyMap())

    @Test fun `a node type without a renderer is skipped`() {
        val r = RendererRegistry(mapOf("text" to NodeRenderer { {} }))
        assertNotNull(r.resolve(leaf("text")))
        assertNull(r.resolve(leaf("spun_card")))
    }

    @Test fun `a skipped node type is reported like a failure`() {
        val failed = mutableListOf<String>()
        RendererRegistry(emptyMap(), onError = { n, _ -> failed += n.type }).resolve(leaf("spun_card"))
        assertEquals(listOf("spun_card"), failed)
    }

    @Test fun `a renderer that throws drops only its own node and reports it`() {
        val failed = mutableListOf<String>()
        val r = RendererRegistry(mapOf("text" to NodeRenderer { n -> if (n.id == "bad") error("boom") else ({}) }), onError = { n, _ -> failed += n.id })
        assertNull(r.resolve(leaf("text", "bad")))
        assertNotNull(r.resolve(leaf("text", "good")))
        assertEquals(listOf("bad"), failed)
    }

    private fun sample(type: String): UiNode {
        val data = mapOf("tile" to "title", "wide_card" to "title", "hero" to "title", "chip" to "label", "text_block" to "body", "text" to "text", "image" to "url", "button" to "label", "banner" to "title")
        fun leaf(t: String, id: String = "n") = UiNode.Leaf(t, id, emptyMap(), if (t == "button") "juke://screen/home" else null, null, data[t]?.let { mapOf(it to "x") }.orEmpty())
        return if (type in UiNodeDecoder.CONTAINERS) UiNode.Container(type, "n", emptyMap(), null, null, null, emptyMap(), listOf(leaf("tile", "a"), leaf("tile", "b"))) else leaf(type)
    }

    @Test fun `the default registry draws every tree and chrome type`() {
        val r = RendererRegistry.default()
        for (t in UiNodeDecoder.TYPES + UiNodeDecoder.CHROME + "banner") assertNotNull(t, r.resolve(sample(t)))
    }

    @Test fun `an image without a url and a button without an action are dropped`() {
        val r = RendererRegistry.default()
        assertNull(r.resolve(leaf("image")))
        assertNull(r.resolve(UiNode.Leaf("button", "b", emptyMap(), null, null, mapOf("label" to "Go"))))
        assertNull(r.resolve(leaf("text")))
        for (t in listOf("tile", "wide_card", "hero", "banner", "chip", "text_block")) assertNull(t, r.resolve(leaf(t))) // title is required
    }

    @Test fun `a shelf with fewer than two drawable children or a source is skipped`() {
        val r = RendererRegistry.default()
        fun shelf(vararg kids: UiNode, source: String? = null) = UiNode.Container("shelf", "s", emptyMap(), null, source, null, emptyMap(), kids.toList())
        val tile = { id: String -> UiNode.Leaf("tile", id, emptyMap(), null, null, mapOf("title" to "x")) }
        assertNotNull(r.resolve(shelf(tile("a"), tile("b"))))
        assertNull(r.resolve(shelf(tile("a"))))
        assertNull(r.resolve(shelf(tile("a"), leaf("tile", "bad")))) // the second has no title
        assertNull(r.resolve(shelf(source = "local_rotation")))
    }

    @Test fun `a static node section is placed as a RemoteCard under its layout id`() {
        val l = HomeLayoutParser.parse(
            """{"v":2,"id":"t","screen":"home","sections":[{"type":"column","id":"promo","min_app":36,"children":[{"type":"text","id":"t","data":{"text":"hi"}}]}]}""",
            36, Instant.EPOCH,
        ).layout!!
        val p = HomeHead.place(HomeParts(), l).single()
        val s = p.section as HomeSection.RemoteCard
        assertEquals("promo", s.id); assertEquals("promo", p.slotId); assertEquals("static", p.source)
        assertTrue(s.tree is UiNode.Container)
        assertEquals("remote", HomeTelemetry.shape(s))
    }
}
