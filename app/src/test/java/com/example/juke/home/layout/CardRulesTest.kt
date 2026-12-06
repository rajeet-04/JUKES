package com.example.juke.home.layout

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CardRulesTest {
    private fun tree(json: String): UiNode = UiNodeDecoder(40, java.time.Instant.EPOCH).decode(Json.parseToJsonElement(json) as JsonObject)!!
    private fun text(id: String) = """{"type":"text","id":"$id","data":{"text":"hi"}}"""
    private fun img(id: String) = """{"type":"image","id":"$id","data":{"url":"https://i.scdn.co/a.jpg"}}"""
    private fun btn(id: String) = """{"type":"button","id":"$id","data":{"label":"Go"},"action":"juke://screen/home"}"""
    private fun col(vararg kids: String, style: String = "{\"surface\":\"glass\"}", id: String = "c") =
        """{"type":"column","id":"$id","style":$style,"children":[${kids.joinToString(",")}]}"""

    @Test fun `a small surfaced card with text passes`() = assertNull(CardRules.problem(tree(col(text("a"), img("i"), btn("b")))))

    @Test fun `a card needs some text`() = assertEquals("no text", CardRules.problem(tree(col(img("i")))))

    @Test fun `only the root has a surface`() =
        assertEquals("surface below the root", CardRules.problem(tree(col(col(text("a"), id = "d")))))

    @Test fun `at most one pill button and two images`() {
        assertEquals("more than 1 pill button", CardRules.problem(tree(col(text("a"), btn("b"), btn("c")))))
        assertEquals("more than 2 images", CardRules.problem(tree(col(text("a"), img("i"), img("j"), img("k")))))
    }

    @Test fun `at most 12 children and 4 levels`() {
        assertEquals("more than 12 children", CardRules.problem(tree(col(*Array(13) { text("t$it") }))))
        val inner = col(text("a"), style = "{}", id = "l5")
        val deep = col(col(col(col(inner, style = "{}", id = "l4"), style = "{}", id = "l3"), style = "{}", id = "l2"), style = "{}", id = "l1")
        assertEquals("deeper than 4 levels", CardRules.problem(tree(deep)))
    }

    @Test fun `other node types are not primitive cards`() = assertNull(CardRules.problem(tree("""{"type":"tile","id":"t","data":{"title":"x"}}""")))

    private fun block(style: String, id: String = "b") = """{"type":"text_block","id":"$id","style":$style,"data":{"body":"x"}}"""

    @Test fun `wide_card and chip only live inside a shelf`() {
        val shelf = """{"type":"shelf","id":"s","children":[{"type":"chip","id":"a","data":{"label":"x"}},{"type":"chip","id":"b","data":{"label":"y"}}]}"""
        assertNull(CardRules.problem(tree(shelf)))
        assertEquals("chip only inside a shelf", CardRules.problem(tree("""{"type":"chip","id":"a","data":{"label":"x"}}""")))
        assertEquals("wide_card only inside a shelf", CardRules.problem(tree(col(text("a"), """{"type":"wide_card","id":"w","data":{"title":"x"}}""", style = "{}"))))
    }

    @Test fun `a primitive root without surface gets glass and nested display text is demoted`() {
        val c = CardRules.normalize(tree(col(text("a"), style = "{}"))) as UiNode.Container
        assertEquals("glass", c.style["surface"])
        val shelf = tree("""{"type":"shelf","id":"s","children":[${block("""{"text":"display"}""", "x")},${block("""{"text":"display"}""", "y")}]}""")
        val kids = (CardRules.normalize(shelf) as UiNode.Container).children
        assertEquals(listOf("title.lg", "title.lg"), kids.map { it.style["text"] })
        assertEquals("display", CardRules.normalize(tree(block("""{"text":"display"}"""))).style["text"]) // top level keeps it
    }
}
