package com.example.juke.home.layout

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import java.time.Instant
import java.time.OffsetDateTime

/** A validated v1 section. Unknown fields are dropped; only what Home uses is kept. */
data class LayoutSection(
    val id: String,
    val type: String,
    val source: String,
    val title: String? = null,
    val minItems: Int = 1,
    val limit: Int? = null,
    val seeAll: Boolean? = null,
    val playAll: Boolean? = null,
    /** `banner` only: the static content (no source) and the optional `juke://` action, kept as written. */
    val banner: BannerData? = null,
    val action: String? = null,
    /** A static Stage 4 node (no source), validated. */
    val node: UiNode? = null,
)

data class BannerData(val title: String, val body: String? = null, val image: String? = null, val button: String? = null)

data class HomeLayout(val id: String, val sections: List<LayoutSection>)

/** Something the client reports as `ui_error` (kind: unknown_type, bad_section, layout_invalid). */
data class LayoutIssue(val kind: String, val sectionId: String?, val detail: String, val nodeType: String? = null, val path: String? = null)

/** [layout] is null when the whole document is rejected (then [issues] says why). */
class ParsedLayout(val layout: HomeLayout?, val issues: List<LayoutIssue>)

/**
 * Lenient parser for the layout document (design section 3.2): every section is checked on its own and a bad one is
 * skipped, never fatal. Mirrors `survivingIds` in the Worker's `layouts/validate.ts`; both run the same fixture corpus.
 */
object HomeLayoutParser {
    const val MAX_BYTES = 64 * 1024
    internal const val MAX_SECTIONS = 40
    internal val TYPES = setOf("auto", "quick_picks", "speed_dial", "song_row", "local_row", "releases", "hero_mix", "ranked", "banner")
    private val ID = Regex("^[a-z0-9_-]{1,40}$")
    private val SOURCE = Regex("^[a-z_]+(:[0-9]{1,2})?$")
    private val RADIO_SOURCE = Regex("^radio_page:\\d{1,2}$")
    private val DATE = Regex("^\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d(\\.\\d+)?(Z|[+-]\\d\\d:\\d\\d)$")
    private val RADIO_SHAPES = setOf("song_row", "hero_mix", "quick_picks", "ranked")
    private val SHAPES = mapOf(
        "ytm_trending" to setOf("ranked", "song_row", "quick_picks"),
        "local_speed_dial" to setOf("local_row", "speed_dial"),
        "local_forgotten" to setOf("local_row", "speed_dial"),
        "local_rotation" to setOf("local_row", "speed_dial"),
        "spotify_releases" to setOf("releases"),
    )

    fun parse(text: String, app: Int, now: Instant): ParsedLayout {
        val issues = mutableListOf<LayoutIssue>()
        fun reject(detail: String): ParsedLayout { issues += LayoutIssue("layout_invalid", null, detail); return ParsedLayout(null, issues) }
        if (text.toByteArray(Charsets.UTF_8).size > MAX_BYTES) return reject("larger than 64 KiB")
        val doc = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: return reject("not a JSON object")
        val raw = doc["sections"] as? kotlinx.serialization.json.JsonArray ?: return reject("no sections array")
        val nodes = UiNodeDecoder(app, now)
        val seen = HashSet<String>()
        val out = mutableListOf<LayoutSection>()
        for (el in raw.take(MAX_SECTIONS)) {
            val s = el as? JsonObject
            val bad = if (s == null) "not an object" else badSection(s)
            if (bad != null) { issues += LayoutIssue("bad_section", (s?.get("id") as? JsonPrimitive)?.takeIf { it.isString }?.content, bad); continue }
            s!!
            val id = str(s["id"])!!
            if (!seen.add(id)) { issues += LayoutIssue("bad_section", id, "duplicate id"); continue }
            val type = str(s["type"])!!
            val banner = type == "banner"
            val static = isStatic(s)
            val source = if (static) str(s["source"]) ?: "static" else str(s["source"])!!
            val minApp = int(s["min_app"]); val maxApp = int(s["max_app"])
            val outsideApp = (minApp != null && minApp > app) || (maxApp != null && maxApp < app)
            val known = (type in TYPES || static) && (static || knownSource(source))
            if (!known) { if (!outsideApp) issues += LayoutIssue("unknown_type", id, "$type/$source"); continue }
            if (!static && !shapeOk(type, source)) { issues += LayoutIssue("bad_section", id, "type $type does not fit $source"); continue }
            if (outsideApp) continue
            str(s["start"])?.let { if (now < instant(it)) continue }
            str(s["end"])?.let { if (now >= instant(it)) continue }
            var node: UiNode? = null
            if (static && !banner) {
                node = nodes.decode(s)
                if (node == null) continue // the decoder's drops say why (below)
            }
            val params = s["params"] as? JsonObject
            out += LayoutSection(
                id, type, source, str(s["title"]), int(s["min_items"]) ?: 1,
                int(params?.get("limit")), bool(params?.get("see_all")), bool(params?.get("play_all")),
                banner = if (banner) (s["data"] as JsonObject).let { d -> BannerData(str(d["title"])!!, str(d["body"]), str(d["image"]), str(d["button"])) } else null,
                action = str(s["action"]), node = node,
            )
        }
        nodes.drops.forEach { issues += LayoutIssue(it.kind, it.path.substringBefore('/').ifEmpty { null }, it.reason, it.type ?: "unknown", it.path) }
        if (nodes.overflow) return reject("more than ${UiNodeDecoder.MAX_NODES} nodes")
        if (out.isEmpty()) return reject("no section survives")
        return ParsedLayout(HomeLayout(str(doc["id"]).orEmpty(), out), issues)
    }

    /** A node the decoder handles: a banner, a Stage 4 tree type (a `shelf` may carry a source), or chrome (`chips` carries its `ytm_moods` source). */
    private fun isStatic(s: JsonObject) = str(s["type"]).let { it == "banner" || (it in UiNodeDecoder.TYPES && (s["source"] == null || it == "shelf")) || it in UiNodeDecoder.CHROME }

    private fun sourceName(s: String) = if (RADIO_SOURCE.matches(s)) "radio" else s
    internal fun knownSource(s: String) = sourceName(s) == "radio" || s in SHAPES
    internal fun shapeOk(type: String, source: String) =
        type == "auto" || (if (sourceName(source) == "radio") RADIO_SHAPES else SHAPES[source].orEmpty()).contains(type)

    private fun str(e: JsonElement?): String? = (e as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun num(e: JsonElement?): Double? = (e as? JsonPrimitive)?.takeUnless { it.isString || it is JsonNull }?.doubleOrNull
    private fun int(e: JsonElement?): Int? = num(e)?.takeIf { it == Math.rint(it) && it in -2e9..2e9 }?.toInt()
    private fun bool(e: JsonElement?): Boolean? = (e as? JsonPrimitive)?.takeUnless { it.isString || it is JsonNull }?.booleanOrNull
    private fun instant(s: String): Instant = OffsetDateTime.parse(s).toInstant()
    internal fun instantOrNull(e: JsonElement): Instant? = if (validInstant(e)) instant(str(e)!!) else null
    private fun validInstant(e: JsonElement) = str(e)?.let { DATE.matches(it) && runCatching { instant(it) }.isSuccess } == true

    /** Why a section is structurally invalid, or null. */
    internal fun badSection(s: JsonObject): String? {
        if (str(s["id"])?.let { ID.matches(it) } != true) return "bad id"
        if (str(s["type"]) == null) return "bad type"
        val banner = str(s["type"]) == "banner"
        val static = isStatic(s) // a static node: no source needed
        if ((s["source"] != null || !static) && str(s["source"])?.let { SOURCE.matches(it) } != true) return "bad source"
        s["action"]?.let { if (str(it)?.let { a -> a.startsWith("juke://") && a.length <= 1000 } != true) return "bad action" }
        if (banner) {
            val d = s["data"] as? JsonObject
            if (d == null || str(d["title"]).isNullOrEmpty()) return "bad data"
            for ((k, v) in d) if (v !is JsonPrimitive || v is JsonNull || (v.isString && v.content.length > 500)) return "bad data.$k"
            if (str(d["title"])!!.length > 120) return "bad data.title"
            for (k in listOf("body", "image", "button")) d[k]?.let { if (str(it) == null) return "bad data.$k" }
        }
        s["title"]?.let { if ((str(it)?.length ?: 999) > 120) return "bad title" }
        s["min_items"]?.let { if (int(it) !in 1..50) return "bad min_items" }
        s["min_app"]?.let { if ((int(it) ?: 0) < 1) return "bad min_app" }
        s["max_app"]?.let { if ((int(it) ?: 0) < 1) return "bad max_app" }
        for (k in listOf("start", "end")) s[k]?.let { if (!validInstant(it)) return "bad $k" }
        s["params"]?.let { p ->
            if (p !is JsonObject) return "bad params"
            for ((k, v) in p) {
                if (v !is JsonPrimitive || v is JsonNull) return "bad params.$k"
                if (k == "limit" && int(v) !in 1..50) return "bad params.limit"
                if ((k == "see_all" || k == "play_all") && bool(v) == null) return "bad params.$k"
            }
        }
        return null
    }
}
