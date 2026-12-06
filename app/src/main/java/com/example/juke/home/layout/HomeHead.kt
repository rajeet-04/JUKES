package com.example.juke.home.layout

import com.example.juke.home.FeedSong
import com.example.juke.home.HomeSection
import com.example.juke.models.SpotifyAlbum
import com.example.juke.models.Track

/** What Home's head is assembled from; each part lands on its own. */
data class HomeParts(
    val page1: List<HomeSection> = emptyList(),
    val speedDial: List<Track> = emptyList(),
    val forgotten: List<Track> = emptyList(),
    val rotation: List<Track> = emptyList(),
    val releases: List<SpotifyAlbum> = emptyList(),
    val trending: List<FeedSong> = emptyList(),
)

/** Where a section sits, for telemetry: the layout's slot id and source, and its position in the whole feed. */
data class Slot(val id: String, val source: String, val position: Int)

/** A section with the slot it was placed in. */
class Placed(val section: HomeSection, val slotId: String, val source: String)

object HomeHead {
    fun build(p: HomeParts, layout: HomeLayout = DEFAULT_LAYOUT): List<HomeSection> = place(p, layout).map { it.section }

    /**
     * Walks the layout in order and keeps each section its source can fill. Radio sections of page 1 that no
     * `radio_page:N` slot mentions follow, in pager order, so fetched songs are never lost.
     */
    fun place(p: HomeParts, layout: HomeLayout = DEFAULT_LAYOUT): List<Placed> {
        val out = ArrayList<Placed>()
        val used = HashSet<String>()
        fun add(s: HomeSection, slot: String, source: String) { if (used.add(s.id)) out += Placed(s, slot, source) }
        for (node in layout.sections) {
            node.banner?.let { b ->
                add(HomeSection.Banner(node.id, b.title, b.body, b.image?.takeIf(::allowedImage)?.let(::art), b.button, node.action), node.id, node.source)
                continue
            }
            node.node?.let { tree ->
                if (tree is UiNode.Container && tree.source != null) { // a source-bound shelf: draw the source's items
                    val produced = SectionSources.produce(tree.source, p) ?: continue
                    val kids = ShelfItems.build(produced.items, tree.params["item"], node.limit)
                    if (kids.size >= 2) add(HomeSection.RemoteCard(node.id, tree.copy(source = null, children = kids)), node.id, node.source)
                } else add(HomeSection.RemoteCard(node.id, tree), node.id, node.source)
                continue
            }
            val produced = SectionSources.produce(node.source, p) ?: continue
            build(node, produced)?.let { add(it, node.id, node.source) }
        }
        val referenced = layout.sections.mapNotNull { SectionSources.radioIndex(it.source) }.toSet()
        p.page1.forEachIndexed { i, s -> if (i !in referenced) add(s, "extra_$i", "radio_page:$i") }
        return out
    }

    /** The mood row and Spun card: layout-driven Home chrome, not a data section. */
    fun isChrome(s: HomeSection) = (s as? HomeSection.RemoteCard)?.tree?.type.let { it == "chips" || it == "spun_card" }

    /**
     * Telemetry slots by section id. Data sections are numbered 0, 1, 2... as before chrome was layout-driven, so events stay
     * comparable with older data; chrome reports position [CHROME_POSITION]. Tail sections continue after the head's data sections.
     */
    fun slots(head: List<Placed>, tail: List<HomeSection>): Map<String, Slot> {
        var n = 0
        val h = head.map { p -> p.section.id to Slot(p.slotId, p.source, if (isChrome(p.section)) CHROME_POSITION else n++) }
        return (h + tail.mapIndexed { i, s -> s.id to Slot("tail_$i", "radio_tail", n + i) }).toMap()
    }

    const val CHROME_POSITION = -1

    private fun build(node: LayoutSection, p: Produced): HomeSection? {
        val type = if (node.type == "auto") p.defaultShape else node.type
        val title = node.title?.let { template(it, p.slots) } ?: p.defaultTitle
        val id = p.id ?: node.id
        val playAll = node.playAll ?: true
        return when (val items = p.items) {
            is Items.Songs -> {
                val songs = items.songs.limited(node)
                when {
                    songs.size < node.minItems -> null
                    type == "quick_picks" -> HomeSection.QuickPicks(id, title, songs, items.seed, playAll)
                    type == "song_row" -> HomeSection.SongRow(id, title, songs, items.seed)
                    type == "hero_mix" -> items.seed?.let { HomeSection.HeroMix(id, title, "Based on ${it.artist}", songs, it) }
                    else -> HomeSection.Ranked(id, title, songs, playAll)
                }
            }
            is Items.Tracks -> items.tracks.limited(node).takeIf { it.size >= node.minItems }?.let {
                if (type == "speed_dial") HomeSection.SpeedDial(id, title, it) else HomeSection.LocalRow(id, title, it, node.seeAll ?: false)
            }
            is Items.Albums -> items.albums.limited(node).takeIf { it.size >= node.minItems }?.let { HomeSection.Releases(id, title, it) }
        }
    }

    private val IMAGE_HOSTS = setOf("i.ytimg.com", "lh3.googleusercontent.com", "i.scdn.co", "j.rajeet.in")

    /** https on a known image host only: a layout cannot make the app fetch from anywhere else. */
    internal fun allowedImage(url: String) =
        runCatching { java.net.URI(url) }.getOrNull()?.let { it.scheme == "https" && it.host?.lowercase() in IMAGE_HOSTS && it.rawUserInfo == null } == true

    private val YTIMG_ART = Regex("^(https://i\\.ytimg\\.com/vi/[^/]+/)(?:hq|sd)default(\\.jpg)$")

    /** Natives show YouTube art as `mqdefault`; a layout's `hqdefault` or `sddefault` is fetched as that, so a card costs the same bytes. */
    internal fun art(url: String) = YTIMG_ART.replace(url) { it.groupValues[1] + "mqdefault" + it.groupValues[2] }

    private fun <T> List<T>.limited(n: LayoutSection) = n.limit?.let(::take) ?: this

    private val SLOT = Regex("\\{([a-z_]+)\\}")

    /** `{name}` slots from a closed list; a title naming an unknown slot is dropped for the source's own title. */
    private fun template(t: String, slots: Map<String, String>): String? {
        var ok = true
        val out = SLOT.replace(t) { m -> slots[m.groupValues[1]] ?: run { ok = false; "" } }
        return out.takeIf { ok }
    }
}
