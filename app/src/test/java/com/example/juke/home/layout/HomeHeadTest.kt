package com.example.juke.home.layout

import com.example.juke.home.FeedSong
import com.example.juke.home.HomeSection
import com.example.juke.models.SpotifyAlbum
import com.example.juke.models.Track
import org.junit.Assert.assertEquals
import org.junit.Test

/** Characterization of Home's head order as it was before layouts; the layout resolver must keep producing exactly this. */
class HomeHeadTest {
    private fun tracks(n: Int) = (1..n).map { Track(uuid = "t$it", title = "t$it", artist = "a$it", durationSec = 1) }
    private fun songs(n: Int, p: String = "s") = (1..n).map { FeedSong("$p$it", "$p$it", "a", "", null) }
    private fun radio(i: Int): HomeSection = when (i) {
        0 -> HomeSection.QuickPicks("s0-u", "Quick picks", songs(20), null)
        1 -> HomeSection.SongRow("s1-u", "Because you played X", songs(5, "r"), null)
        else -> HomeSection.SongRow("s2-u", "Fresh finds", songs(6, "f"), null)
    }
    private fun album(id: String) = SpotifyAlbum(artists = emptyList(), externalUrls = com.example.juke.models.SpotifyExternalUrls(), id = id, images = emptyList(), name = id)
    private val albums = listOf(album("al1"), album("al2"))
    private val full = HomeParts(
        page1 = listOf(radio(0), radio(1), radio(2)), speedDial = tracks(9), forgotten = tracks(5),
        rotation = tracks(12), releases = albums, trending = songs(12, "tr"),
    )

    /** class:id:title:count, of the data sections: the layout-driven chrome (mood row, Spun card) is checked on its own. */
    private fun shape(l: List<HomeSection>) = l.filterNot { it is HomeSection.RemoteCard }.map {
        val n = when (it) {
            is HomeSection.QuickPicks -> it.songs.size; is HomeSection.SongRow -> it.songs.size; is HomeSection.HeroMix -> it.songs.size
            is HomeSection.Ranked -> it.songs.size; is HomeSection.SpeedDial -> it.tracks.size; is HomeSection.LocalRow -> it.tracks.size
            is HomeSection.Releases -> it.albums.size; is HomeSection.Banner -> 1; is HomeSection.RemoteCard -> 1
        }
        "${it::class.simpleName}:${it.id}:${it.title}:$n"
    }

    @Test fun `everything present`() = assertEquals(
        listOf(
            "QuickPicks:s0-u:Quick picks:20", "SpeedDial:speed_dial:Speed dial:9", "SongRow:s1-u:Because you played X:5",
            "LocalRow:forgotten:Forgotten favourites:5", "Releases:releases:New releases:2", "SongRow:s2-u:Fresh finds:6",
            "Ranked:trending:Trending songs:10", "LocalRow:rotation:Back in rotation:12",
        ), shape(HomeHead.build(full))
    )

    @Test fun `one radio section only`() = assertEquals(
        listOf(
            "QuickPicks:s0-u:Quick picks:20", "SpeedDial:speed_dial:Speed dial:9", "LocalRow:forgotten:Forgotten favourites:5",
            "Releases:releases:New releases:2", "Ranked:trending:Trending songs:10", "LocalRow:rotation:Back in rotation:12",
        ), shape(HomeHead.build(full.copy(page1 = listOf(radio(0)))))
    )

    @Test fun `no releases`() = assertEquals(
        false, shape(HomeHead.build(full.copy(releases = emptyList()))).any { it.startsWith("Releases") }
    )

    @Test fun `speed dial of 3 is dropped, 4 kept`() {
        assertEquals(false, shape(HomeHead.build(full.copy(speedDial = tracks(3)))).any { it.startsWith("SpeedDial") })
        assertEquals(true, shape(HomeHead.build(full.copy(speedDial = tracks(4)))).any { it.startsWith("SpeedDial:speed_dial:Speed dial:4") })
    }

    @Test fun `forgotten of 2 is dropped, 3 kept`() {
        assertEquals(false, shape(HomeHead.build(full.copy(forgotten = tracks(2)))).any { it.contains("forgotten") })
        assertEquals(true, shape(HomeHead.build(full.copy(forgotten = tracks(3)))).any { it.contains("forgotten") })
    }

    @Test fun `trending is cut to 10`() =
        assertEquals(true, shape(HomeHead.build(full)).contains("Ranked:trending:Trending songs:10"))

    @Test fun `empty everything gives an empty head`() = assertEquals(emptyList<String>(), shape(HomeHead.build(HomeParts())))

    @Test fun `the head starts with the mood row and the Spun card, which the screen draws as it always did`() {
        val head = HomeHead.build(full)
        assertEquals(listOf("moods" to "chips", "spun" to "spun_card"), head.take(2).map { it.id to (it as HomeSection.RemoteCard).tree.type })
        assertEquals("QuickPicks", head[2]::class.simpleName)
        assertEquals(2, HomeHead.build(HomeParts()).size) // even with no data: the head is just the chrome
    }

    @Test fun `data sections keep their old positions and chrome reports -1`() {
        val tail = HomeSection.SongRow("tail-x", "More", songs(5, "x"), null)
        val slots = HomeHead.slots(HomeHead.place(full), listOf(tail))
        assertEquals(-1, slots["moods"]!!.position); assertEquals(-1, slots["spun"]!!.position)
        val data = HomeHead.place(full).filterNot { HomeHead.isChrome(it.section) }
        assertEquals(data.indices.toList(), data.map { slots[it.section.id]!!.position })
        assertEquals(data.size, slots["tail-x"]!!.position) // the tail continues after the data sections
    }
}
