package com.example.juke.wrapped

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class WrappedLogicTest {

    private val full = WrappedReport(
        year = 2026, plays = 24940, skips = 120, skipRate = 0.25, minutes = 41525, activeDays = 237, longestStreak = 31,
        firstDay = "2026-01-01", lastDay = "2026-12-04", distinctSongs = 4862,
        activeDates = listOf("2026-01-01", "2026-01-02", "2026-03-10", "2026-03-11", "2026-03-12"),
        topSongs = listOf(TopSong("A", "X", 300, 90, "img")),
        topArtists = listOf(Ranked("ar1", "JANI", 900, null)),
        topAlbums = listOf(Ranked("al1", "Album", 400, null)),
        topGenres = listOf(Genre("desi hip hop", 900)),
        byHour = List(24) { if (it == 23) 500 else 10 },
        byWeekday = listOf(1, 2, 3, 4, 5, 9, 6),
        bySource = mapOf("search" to 600, "library" to 300, "" to 50),
        estimatedBefore = "2026-11-23",
    )

    @Test fun `wrapped shows from 5 to 31 December only`() {
        assertFalse(WrappedWindow.isOpen(LocalDate.of(2026, 12, 4)))
        assertTrue(WrappedWindow.isOpen(LocalDate.of(2026, 12, 5)))
        assertTrue(WrappedWindow.isOpen(LocalDate.of(2026, 12, 31)))
        assertFalse(WrappedWindow.isOpen(LocalDate.of(2027, 1, 1)))
        assertFalse(WrappedWindow.isOpen(LocalDate.of(2026, 11, 20)))
    }

    @Test fun `parses the worker response and tolerates old snapshots`() {
        val r = WrappedApi.parse(
            """{"year":2026,"generated_at":1,"plays":19,"skips":4,"skip_rate":0.4,"minutes":40,"active_days":3,"longest_streak":2,
               "first_day":"2026-03-01","last_day":"2026-11-23","distinct_songs":2,
               "top_songs":[{"song_key":"x|a","title":"x","artist":"a","spotify_id":"sp","album_id":"al","minutes":30,"plays":11,"image":"al-300"}],
               "top_artists":[{"id":"ar1","name":"Artist One","minutes":30,"image":"ar1-320"},{"id":"ar9","name":null,"minutes":1}],
               "top_albums":[],"top_genres":[{"genre":"pop","minutes":30}],
               "by_hour_minutes":[0,0,0,0,0,0,0,0,0,30,0,0,0,0,0,0,0,0,0,0,10,0,0,0],"by_weekday_minutes":[0,0,0,0,0,0,40],
               "by_source_minutes":{"playlist":10},"estimated_before":"2026-11-23","stale":true,"unknown_future_field":true}"""
        )
        assertEquals(19, r.plays)
        assertEquals("al-300", r.topSongs[0].image)
        assertNull(r.topArtists[1].name)
        assertTrue(r.activeDates.isEmpty()) // field missing in snapshots cached before it existed
        assertEquals("2026-11-23", r.estimatedBefore)
        assertTrue(r.stale)
        assertFalse(WrappedReport(year = 2026).stale) // fresh answers carry no flag
    }

    @Test fun `a year without listening is the empty card alone`() {
        assertEquals(listOf(Card.Empty), cardsFor(WrappedReport(year = 2026)))
    }

    @Test fun `cards without data are left out`() {
        val cards = cardsFor(full)
        assertEquals(Card.Open, cards.first())
        assertEquals(Card.HowCounted, cards.last())
        assertTrue(Card.Sources in cards && Card.TopAlbums in cards && Card.Sound in cards)

        val thin = full.copy(plays = 5, topAlbums = listOf(Ranked("al1", null, 4)), topArtists = emptyList(), bySource = mapOf("" to 9), byHour = List(24) { 0 })
        val c = cardsFor(thin)
        assertFalse(Card.Persona in c) // too few plays to read anything into
        assertFalse(Card.TopAlbums in c) // Spotify gave no album names
        assertFalse(Card.TopArtists in c)
        assertFalse(Card.Sources in c) // only a blank source
        assertFalse(Card.When in c)
        assertTrue(Card.Sound in c) // always present: genres or its empty state
    }

    @Test fun `persona reads time of day and repeats`() {
        val p = personaFor(full)
        assertEquals("Night", p.first)
        assertEquals("Regular", p.second) // 24940 / 4862 ≈ 5.1 plays per song
        assertEquals("Mostly around 11 pm", p.traits[0].second)
        assertEquals("Skips now and then", p.traits[2].second)
        assertEquals(2, personaFor(full.copy(skips = 0)).traits.size) // no skip data, no skip trait
    }

    @Test fun `hour labels`() {
        assertEquals("12 am", hourLabel(0))
        assertEquals("9 am", hourLabel(9))
        assertEquals("12 pm", hourLabel(12))
        assertEquals("11 pm", hourLabel(23))
    }

    @Test fun `sources drop blanks and sort by minutes`() {
        assertEquals(listOf("search" to 600, "library" to 300), sources(full))
        assertEquals("63% of your minutes started with a search.", sourceSentence("search", 63))
        assertEquals("40% of your minutes started from playlists.", sourceSentence("playlist", 40))
    }

    @Test fun `digits for the counter`() {
        assertEquals(listOf(4, 1, 5, 2, 5), digits(41525))
        assertEquals(listOf(0), digits(0))
    }

    @Test fun `calendar marks listened, quiet and future days`() {
        val months = calendar(2026, full.activeDates, LocalDate.of(2026, 12, 5))
        assertEquals(12, months.size)
        assertEquals(31, months[0].size)
        assertEquals(28, months[1].size)
        assertEquals(DayMark.Listened, months[0][0])
        assertEquals(DayMark.Quiet, months[0][2])
        assertEquals(DayMark.Quiet, months[11][4]) // 5 Dec, today, no listening yet
        assertEquals(DayMark.Future, months[11][5])
    }

    @Test fun `streak picks the longest run`() {
        assertEquals(setOf("2026-03-10", "2026-03-11", "2026-03-12"), streakDates(full.activeDates))
        assertTrue(streakDates(emptyList()).isEmpty())
    }

    @Test fun `measured plays come back from skips and the rate`() {
        assertEquals(992, measuredPlays(full.copy(skips = 497, skipRate = 0.501)))
        assertNull(measuredPlays(full.copy(skips = 0, skipRate = 0.0)))
    }

    @Test fun `genre names are title cased`() {
        assertEquals("Desi Hip Hop", genreName("desi hip hop"))
    }
}
