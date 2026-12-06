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

    @Test fun `a renderer that throws drops only its own node and reports it`() {
        val failed = mutableListOf<String>()
        val r = RendererRegistry(mapOf("text" to NodeRenderer { n -> if (n.id == "bad") error("boom") else ({}) }), onError = { n, _ -> failed += n.id })
        assertNull(r.resolve(leaf("text", "bad")))
        assertNotNull(r.resolve(leaf("text", "good")))
        assertEquals(listOf("bad"), failed)
    }

    @Test fun `the default registry has a renderer for every tree type except the chrome nodes`() {
        val r = RendererRegistry.default()
        for (t in UiNodeDecoder.TYPES) assertNotNull(t, r.resolve(UiNodeDecoder.CONTAINERS.contains(t).let { c ->
            if (c) UiNode.Container(t, "n", emptyMap(), null, null, null, emptyMap(), emptyList()) else leaf(t)
        }))
        assertNull(r.resolve(leaf("chips")))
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
