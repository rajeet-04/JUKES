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

    @Test fun `each song plays once and runs on until the next new one`() {
        val jani = SongRef("Since Tum", "JANI, Talha Anjum")
        val album = SongRef("HEARTBREAK CITY", "Umair, JANI", "sp2")
        val umair = SongRef("OBVIOUS", "Umair, Hasan Raheem")
        val r = full.copy(
            topSongs = listOf(TopSong("Jhol", "Maanu, Annural Khalid", 300, 90, "img", "sp1")),
            topArtists = listOf(Ranked("ar1", "JANI", 900, null, jani), Ranked("ar2", "Umair", 500, null, umair)),
            topAlbums = listOf(Ranked("al1", "Album", 400, null, album)),
            // the top genre's song is the artist's, already heard: the card takes the next genre's instead
            topGenres = listOf(Genre("desi hip hop", 900, jani), Genre("desi", 500, umair)),
        )
        val top = SongRef("Jhol", "Maanu, Annural Khalid", "sp1")
        val plan = cardsFor(r).zip(soundPlan(r)).toMap()
        assertEquals(top, plan[Card.Open])
        assertEquals(top, plan[Card.Minutes]) // runs on
        assertEquals(top, plan[Card.TopSongs])
        assertEquals(jani, plan[Card.TopArtists])
        assertEquals(album, plan[Card.TopAlbums])
        assertEquals(umair, plan[Card.Sound])
        assertEquals(umair, plan[Card.Share]) // no going back to an earlier song
        assertEquals(listOf(top, jani, album, umair), soundtrack(r))

        val repeats = r.copy(topGenres = listOf(Genre("desi hip hop", 900, jani)), topArtists = r.topArtists.take(1))
        assertEquals(album, cardsFor(repeats).zip(soundPlan(repeats)).toMap()[Card.Sound]) // only a repeat: the album's song runs on
        assertTrue(soundtrack(WrappedReport(year = 2026)).isEmpty())
        assertEquals(listOf(top), soundtrack(full.copy(topSongs = r.topSongs))) // an older snapshot without songs
    }

    @Test fun `a download or search result matches on title words and one shared artist`() {
        val song = SongRef("Jhol", "Maanu, Annural Khalid")
        assertTrue(sameSong("Jhol (feat. Annural Khalid)", "Maanu & Annural Khalid", song))
        assertTrue(sameSong("JHOL", "Annural Khalid", song))
        assertFalse(sameSong("Jhol", "Someone Else", song))
        assertFalse(sameSong("Jholi", "Maanu", song))
        assertFalse(sameSong("", "Maanu", song))
        assertFalse(sameSong("Jhol (Acoustic)", "Maanu, Annural Khalid", song)) // a search ranks it first
        assertFalse(sameSong("Majboor - Lost Frequencies Remix", "Sheheryar Rehan", SongRef("Majboor", "Sheheryar Rehan")))
        assertTrue(sameSong("Majboor (Unplugged)", "Sheheryar Rehan", SongRef("Majboor (Unplugged)", "Sheheryar Rehan")))
        assertTrue(sameSong("OBVIOUS (feat. Hasan Raheem)", "Umair", SongRef("OBVIOUS (feat. Hasan Raheem)", "Umair, Hasan Raheem")))
    }

    @Test fun `a full song is cut a third in, and never past its end`() {
        assertEquals(60_000L, clipStartMs(180)) // a 3 min song starts at 1:00
        assertEquals(0L, clipStartMs(35))
        assertEquals(15_000L, clipStartMs(45)) // the 30 s window still fits
    }

    @Test fun `milestones are reached at their mark and the next one is above`() {
        assertEquals("Sound Explorer", reached(SongMilestones, 4965)?.name)
        assertEquals(Milestone(5_000, "Walking Jukebox"), nextMilestone(SongMilestones, 4965))
        assertEquals("Walking Jukebox", reached(SongMilestones, 5_000)?.name) // exactly on the mark counts
        assertNull(reached(SongMilestones, 99))
        assertEquals("Headphones On", reached(MinuteMilestones, 43_403)?.name)
        assertEquals("Soundtracked", nextMilestone(MinuteMilestones, 43_403)?.name)
        assertNull(nextMilestone(MinuteMilestones, 250_000)) // past the top
        val names = (SongMilestones + MinuteMilestones).map { it.name }
        assertEquals(names.size, names.toSet().size) // every tag is unique
        assertTrue(SongMilestones.zipWithNext().all { (a, b) -> a.at < b.at } && MinuteMilestones.zipWithNext().all { (a, b) -> a.at < b.at })
    }

    @Test fun `the count stops at each milestone, easing in and out`() {
        val run = COUNT_RUN_MS.toFloat(); val hold = COUNT_HOLD_MS.toFloat()
        val marks = SongMilestones.map { it.at }
        assertEquals(listOf(100, 250, 500, 1_000, 2_000, 3_000, 4_965), countStops(4_965, marks))
        assertEquals(7 * COUNT_RUN_MS + 6 * COUNT_HOLD_MS, stagedDuration(4_965, marks))
        assertEquals(0f, stagedCount(4_965, marks, 0f))
        assertEquals(100 * cushion(0.5f), stagedCount(4_965, marks, run / 2), 0.01f) // half way through the first run
        assertTrue(stagedCount(4_965, marks, run / 40) < 1f) // a soft start
        assertEquals(100f, stagedCount(4_965, marks, run)) // lands on the mark
        assertEquals(100f, stagedCount(4_965, marks, run + hold - 1)) // and holds there
        assertTrue(stagedCount(4_965, marks, run + hold + 30) in 100f..110f) // then eases off again
        assertEquals(4_965f, stagedCount(4_965, marks, 30_000f))
        assertEquals(listOf(5_000), countStops(5_000, marks.filter { it > 5_000 })) // nothing below: one run
        assertEquals(COUNT_RUN_MS, stagedDuration(42, marks)) // below the first milestone: a single run, no hold
    }

    @Test fun `counter wheels roll with each run and rest squarely on whole digits`() {
        // the bug: at 43,403 the ten-thousands wheel sat a third of the way to 5
        val landed = Stage(20_000, 43_403, 1f)
        listOf(3, 0, 4, 3, 4).forEachIndexed { place, d ->
            val pos = wheelPosition(landed, place)
            assertEquals(d, kotlin.math.floor(pos).toInt() % 10)
            assertEquals(0f, pos - kotlin.math.floor(pos))
        }
        assertEquals(2.5f, wheelPosition(Stage(20_000, 30_000, 0.5f), 4)) // half way from 2 to 3
        assertEquals(10f, wheelPosition(Stage(10_000, 20_000, 1f), 0)) // the ones spin once round, not 10,000 times
        assertEquals(15f, wheelPosition(Stage(100, 250, 1f), 1)) // tens: 0 to 5 via a 15-digit roll (shows 15 % 10 = 5)
        assertEquals(Stage(100, 250, 0f), stageAt(4_965, SongMilestones.map { it.at }, (COUNT_RUN_MS + COUNT_HOLD_MS).toFloat()))
    }

    @Test fun `count picks up quickly and coasts into each mark`() {
        assertEquals(0f, cushion(0f)); assertEquals(1f, cushion(1f))
        val pts = (0..20).map { cushion(it / 20f) }
        assertTrue(pts.zipWithNext().all { (a, b) -> b >= a }) // never runs backwards
        assertTrue(cushion(0.5f) > 0.6f) // most of the way is covered early
        assertTrue(1 - cushion(0.8f) < 0.03f) // the last fifth is the slow coast
        assertTrue(cushion(0.05f) < 0.03f) // but it doesn't jump off the mark
    }

    @Test fun `tag changes while the count is slowing into the mark`() {
        assertEquals("Pressed Play", tagAt(MinuteMilestones, Stage(100, 500, 0.5f))?.name)
        assertEquals("Tuned In", tagAt(MinuteMilestones, Stage(100, 500, TAG_AT))?.name)
        assertNull(tagAt(MinuteMilestones, Stage(0, 100, 0.5f)))
        assertEquals("Headphones On", tagAt(MinuteMilestones, Stage(20_000, 43_403, 1f))?.name) // the target is no mark
        assertEquals(0, levelOf(MinuteMilestones, 99)); assertEquals(7, levelOf(MinuteMilestones, 43_403))
    }

    @Test fun `count rattles while it runs and jolts as it lands`() {
        val marks = MinuteMilestones.map { it.at }
        val lands = landings(43_403, marks)
        assertEquals(8, lands.size)
        assertEquals(COUNT_RUN_MS, lands[0])
        assertEquals(stagedDuration(43_403, marks), lands.last()) // the last landing is the end of the count
        assertEquals(0f, runSpeed(43_403, marks, 0f))
        assertTrue(runSpeed(43_403, marks, COUNT_RUN_MS * 0.3f) > 0.8f) // near top speed early in a run
        assertTrue(runSpeed(43_403, marks, COUNT_RUN_MS * 0.97f) < 0.1f) // all but still coasting into the mark
        assertEquals(0f, runSpeed(43_403, marks, COUNT_RUN_MS + 50f)) // resting on it
        assertEquals(0f, runSpeed(43_403, marks, 30_000f))
        assertEquals(0f, jolt(0f), 1e-6f); assertEquals(0f, jolt(JOLT_MS + 1f))
        assertTrue(kotlin.math.abs(jolt(16f)) > 0.7f) // hits hard straight away
        assertTrue((0..500).all { rattle(it) in -1f..1f })
        assertEquals(rattle(42), rattle(42))
        assertEquals(chips(3), chips(3)) // a replay throws the same chips
        assertTrue(chips(3) != chips(4))
        assertTrue(chips(0).all { it.vy < 0f && it.x in 0f..1f })
    }
}
