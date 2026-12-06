package com.example.juke.home.layout

import com.example.juke.home.FeedSong
import com.example.juke.home.HomeSection
import com.example.juke.models.Track
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeLayoutResolveTest {
    private fun tracks(n: Int) = (1..n).map { Track(uuid = "t$it", title = "t$it", artist = "a$it", durationSec = 1) }
    private fun songs(n: Int) = (1..n).map { FeedSong("s$it", "s$it", "a", "", null) }
    private val seed = Track(uuid = "u", title = "Kesariya", artist = "Arijit", durationSec = 1)
    private val parts = HomeParts(
        page1 = listOf(
            HomeSection.QuickPicks("s0-u", "Quick picks", songs(20), seed),
            HomeSection.SongRow("s1-u", "Because you played Kesariya", songs(5), seed),
            HomeSection.SongRow("s2-u", "Fresh finds", songs(6), seed),
        ),
        speedDial = tracks(9), forgotten = tracks(5), rotation = tracks(12), trending = songs(12),
    )

    private fun layout(vararg sections: String) = HomeLayoutParser.parse(
        """{"v":1,"id":"t","screen":"home","sections":[${sections.joinToString(",")}]}""", 36, Instant.EPOCH
    ).layout!!
    private fun sec(id: String, type: String, source: String, extra: String = "") =
        """{"id":"$id","type":"$type","source":"$source"${if (extra.isEmpty()) "" else ",$extra"}}"""
    private fun place(l: HomeLayout) = HomeHead.place(parts, l)

    @Test fun `layout order wins and every slot is recorded`() {
        val out = place(layout(sec("trend", "ranked", "ytm_trending"), sec("r0", "auto", "radio_page:0"), sec("dial", "speed_dial", "local_speed_dial")))
        assertEquals(listOf("trend", "r0", "dial", "extra_1", "extra_2"), out.map { it.slotId })
        assertEquals(listOf("trend", "s0-u", "dial", "s1-u", "s2-u"), out.map { it.section.id })
    }

    @Test fun `local sections take the layout id, radio keeps the pager id`() {
        val out = place(layout(sec("my_dial", "speed_dial", "local_speed_dial"), sec("r", "auto", "radio_page:1")))
        assertEquals(listOf("my_dial", "s1-u"), out.take(2).map { it.section.id })
    }

    @Test fun `radio sections no slot mentions are appended in pager order`() {
        val out = place(layout(sec("r1", "auto", "radio_page:1")))
        assertEquals(listOf("s1-u", "s0-u", "s2-u"), out.map { it.section.id })
        assertEquals(listOf("r1", "extra_0", "extra_2"), out.map { it.slotId })
    }

    @Test fun `the same radio page twice is placed once`() {
        val out = place(layout(sec("a", "auto", "radio_page:0"), sec("b", "auto", "radio_page:0")))
        assertEquals(1, out.count { it.section.id == "s0-u" })
    }

    @Test fun `limit and min_items`() {
        val out = place(layout(sec("d", "speed_dial", "local_speed_dial", "\"params\":{\"limit\":3},\"min_items\":3"), sec("e", "local_row", "local_forgotten", "\"params\":{\"limit\":2},\"min_items\":3")))
        assertEquals(3, (out.first { it.slotId == "d" }.section as HomeSection.SpeedDial).tracks.size)
        assertTrue(out.none { it.slotId == "e" })
    }

    @Test fun `shape override rebuilds a radio section`() {
        val out = place(layout(sec("h", "hero_mix", "radio_page:1"), sec("q", "ranked", "radio_page:0", "\"params\":{\"play_all\":false}")))
        val hero = out[0].section as HomeSection.HeroMix
        assertEquals("s1-u", hero.id); assertEquals("Based on Arijit", hero.subtitle)
        assertEquals(false, (out[1].section as HomeSection.Ranked).playAll)
    }

    @Test fun `title templates fill known slots and fall back on unknown ones`() {
        val out = place(layout(
            sec("a", "auto", "radio_page:1", "\"title\":\"More like {seed_title} by {seed_artist}\""),
            sec("b", "auto", "radio_page:2", "\"title\":\"For {nobody}\"")))
        assertEquals("More like Kesariya by Arijit", out[0].section.title)
        assertEquals("Fresh finds", out[1].section.title)
    }

    @Test fun `see_all comes from params`() {
        val out = place(layout(sec("r", "local_row", "local_rotation", "\"params\":{\"see_all\":true}"), sec("f", "local_row", "local_forgotten")))
        assertEquals(true, (out[0].section as HomeSection.LocalRow).seeAll)
        assertEquals(false, (out[1].section as HomeSection.LocalRow).seeAll)
    }

    @Test fun `trending as quick picks has no seed`() {
        val s = place(layout(sec("t", "quick_picks", "ytm_trending"))).first().section as HomeSection.QuickPicks
        assertEquals(null, s.seed)
    }

    @Test fun `default layout slots use manifest ids`() {
        val out = HomeHead.place(parts)
        assertEquals(listOf("moods", "spun", "radio_0", "speed_dial", "radio_1", "forgotten", "radio_2", "trending", "rotation"), out.map { it.slotId })
    }

    @Test fun `a banner is placed by its layout id and drops an image from a host outside the allowlist`() {
        val l = layout("""{"id":"promo","type":"banner","min_app":1,"data":{"title":"Hi","image":"https://evil.example/p.png"},"action":"juke://screen/spun"}""",
            """{"id":"ok","type":"banner","min_app":1,"data":{"title":"Ok","image":"https://i.ytimg.com/vi/x/hq.jpg"}}""")
        val out = place(l)
        val a = out[0].section as HomeSection.Banner; val b = out[1].section as HomeSection.Banner
        assertEquals(listOf("promo", "ok"), out.take(2).map { it.slotId })
        assertEquals(null, a.image); assertEquals("juke://screen/spun", a.action); assertEquals("https://i.ytimg.com/vi/x/hq.jpg", b.image)
        assertEquals("static", out[0].source)
    }

    // --- source-bound shelves (v2): items are built on this phone from the source and drawn by tile / wide_card ---
    private fun shelf(id: String, source: String, extra: String = "") =
        """{"type":"shelf","id":"$id","source":"$source","min_app":36,"title":"T"${if (extra.isEmpty()) "" else ",$extra"}}"""
    private fun v2(vararg s: String, p: HomeParts = parts) =
        HomeHead.place(p, HomeLayoutParser.parse("""{"v":2,"id":"t","screen":"home","sections":[${s.joinToString(",")}]}""", 36, Instant.EPOCH).layout!!)
    private fun tree(p: Placed) = (p.section as HomeSection.RemoteCard).tree as UiNode.Container

    @Test fun `a source-bound shelf draws the source's items as tiles`() {
        val p = v2(shelf("rot", "local_rotation", "\"params\":{\"limit\":3}")).first()
        val t = tree(p)
        assertEquals("rot", p.slotId); assertEquals("local_rotation", p.source); assertEquals("T", t.title)
        assertEquals(listOf("tile", "tile", "tile"), t.children.map { it.type }) // limit 3
        assertEquals(listOf("t1", "t2", "t3"), (t.children as List<UiNode>).map { (it as UiNode.Leaf).data["title"] })
        assertEquals(null, t.source)
    }

    @Test fun `radio songs become tiles that play, and an album source gives wide_cards`() {
        val songTile = tree(v2(shelf("r", "radio_page:1")).first()).children.first() as UiNode.Leaf
        assertEquals("s1", songTile.data["title"]); assertEquals("juke://play/s1?t=s1&a=a", songTile.action)
        val withAlbums = parts.copy(releases = listOf(
            com.example.juke.models.SpotifyAlbum(artists = emptyList(), externalUrls = com.example.juke.models.SpotifyExternalUrls(), id = "4aawyAB9vmqN3uQ7FjRGTy", images = emptyList(), name = "Al1"),
            com.example.juke.models.SpotifyAlbum(artists = emptyList(), externalUrls = com.example.juke.models.SpotifyExternalUrls(), id = "0TnOYISbd1XYRBk9myaseg", images = emptyList(), name = "Al2"),
        ))
        val wide = tree(v2(shelf("rel", "spotify_releases"), p = withAlbums).first()).children
        assertEquals(listOf("wide_card", "wide_card"), wide.map { it.type })
        assertEquals("juke://album/4aawyAB9vmqN3uQ7FjRGTy", wide[0].action)
    }

    @Test fun `a source with fewer than two items leaves its shelf out`() {
        assertEquals(false, v2(shelf("rel", "spotify_releases"), shelf("one", "local_rotation", "\"params\":{\"limit\":1}")).any { it.slotId == "rel" || it.slotId == "one" })
    }
}
