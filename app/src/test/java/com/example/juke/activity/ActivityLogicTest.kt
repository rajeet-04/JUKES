package com.example.juke.activity

import com.example.juke.database.PlayEventEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZonedDateTime

class ActivityLogicTest {
    private val today = LocalDate.of(2027, 1, 2) // a Saturday
    private fun d(s: String) = LocalDate.parse(s)

    private fun listen(day: String, title: String, ms: Long, artist: String = "A, B", hour: Int = 20, ids: List<String>? = null, album: String? = null) = PlayEventEntity(
        trackUuid = "u", songKey = title, startedAt = ZonedDateTime.parse("${day}T${hour.toString().padStart(2, '0')}:30:00+05:30[Asia/Kolkata]").toInstant().toEpochMilli(),
        localDate = day, timeZone = "Asia/Kolkata", listenedMs = ms, durationMs = ms, completed = true, skipped = false,
        title = title, artist = artist, artistSpotifyIds = ids, albumSpotifyId = album,
    )

    @Test fun `the running week is compared with the same days of last week`() {
        assertEquals(
            ActivitySpan(d("2026-12-28"), d("2027-01-03"), d("2026-12-21"), d("2026-12-26")),
            ActivityLogic.span(ActivityPeriod.WEEK, 0, today)
        )
        assertEquals(
            ActivitySpan(d("2026-12-21"), d("2026-12-27"), d("2026-12-14"), d("2026-12-20")),
            ActivityLogic.span(ActivityPeriod.WEEK, 1, today)
        )
    }

    @Test fun `months of different lengths stay inside themselves`() {
        // 31 March against February: no further than 28 February
        assertEquals(
            ActivitySpan(d("2027-03-01"), d("2027-03-31"), d("2027-02-01"), d("2027-02-28")),
            ActivityLogic.span(ActivityPeriod.MONTH, 0, d("2027-03-31"))
        )
        assertEquals(d("2027-02-28"), ActivityLogic.span(ActivityPeriod.MONTH, 1, d("2027-03-31")).to)
        assertEquals(
            ActivitySpan(d("2026-01-01"), d("2026-12-31"), d("2025-01-01"), d("2025-12-31")),
            ActivityLogic.span(ActivityPeriod.YEAR, 1, today)
        )
        assertEquals(12, ActivityLogic.monthsBack(d("2026-01-20"), today))
    }

    @Test fun `all runs to today and has nothing to compare with`() {
        assertEquals(ActivitySpan(d("2020-01-01"), today), ActivityLogic.span(ActivityPeriod.ALL, 0, today))
    }

    @Test fun `listens still on the phone are added to the server's totals`() {
        val span = ActivityLogic.span(ActivityPeriod.WEEK, 0, today)
        val server = ActivityReport(
            ms = 100_000, plays = 2, songs = 1, days = listOf(ActivityDay("2027-01-01", 100_000, 2)), hours = List(24) { if (it == 20) 100_000 else 0 },
            topSongs = listOf(ActivitySong("Song", "A, B", "art", ms = 100_000, plays = 2)), topArtists = listOf(ActivityArtist("A", 100_000, 2), ActivityArtist("B", 100_000, 2)),
            topAlbums = listOf(ActivityAlbum("al", "Album", null, 100_000, 2)), prev = ActivityTotal(50_000, 1), firstDay = "2026-12-01",
        )
        val r = ActivityLogic.withLocal(server, listOf(
            listen("2027-01-02", "song", 60_000, album = "al"),
            listen("2027-01-02", "Other", 200_000, artist = "Tyler, The Creator", hour = 0, ids = listOf("one")),
            listen("2026-12-22", "Song", 10_000), // last week: only the comparison
        ), span)
        assertEquals(360_000, r.ms)
        assertEquals(4, r.plays)
        assertEquals(2, r.songs)
        assertEquals(listOf("2027-01-01" to 100_000L, "2027-01-02" to 260_000L), r.days.map { it.day to it.ms })
        assertEquals(listOf("Other" to 200_000L, "Song" to 160_000L), r.topSongs.map { it.title to it.ms })
        assertEquals("art", r.topSongs[1].image)
        assertEquals(listOf("Tyler, The Creator" to 200_000L, "A" to 160_000L, "B" to 160_000L), r.topArtists.map { it.name to it.ms })
        assertEquals(160_000, r.topAlbums.single().ms)
        assertEquals(200_000L, r.hours[0])
        assertEquals(160_000L, r.hours[20])
        assertEquals(ActivityTotal(60_000, 2), r.prev)
    }

    @Test fun `a first listen shows before anything was synced`() {
        val r = ActivityLogic.withLocal(ActivityReport(), listOf(listen("2027-01-02", "Song", 60_000)), ActivityLogic.span(ActivityPeriod.WEEK, 0, today))
        assertEquals("2027-01-02", r.firstDay)
        assertEquals(60_000, r.ms)
        assertEquals(1, r.songs)
    }

    @Test fun `bars cover every day or month and mark the estimated ones`() {
        val week = ActivityLogic.span(ActivityPeriod.WEEK, 0, today)
        val r = ActivityReport(days = listOf(ActivityDay("2026-12-29", 5), ActivityDay("2026-12-31", 7)), estimatedBefore = "2026-12-30", firstDay = "2026-11-20")
        val bars = ActivityLogic.bars(ActivityPeriod.WEEK, week, r)
        assertEquals(listOf(0L, 5L, 0L, 7L, 0L, 0L, 0L), bars.map { it.ms })
        assertTrue(bars[1].estimated && !bars[3].estimated)
        val all = ActivityLogic.bars(ActivityPeriod.ALL, ActivityLogic.span(ActivityPeriod.ALL, 0, today), r)
        assertEquals(listOf("2026-11-01" to 0L, "2026-12-01" to 12L, "2027-01-01" to 0L), all.map { it.start.toString() to it.ms })
        assertEquals(12, ActivityLogic.bars(ActivityPeriod.YEAR, ActivityLogic.span(ActivityPeriod.YEAR, 0, today), r).size)
    }

    @Test fun `durations and comparisons read naturally`() {
        assertEquals(listOf("0 min", "Under 1 min", "45 min", "1 h", "12 h 40 min"), listOf(0L, 20_000, 2_700_000, 3_600_000, 45_600_000).map(ActivityLogic::duration))
        val week = ActivityLogic.span(ActivityPeriod.WEEK, 0, today)
        val r = ActivityReport(ms = 7_200_000, firstDay = week.prevFrom.toString(), prev = ActivityTotal(3_600_000, 3))
        assertEquals("1 h more than this point last week", ActivityLogic.comparison(ActivityPeriod.WEEK, r, week, running = true))
        assertEquals("1 h less than the month before", ActivityLogic.comparison(ActivityPeriod.MONTH, r.copy(ms = 0), week, running = false))
        assertNull(ActivityLogic.comparison(ActivityPeriod.WEEK, r.copy(prev = ActivityTotal()), week, running = true))
        // Listening began partway through last week, so last week is not a whole one.
        assertNull(ActivityLogic.comparison(ActivityPeriod.WEEK, r.copy(firstDay = week.prevFrom!!.plusDays(1).toString()), week, running = true))
    }

    @Test fun `reads the server's answer, nulls and unknown fields included`() {
        val r = ActivityApi.parse("""{"ms":5,"plays":1,"songs":1,"days":[{"day":"2027-01-01","ms":5,"plays":1}],"hours":[5],"new_field":1,
            "top_songs":[{"title":"S","artist":"A","spotify_id":"id1","image":null,"ms":5,"plays":1}],"prev":null,"first_day":null,"estimated_before":null,"synced_at":9,"importing":true,"stale":true}""")
        assertEquals(5, r.ms)
        assertEquals("S", r.topSongs.single().title)
        assertEquals("id1", r.topSongs.single().spotifyId)
        assertTrue(r.importing)
    }
}
