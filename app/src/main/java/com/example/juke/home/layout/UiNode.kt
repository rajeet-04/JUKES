package com.example.juke.home.layout

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/** A validated static node of the Stage 4 tree (design section 3.6). Composables only ever see these: no parsing, no `!!`. */
sealed interface UiNode {
    val type: String
    val id: String?
    val style: Map<String, String>
    val action: String?

    /** `shelf`, `box`, `row`, `column`: lays out [children]. */
    data class Container(
        override val type: String, override val id: String?, override val style: Map<String, String>, override val action: String?,
        val title: String?, val params: Map<String, String>, val children: List<UiNode>,
    ) : UiNode

    /** Everything else: a card, chip, text, image, spacer or button, drawn from [data] slots. */
    data class Leaf(
        override val type: String, override val id: String?, override val style: Map<String, String>, override val action: String?,
        val data: Map<String, String>,
    ) : UiNode
}

/**
 * Decodes one document's static nodes. One instance per document: it counts nodes against the document limit.
 * A node that is invalid, outside its `min_app`/`max_app`, or of an unknown type decodes to null (a child is then dropped
 * on its own); [why] says what the last drop was for the caller to report.
 */
class UiNodeDecoder(private val app: Int) {
    var why: String = ""; private set
    private var count = 0

    private var overflow = false

    /** One top-level section node. Exceeding a size limit anywhere in it drops the whole node, not just the offending child. */
    fun decode(el: JsonElement): UiNode? {
        overflow = false
        return node(el, 1)?.takeUnless { overflow }
    }

    private fun node(el: JsonElement, depth: Int): UiNode? {
        val o = el as? JsonObject ?: return bad("not an object")
        val type = str(o["type"]) ?: return bad("bad type")
        val container = type in CONTAINERS
        if (!container && type !in LEAVES) return bad("unknown type $type")
        if (depth > MAX_DEPTH) return over("deeper than $MAX_DEPTH")
        if (++count > MAX_NODES) return over("more than $MAX_NODES nodes")
        val id = o["id"]?.let { str(it)?.takeIf(ID::matches) ?: return bad("bad id") }
        val minApp = o["min_app"]?.let { int(it) ?: return bad("bad min_app") }
        val maxApp = o["max_app"]?.let { int(it) ?: return bad("bad max_app") }
        if ((minApp != null && minApp > app) || (maxApp != null && maxApp < app)) return null.also { why = "outside app range" }
        val action = o["action"]?.let { str(it)?.takeIf { a -> a.startsWith("juke://") && a.length <= MAX_ACTION } ?: return bad("bad action") }
        val style = style(o["style"])
        val data = o["data"]?.let { data(it) ?: return bad("bad data") }.orEmpty()
        val title = o["title"]?.let { str(it)?.takeIf { t -> t.length <= MAX_TITLE } ?: return bad("bad title") }
        val params = o["params"]?.let { params(it) ?: return bad("bad params") }.orEmpty()
        if (!container) return UiNode.Leaf(type, id, style, action, data)
        val raw = o["children"]?.let { it as? JsonArray ?: return bad("bad children") }.orEmpty()
        if (raw.size > MAX_CHILDREN) return over("more than $MAX_CHILDREN children")
        val kids = raw.mapNotNull { node(it, depth + 1) }
        return UiNode.Container(type, id, style, action, title, params, kids)
    }

    private fun over(m: String): UiNode? { overflow = true; return bad(m) }
    private fun bad(m: String): UiNode? { why = m; return null }

    private fun style(e: JsonElement?): Map<String, String> =
        (e as? JsonObject)?.mapNotNull { (k, v) -> str(v)?.takeIf { it in TOKENS[k].orEmpty() }?.let { k to it } }?.toMap().orEmpty()

    /** Primitives only, strings <= 500 chars; an image outside the allow-list is omitted, the node stays. */
    private fun data(e: JsonElement): Map<String, String>? {
        val o = e as? JsonObject ?: return null
        val out = LinkedHashMap<String, String>()
        for ((k, v) in o) {
            if (v !is JsonPrimitive || v is JsonNull) return null
            if (v.isString && v.content.length > MAX_TEXT) return null
            if (k == "title" && v.content.length > MAX_TITLE) return null
            if ((k == "image" || k == "url") && !HomeHead.allowedImage(v.content)) continue
            out[k] = v.content
        }
        return out
    }

    private fun params(e: JsonElement): Map<String, String>? {
        val o = e as? JsonObject ?: return null
        return o.mapValues { (_, v) -> (v as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content ?: return null }
    }

    private fun str(e: JsonElement?): String? = (e as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun int(e: JsonElement?): Int? = (e as? JsonPrimitive)?.takeUnless { it.isString || it is JsonNull }?.doubleOrNull?.takeIf { it >= 1 && it == Math.rint(it) && it < 2e9 }?.toInt()

    companion object {
        const val MAX_DEPTH = 8
        const val MAX_NODES = 500
        const val MAX_CHILDREN = 50
        private const val MAX_TEXT = 500
        private const val MAX_TITLE = 120
        private const val MAX_ACTION = 1000
        private val ID = Regex("^[a-z0-9_-]{1,40}$")
        val CONTAINERS = setOf("shelf", "box", "row", "column")
        val LEAVES = setOf("tile", "wide_card", "hero", "chip", "text_block", "text", "image", "spacer", "button")
        val TYPES = CONTAINERS + LEAVES

        private val SPACE = setOf("xs", "s", "m", "l", "xl")
        /** The closed style vocabulary (design 3.6); anything else is ignored and the renderer's default applies. */
        val TOKENS: Map<String, Set<String>> = mapOf(
            "text" to setOf("title.lg", "title.md", "body.md", "body.sm", "label.md"),
            "color" to setOf("on_surface", "on_surface_variant", "primary", "accent"),
            "surface" to setOf("none", "glass", "glass.thin"),
            "padding" to SPACE, "gap" to SPACE, "size" to SPACE,
            "corner" to setOf("card", "pill", "none"),
            "aspect" to setOf("1_1", "16_9", "4_3"),
            "align" to setOf("start", "center", "end"),
            "kind" to setOf("pill", "text"),
            "max_lines" to (1..10).map(Int::toString).toSet(),
        )
    }
}
