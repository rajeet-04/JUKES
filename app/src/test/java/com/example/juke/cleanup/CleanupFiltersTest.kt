package com.example.juke.cleanup

import com.example.juke.models.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class CleanupFiltersTest {
    private val today = LocalDate.of(2027, 1, 2)
    private fun daysAgo(days: Long) = today.minusDays(days)

    private fun track(
        id: String, plays: Int = 0, playedDaysAgo: Long? = null, savedDaysAgo: Long = 100, artists: List<String> = listOf("x"),
        album: String? = null, liked: Boolean = false, seconds: Int = 200
    ) = Track(
        uuid = id, title = id, artist = artists.joinToString(), durationSec = seconds, playCount = plays, isFavourite = liked,
        lastPlayedAt = playedDaysAgo?.let { "${daysAgo(it)}T23:59:59.000Z" },
        downloadedAt = daysAgo(savedDaysAgo).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        albumSpotifyId = album, artistSpotifyIds = artists
    )

    private fun song(track: Track, started: LocalDate? = null) = buildCleanupSongs(
        listOf(track), emptyList(), emptyMap(), emptySet(), emptySet(), emptySet(), setOf(track.uuid),
        started?.let { mapOf(track.uuid to it) }.orEmpty()
    ).single()

    private fun match(
        tracks: List<Track>, filters: CleanupFilters?, playlist: Set<String> = emptySet(), followed: Set<String> = emptySet(),
        skipped: Set<String> = emptySet(), suggested: Set<String> = emptySet(), sizes: Map<String, Long> = emptyMap(),
        library: List<Track> = tracks
    ) = buildCleanupSongs(tracks, library, sizes, playlist, followed, skipped, suggested)
        .matching(filters, today, ZoneOffset.UTC).map { it.track.uuid }

    @Test fun `without filters only the built-in suggestions show`() =
        assertEquals(listOf("b"), match(listOf(track("a"), track("b")), null, suggested = setOf("b")))

    @Test fun `liked and playlist songs stay hidden unless asked for`() {
        val songs = listOf(track("plain"), track("liked", liked = true), track("listed"))
        val lists = setOf("listed")
        assertEquals(listOf("plain"), match(songs, CleanupFilters(), lists))
        assertEquals(listOf("plain", "liked"), match(songs, CleanupFilters(liked = Show.INCLUDE), lists))
        assertEquals(listOf("liked"), match(songs, CleanupFilters(liked = Show.ONLY), lists))
        assertEquals(listOf("listed"), match(songs, CleanupFilters(inPlaylists = Show.ONLY), lists))
    }

    @Test fun `song rules are inclusive and combine`() {
        val songs = listOf(track("2at30", 2, 30), track("2at29", 2, 29), track("3at30", 3, 30))
        assertEquals(listOf("2at30"), match(songs, CleanupFilters(maxPlays = 2, idleDays = 30)))
    }

    @Test fun `a new unplayed download is not idle`() {
        val songs = listOf(track("new", savedDaysAgo = 3), track("old", savedDaysAgo = 60))
        assertEquals(listOf("old"), match(songs, CleanupFilters(idleDays = 30)))
        assertEquals(listOf("old"), match(songs, CleanupFilters(savedDays = 30)))
    }

    @Test fun `a started song is not listed as unplayed, and is idle since that start`() {
        val started = listOf(song(track("a"), daysAgo(20)))
        fun ids(filters: CleanupFilters?) = started.matching(filters, today, ZoneOffset.UTC).map { it.track.uuid }
        assertEquals(emptyList<String>(), ids(CleanupFilters(maxPlays = 0)))
        assertEquals(listOf("a"), ids(CleanupFilters(maxPlays = 1, idleDays = 20)))
        assertEquals(emptyList<String>(), ids(CleanupFilters(idleDays = 21)))
        assertEquals(emptyList<String>(), ids(CleanupFilters(artistMaxPlays = 0)))
        assertEquals(SuggestionGroup.RARELY, suggestionGroup(started.single()))
    }

    @Test fun `a suggestion started in the last 14 days is taken out`() {
        fun offered(days: Long) = listOf(song(track("a"), daysAgo(days))).matching(null, today, ZoneOffset.UTC).size
        assertEquals(0, offered(13))
        assertEquals(1, offered(14))
    }

    @Test fun `artist activity counts every song and spares collaborations with a favourite`() {
        val songs = listOf(
            track("quiet", 1, 40, artists = listOf("rare")),
            track("collab", 0, artists = listOf("rare", "star")),
            track("hit", 30, 1, artists = listOf("star"))
        )
        assertEquals(listOf("quiet"), match(songs, CleanupFilters(artistMaxPlays = 5)))
        assertEquals(listOf("quiet"), match(songs, CleanupFilters(artistIdleDays = 30)))
    }

    @Test fun `artist activity includes played songs that are not on offer`() {
        val saved = track("saved", 0, artists = listOf("star"))
        val streamed = track("streamed", 9, 1, artists = listOf("star"))
        assertEquals(emptyList<String>(), match(listOf(saved), CleanupFilters(artistMaxPlays = 5), library = listOf(streamed)))
    }

    @Test fun `album rules sum the album and skip songs without one`() {
        val songs = listOf(track("a1", 0, album = "a"), track("a2", 8, 2, album = "a"), track("b1", 1, 50, album = "b"), track("none"))
        assertEquals(listOf("b1"), match(songs, CleanupFilters(albumMaxPlays = 5)))
        assertEquals(listOf("b1"), match(songs, CleanupFilters(albumIdleDays = 30)))
    }

    @Test fun `followed artists and skipped songs can be singled out`() {
        val songs = listOf(track("f", artists = listOf("fav")), track("s"))
        assertEquals(listOf("s"), match(songs, CleanupFilters(followedArtists = Show.HIDE), followed = setOf("fav")))
        assertEquals(listOf("f"), match(songs, CleanupFilters(followedArtists = Show.ONLY), followed = setOf("fav")))
        assertEquals(listOf("s"), match(songs, CleanupFilters(onlySkipped = true), skipped = setOf("s")))
    }

    @Test fun `sorts`() {
        val songs = listOf(track("big", 5, 1, artists = listOf("b")), track("stale", 9, 90, artists = listOf("a")), track("mid", 2, 20, artists = listOf("c")))
        fun sorted(sort: CleanupSort) = match(songs, CleanupFilters(sort = sort), sizes = mapOf("big" to 9L, "mid" to 5L, "stale" to 1L))
        assertEquals(listOf("mid", "big", "stale"), sorted(CleanupSort.LEAST_PLAYED))
        assertEquals(listOf("stale", "mid", "big"), sorted(CleanupSort.LONGEST_UNPLAYED))
        assertEquals(listOf("big", "mid", "stale"), sorted(CleanupSort.LARGEST))
        assertEquals(listOf("stale", "big", "mid"), sorted(CleanupSort.ARTIST))
    }

    @Test fun `by artist keeps an artist's collaborations beside their solo songs`() {
        val songs = listOf(track("1", artists = listOf("Umair")), track("2", artists = listOf("Talha", "Umair")), track("3", artists = listOf("Umair", "Rovalio")))
        assertEquals(listOf("2", "1", "3"), match(songs, CleanupFilters(sort = CleanupSort.ARTIST)))
    }

    @Test fun `suggestions are grouped by why they are offered`() {
        assertEquals(SuggestionGroup.NEVER, suggestionGroup(song(track("a", seconds = 30))))
        assertEquals(SuggestionGroup.RARELY, suggestionGroup(song(track("a", 4))))
        assertEquals(SuggestionGroup.SHORT, suggestionGroup(song(track("a", 7, seconds = 59))))
        assertEquals(SuggestionGroup.INCOMPLETE, suggestionGroup(song(track("a", 5))))
    }

    @Test fun `summary counts plays and leaves out dates it cannot read`() {
        fun summary(track: Track, started: LocalDate? = null) = playSummary(song(track, started), today, ZoneOffset.UTC)
        assertEquals("Played once, on 1 Jan", summary(track("a", 1, 1)))
        assertEquals("Played 4 times, last on 12 Dec 2026", summary(track("a", 4, 21)))
        assertEquals("No recorded plays, saved on 24 Sep 2026", summary(track("a")))
        assertEquals("Last started on 8 Dec 2026", summary(track("a"), LocalDate.of(2026, 12, 8)))
        assertEquals("Played once, last on 1 Jan", summary(track("a", 1, 9), daysAgo(1)))
        assertEquals("Played 2 times", summary(track("a", 2).copy(lastPlayedAt = "yesterday")))
    }

    @Test fun `facts name only the rules in use`() {
        val song = buildCleanupSongs(listOf(track("a", 1, 9, album = "z", liked = true)), emptyList(), emptyMap(), emptySet(), emptySet(), emptySet(), emptySet()).single()
        assertNull(filterFacts(song, null))
        assertEquals("Liked, Artist: 1 play", filterFacts(song, CleanupFilters(liked = Show.ONLY, artistMaxPlays = 3)))
    }
}
