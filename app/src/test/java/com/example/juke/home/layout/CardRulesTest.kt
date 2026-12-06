package com.example.juke.home.layout

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CardRulesTest {
    private fun tree(json: String): UiNode = UiNodeDecoder(40, java.time.Instant.EPOCH).decode(Json.parseToJsonElement(json) as JsonObject)!!
    /** What the decoder says about a top-level node: null when it survives, else why the card was dropped. */
    private fun problem(json: String): String? = UiNodeDecoder(40, java.time.Instant.EPOCH).let { d -> if (d.decode(Json.parseToJsonElement(json) as JsonObject) != null) null else d.why.substringAfter(": ") }
    private fun text(id: String) = """{"type":"text","id":"$id","data":{"text":"hi"}}"""
    private fun img(id: String) = """{"type":"image","id":"$id","data":{"url":"https://i.scdn.co/a.jpg"}}"""
    private fun btn(id: String) = """{"type":"button","id":"$id","data":{"label":"Go"},"action":"juke://screen/home"}"""
    private fun col(vararg kids: String, style: String = "{\"surface\":\"glass\"}", id: String = "c") =
        """{"type":"column","id":"$id","style":$style,"children":[${kids.joinToString(",")}]}"""

    @Test fun `a small surfaced card with text passes`() = assertNull(problem(col(text("a"), img("i"), btn("b"))))

    @Test fun `a card needs some text`() = assertEquals("no text", problem(col(img("i"))))

    @Test fun `only the root has a surface`() =
        assertEquals("surface below the root", problem(col(col(text("a"), id = "d"))))

    @Test fun `at most one pill button and two images`() {
        assertEquals("more than 1 pill button", problem(col(text("a"), btn("b"), btn("c"))))
        assertEquals("more than 2 images", problem(col(text("a"), img("i"), img("j"), img("k"))))
    }

    @Test fun `at most 12 children and 4 levels`() {
        assertEquals("more than 12 children", problem(col(*Array(13) { text("t$it") })))
        val inner = col(text("a"), style = "{}", id = "l5")
        val deep = col(col(col(col(inner, style = "{}", id = "l4"), style = "{}", id = "l3"), style = "{}", id = "l2"), style = "{}", id = "l1")
        assertEquals("deeper than 4 levels", problem(deep))
    }

    @Test fun `other node types are not primitive cards`() = assertNull(problem("""{"type":"tile","id":"t","data":{"title":"x"}}"""))

    @Test fun `a primitive root without surface gets glass`() {
        val c = CardRules.normalize(tree(col(text("a"), style = "{}"))) as UiNode.Container
        assertEquals("glass", c.style["surface"])
    }
}
