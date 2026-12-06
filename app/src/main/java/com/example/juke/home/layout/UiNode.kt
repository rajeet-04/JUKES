package com.example.juke.home.layout

import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/** A node the decoder dropped: [kind] for `ui_error`, the node [type] (null if it had none), its [path] of ids and the [reason]. */
data class NodeDrop(val kind: String, val type: String?, val path: String, val reason: String)

/** A validated node of the Stage 4 tree (design section 3.6). Composables only ever see these: no parsing, no `!!`. */
sealed interface UiNode {
    val type: String
    val id: String
    val style: Map<String, String>
    /** A `juke://` action that `parseAction` accepts, else null (the node renders, not clickable). */
    val action: String?
    /** `shelf` (source-bound) and `chips`: the named content source. */
    val source: String?

    /** `shelf`, `box`, `row`, `column`: lays out [children]. */
    data class Container(
        override val type: String, override val id: String, override val style: Map<String, String>, override val action: String?,
        override val source: String?, val title: String?, val params: Map<String, String>, val children: List<UiNode>,
    ) : UiNode

    /** Everything else: a card, chip, text, image, spacer, button, banner, chips or spun_card, drawn from [data] slots. */
    data class Leaf(
        override val type: String, override val id: String, override val style: Map<String, String>, override val action: String?,
        override val source: String?, val data: Map<String, String>,
    ) : UiNode
}

/**
 * Kotlin mirror of the Worker's `analyzeV2` (`layouts/v2.ts`); both run the layouts-v2 fixture corpus. One instance per
 * document: it counts nodes against the document limit. A node that is invalid, gated, too deep or of an unknown type
 * decodes to null with its subtree (a child is then dropped on its own); [why] says what the last drop was for.
 * The report lists (node paths = ids joined by "/") fill as nodes survive.
 */
class UiNodeDecoder(private val app: Int, private val now: Instant) {
    var why: String = ""; private set
    /** Every node dropped for being invalid or breaking a rule (not the ones outside their window), for `ui_error`. */
    val drops = mutableListOf<NodeDrop>()
    private var lastType: String? = null
    val surviving = mutableListOf<String>()
    val imageOmitted = mutableListOf<String>()
    val styleDropped = mutableListOf<String>()
    val noAction = mutableListOf<String>()
    /** More than [MAX_NODES] nodes survived: the whole document is to be rejected. */
    var overflow = false; private set
    private var count = 0

    /** One top-level node (the parser has already gated and de-duplicated it). */
    fun decode(el: JsonElement): UiNode? = top(el)?.takeUnless { overflow }

    /** A top-level node plus the card rules: a primitive card that breaks one is dropped whole, with what it reported and counted. */
    private fun top(el: JsonElement): UiNode? {
        val m = mark()
        val n = node(el, "", 1, true, null) ?: return null
        val why = CardRules.problem(n) ?: return n
        rollback(m)
        return bad("${n.id}: $why", n.type)
    }

    private fun mark() = intArrayOf(surviving.size, imageOmitted.size, styleDropped.size, noAction.size, count)

    /** Forget everything reported and counted since [m]. */
    private fun rollback(m: IntArray) {
        surviving.subList(m[0], surviving.size).clear(); imageOmitted.subList(m[1], imageOmitted.size).clear()
        styleDropped.subList(m[2], styleDropped.size).clear(); noAction.subList(m[3], noAction.size).clear(); count = m[4]
    }

    /** The client view of a whole document, as `analyzeV2`. Returns true when it is rejected. */
    fun analyze(text: String): Boolean {
        if (text.toByteArray(Charsets.UTF_8).size > HomeLayoutParser.MAX_BYTES) return true.also { why = "larger than 64 KiB" }
        val raw = (runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject)?.get("sections") as? JsonArray ?: return true
        val seen = HashSet<String>()
        for (s in raw.take(HomeLayoutParser.MAX_SECTIONS)) {
            val id = ((s as? JsonObject)?.get("id") as? JsonPrimitive)?.takeIf { it.isString }?.content
            if (id != null && id in seen) { bad("$id: duplicate id", null); continue }
            top(s)
            if (id != null && ID.matches(id)) seen += id
        }
        if (overflow) surviving.clear()
        return overflow || surviving.none { '/' !in it }
    }

    private fun node(el: JsonElement, parent: String, depth: Int, top: Boolean, parentType: String?): UiNode? {
        val o = el as? JsonObject ?: return bad("not an object")
        val id = str(o["id"])?.takeIf(ID::matches) ?: return bad("bad id")
        val path = if (parent.isEmpty()) id else "$parent/$id"
        lastType = null
        val type = str(o["type"]) ?: return bad("$path: bad type")
        lastType = type
        val v1 = top && type in V1_BOUND
        if (!v1 && type !in NEW_TYPES) return bad("$path: unknown type $type")
        val minApp = o["min_app"]?.let { int(it) ?: return bad("$path: bad min_app") }
        val maxApp = o["max_app"]?.let { int(it) ?: return bad("$path: bad max_app") }
        val start = o["start"]?.let { HomeLayoutParser.instantOrNull(it) ?: return bad("$path: bad start") }
        val end = o["end"]?.let { HomeLayoutParser.instantOrNull(it) ?: return bad("$path: bad end") }
        if ((minApp != null && minApp > app) || (maxApp != null && maxApp < app) || (start != null && now < start) || (end != null && now >= end)) {
            why = "$path: outside window"; return null
        }
        if (type in SHELF_ONLY && parentType != "shelf") return bad("$path: $type only inside a shelf")
        if (depth > MAX_DEPTH) return bad("$path: deeper than $MAX_DEPTH")

        var style = emptyMap<String, String>(); var data = emptyMap<String, String>(); var params = emptyMap<String, String>()
        var title: String? = null; var action: String? = null; var source: String? = null
        var kids: JsonArray? = null
        if (v1) {
            HomeLayoutParser.badSection(o)?.let { return bad("$path: $it") }
            source = str(o["source"])!!
            if (!HomeLayoutParser.knownSource(source) || !HomeLayoutParser.shapeOk(type, source)) return bad("$path: unknown source or shape")
        } else {
            title = o["title"]?.let { str(it)?.takeIf { t -> t.length <= MAX_TITLE } ?: return bad("$path: bad title") }
            o["min_items"]?.let { if ((int(it) ?: 0) !in 1..50) return bad("$path: bad min_items") }
            source = o["source"]?.let { str(it)?.takeIf { s -> s.length <= 40 } ?: return bad("$path: bad source") }
            action = o["action"]?.let { str(it)?.takeIf { a -> a.startsWith("juke://") && a.length <= MAX_ACTION } ?: return bad("$path: bad action") }
            params = o["params"]?.let { params(it) ?: return bad("$path: bad params") }.orEmpty()
            style = o["style"]?.let { it as? JsonObject ?: return bad("$path: bad style") }?.let(::styleOf).orEmpty()
            val d = o["data"]?.let { it as? JsonObject ?: return bad("$path: bad data") }
            data = d?.let { data(it, type) ?: return bad("$path: bad data") }.orEmpty()
            REQUIRED[type]?.let { k -> if (d?.get(k)?.let { str(it)?.isNotEmpty() } != true) return bad("$path: data.$k required") }
            if (type == "hero" && data["image"] == null) return bad("$path: hero needs an image on an allowed host")
            kids = o["children"]?.let { it as? JsonArray ?: return bad("$path: bad children") }
            if (kids != null && type !in CONTAINERS) return bad("$path: $type cannot have children")
            if (type == "shelf") {
                if ((source == null) == (kids == null)) return bad("$path: shelf needs exactly one of source or children")
                if (source != null && (source == "ytm_moods" || !HomeLayoutParser.knownSource(source))) return bad("$path: unknown source $source")
                params["item"]?.let { if (it !in ITEM_TYPES) return bad("$path: unknown params.item $it") }
            }
            if (type == "chips" && source != "ytm_moods") return bad("$path: chips needs source ytm_moods")
        }

        val own = mark()
        if (++count > MAX_NODES) { overflow = true; return bad("more than $MAX_NODES nodes") }
        surviving += path
        if (!v1) {
            o["style"]?.let { (it as JsonObject).forEach { (k, v) -> if (k in TOKENS && !tokenOk(k, v)) styleDropped += "$path:$k" } }
            for (k in listOf("image", "url")) {
                val u = (o["data"] as? JsonObject)?.get(k)?.let { (it as JsonPrimitive).content } ?: continue
                if (!(k == "url" && type != "image") && !HomeHead.allowedImage(u)) imageOmitted += path
            }
            if (action != null && parseAction(action) == null) { noAction += path; action = null }
        }
        if (kids == null || v1) return if (type in CONTAINERS) UiNode.Container(type, id, style, action, source, title, params, emptyList()) else UiNode.Leaf(type, id, style, action, source, data)
        val seen = HashSet<String>()
        val out = ArrayList<UiNode>()
        for (c in kids.take(MAX_CHILDREN)) {
            val cid = ((c as? JsonObject)?.get("id") as? JsonPrimitive)?.takeIf { it.isString }?.content
            if (cid != null && cid in seen) { bad("$path/$cid: duplicate id", null); continue }
            val before = mark()
            val child = node(c, path, depth + 1, false, type)
            if (child != null && type == "shelf" && out.isNotEmpty() && child.type != out[0].type) { // a shelf holds one kind of child
                rollback(before); bad("$path/${child.id}: shelf children must all be ${out[0].type}", child.type)
            } else child?.let(out::add)
            if (cid != null && ID.matches(cid)) seen += cid
        }
        if (type == "shelf" && out.size < 2) { rollback(own); return bad("$path: shelf has fewer than 2 children", type) }
        return UiNode.Container(type, id, style, action, source, title, params, out)
    }

    /** [m] is `<path>: <reason>`; the kind says what to report: unknown_type, style (a rule of the visual spec) or bad_section (an invalid field). */
    private fun bad(m: String, type: String? = lastType): UiNode? {
        why = m
        val reason = m.substringAfter(": ", m)
        val kind = when {
            reason.startsWith("unknown type") -> "unknown_type"
            STYLE_REASONS.any { reason.contains(it) } -> "style"
            else -> "bad_section"
        }
        drops += NodeDrop(kind, type, m.substringBefore(": ", ""), reason)
        return null
    }

    /** Known keys with a known token only; the rest is ignored and the renderer's default applies. */
    private fun styleOf(o: JsonObject): Map<String, String> =
        o.mapNotNull { (k, v) -> str(v)?.takeIf { tokenOk(k, v) }?.let { k to it } }.toMap()

    /** In the vocabulary; `display` is reserved for the Home greeting, so a layout never gets it. */
    private fun tokenOk(k: String, v: JsonElement) = str(v)?.let { it in TOKENS[k].orEmpty() && !(k == "text" && it == "display") } == true

    /** Primitives only, <= 500 chars; an `image` (or an `image` node's `url`) outside the allow-list is omitted, the node stays. */
    private fun data(o: JsonObject, type: String): Map<String, String>? {
        val out = LinkedHashMap<String, String>()
        for ((k, v) in o) {
            if (v !is JsonPrimitive || v is JsonNull || v.content.length > MAX_TEXT) return null
            if (k == "title" && v.isString && v.content.length > MAX_TITLE) return null
            if ((k == "image" || (k == "url" && type == "image")) && !HomeHead.allowedImage(v.content)) continue
            out[k] = if (k == "image" || (k == "url" && type == "image")) HomeHead.art(v.content) else v.content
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
        /** The static tree types the layout parser hands to the decoder. */
        val TYPES = CONTAINERS + LEAVES
        /** Home chrome drawn from app state: the mood row and the Spun card. */
        val CHROME = setOf("chips", "spun_card")
        private val NEW_TYPES = TYPES + CHROME + "banner"
        private val V1_BOUND = HomeLayoutParser.TYPES - "banner"
        private val STYLE_REASONS = listOf("only inside", "deeper than", "hero needs", "shelf has fewer", "shelf children", "no text", "pill button", "more than 2 images", "more than 12 children", "more than 20 children", "surface below")
        private val SHELF_ONLY = setOf("wide_card", "chip")
        private val ITEM_TYPES = setOf("tile", "wide_card", "hero", "chip", "text_block")
        /** Required string in `data` per type. */
        private val REQUIRED = mapOf("tile" to "title", "wide_card" to "title", "hero" to "title", "chip" to "label", "text_block" to "body",
            "banner" to "title", "text" to "text", "image" to "url", "button" to "label")

        private val SPACE = setOf("xs", "s", "m", "l", "xl")
        /** The closed style vocabulary (renderer visual spec section 1, 34 tokens), equal to the Worker's `TOKENS`. */
        val TOKENS: Map<String, Set<String>> = mapOf(
            "text" to setOf("display", "title.lg", "title.md", "body", "caption", "label"),
            "weight" to setOf("semibold", "bold"),
            "color" to setOf("on_surface", "muted", "accent"),
            "surface" to setOf("plain", "glass.thin", "glass", "glass.raised"),
            "padding" to SPACE, "gap" to SPACE, "size" to SPACE + setOf("thumb", "art", "cover", "fill"),
            "corner" to setOf("card", "art", "pill", "none"),
            "aspect" to setOf("1_1"),
            "align" to setOf("start", "center", "end"),
            "kind" to setOf("pill", "text"),
            "max_lines" to (1..6).map(Int::toString).toSet(),
        )
    }
}
