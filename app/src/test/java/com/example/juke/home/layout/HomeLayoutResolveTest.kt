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
        assertEquals(listOf("radio_0", "speed_dial", "radio_1", "forgotten", "radio_2", "trending", "rotation"), out.map { it.slotId })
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
}
