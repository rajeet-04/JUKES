package com.example.juke.cleanup

import com.example.juke.models.Track
import com.example.juke.network.SongTitle
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** What to do with a protected kind of song, such as liked ones. */
@Serializable
enum class Show { HIDE, INCLUDE, ONLY }

@Serializable
enum class CleanupSort { LEAST_PLAYED, LONGEST_UNPLAYED, LARGEST, ARTIST }

/**
 * The user's rules for the Free up space list. A song must pass every rule. Null or 0 means any.
 * Liked and playlist songs stay hidden unless the user asks for them.
 */
@Serializable
data class CleanupFilters(
    val maxPlays: Int? = null,
    val idleDays: Int = 0,
    val savedDays: Int = 0,
    val artistMaxPlays: Int? = null,
    val artistIdleDays: Int = 0,
    val albumMaxPlays: Int? = null,
    val albumIdleDays: Int = 0,
    val onlySkipped: Boolean = false,
    val liked: Show = Show.HIDE,
    val inPlaylists: Show = Show.HIDE,
    val followedArtists: Show = Show.INCLUDE,
    val sort: CleanupSort = CleanupSort.LEAST_PLAYED
)

@Serializable
data class SavedCleanupFilter(val name: String, val filters: CleanupFilters)

/** Plays and last play summed over every saved song by one artist, or on one album. */
data class Activity(val plays: Int, val lastPlayed: LocalDate?)

/** One song with everything the filters look at. */
data class CleanupSong(
    val track: Track,
    val sizeBytes: Long,
    /** The most played of the song's artists, so a song with one favourite artist is kept. */
    val artist: Activity,
    /** Null when the song's album is unknown. */
    val album: Activity?,
    val inPlaylist: Boolean,
    val followedArtist: Boolean,
    val oftenSkipped: Boolean,
    /** Offered by the built-in rule (TrackDao.getPurgeableTracks). */
    val suggested: Boolean,
    /** When the song was last started, even if it was left before halfway. Null when there is no record. */
    val startedOn: LocalDate? = null
) {
    val plays: Int get() = plays(track, startedOn)
    val lastPlayed: LocalDate? get() = latest(track.playedOn(), startedOn)

    /** First name in the credit line, which groups an artist's solo songs with their collaborations. */
    val leadArtist: String get() = track.artist.substringBefore(", ")
}

/** Counted plays, or 1 for a song with no count that was started: such a song was not "never played". */
private fun plays(track: Track, startedOn: LocalDate?) = if (startedOn == null) track.playCount else track.playCount.coerceAtLeast(1)

private fun latest(a: LocalDate?, b: LocalDate?) = listOfNotNull(a, b).maxOrNull()

/** Stored in local time despite its trailing Z, so only the date part is read. */
internal fun Track.playedOn(): LocalDate? = lastPlayedAt?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() }

private fun Track.savedOn(zone: ZoneId): LocalDate? =
    downloadedAt?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }

private fun Track.artistKeys(): List<String> =
    artistSpotifyIds?.takeIf { it.isNotEmpty() } ?: SongTitle.artists(artist).ifEmpty { listOf(artist) }

/** Joins [songs] with the activity of their artists and albums, counted over [library] (everything played or saved). */
internal fun buildCleanupSongs(
    songs: List<Track>,
    library: List<Track>,
    sizes: Map<String, Long>,
    playlistIds: Set<String>,
    followedIds: Set<String>,
    skippedIds: Set<String>,
    suggestedIds: Set<String>,
    startedOn: Map<String, LocalDate> = emptyMap()
): List<CleanupSong> {
    fun total(tracks: List<Track>) = Activity(
        tracks.sumOf { plays(it, startedOn[it.uuid]) }, tracks.mapNotNull { latest(it.playedOn(), startedOn[it.uuid]) }.maxOrNull()
    )
    val all = (library + songs).distinctBy { it.uuid }
    val artists = all.flatMap { t -> t.artistKeys().distinct().map { it to t } }.groupBy({ it.first }, { it.second }).mapValues { total(it.value) }
    val albums = all.filter { !it.albumSpotifyId.isNullOrEmpty() }.groupBy { it.albumSpotifyId }.mapValues { total(it.value) }
    return songs.map { track ->
        val credited = track.artistKeys().mapNotNull { artists[it] }
        CleanupSong(
            track = track,
            sizeBytes = sizes[track.uuid] ?: 0L,
            artist = Activity(credited.maxOfOrNull { it.plays } ?: 0, credited.mapNotNull { it.lastPlayed }.maxOrNull()),
            album = albums[track.albumSpotifyId],
            inPlaylist = track.uuid in playlistIds,
            followedArtist = track.artistSpotifyIds.orEmpty().any { it in followedIds },
            oftenSkipped = track.uuid in skippedIds,
            suggested = track.uuid in suggestedIds,
            startedOn = startedOn[track.uuid]
        )
    }
}

/** The songs [filters] let through, sorted. With no filters, the built-in suggestions in their own order. */
internal fun List<CleanupSong>.matching(
    filters: CleanupFilters?,
    today: LocalDate = LocalDate.now(),
    zone: ZoneId = ZoneId.systemDefault()
): List<CleanupSong> {
    fun daysSince(date: LocalDate?) = date?.let { ChronoUnit.DAYS.between(it, today) }
    // The built-in rule can't see starts, so a song started in its 14 days is taken out here.
    if (filters == null) return filter { it.suggested && (daysSince(it.startedOn) ?: 14L) >= 14 }
    val passed = filter { song ->
        val savedFor = daysSince(song.track.savedOn(zone))
        // Something never played has been idle only since it was saved: a new download isn't "forgotten".
        fun idle(last: LocalDate?, days: Int) = days == 0 || (daysSince(last) ?: savedFor ?: 0L) >= days
        fun allowed(show: Show, has: Boolean) = when (show) {
            Show.HIDE -> !has
            Show.INCLUDE -> true
            Show.ONLY -> has
        }
        (filters.maxPlays == null || song.plays <= filters.maxPlays) &&
            idle(song.lastPlayed, filters.idleDays) &&
            (filters.savedDays == 0 || (savedFor ?: 0L) >= filters.savedDays) &&
            (filters.artistMaxPlays == null || song.artist.plays <= filters.artistMaxPlays) &&
            idle(song.artist.lastPlayed, filters.artistIdleDays) &&
            (filters.albumMaxPlays == null || (song.album != null && song.album.plays <= filters.albumMaxPlays)) &&
            (filters.albumIdleDays == 0 || (song.album != null && idle(song.album.lastPlayed, filters.albumIdleDays))) &&
            (!filters.onlySkipped || song.oftenSkipped) &&
            allowed(filters.liked, song.track.isFavourite) &&
            allowed(filters.inPlaylists, song.inPlaylist) &&
            allowed(filters.followedArtists, song.followedArtist)
    }
    return when (filters.sort) {
        CleanupSort.LEAST_PLAYED -> passed.sortedWith(compareBy({ it.plays }, { it.lastPlayed ?: LocalDate.MIN }))
        CleanupSort.LONGEST_UNPLAYED -> passed.sortedBy { it.lastPlayed ?: it.track.savedOn(zone) ?: today }
        CleanupSort.LARGEST -> passed.sortedByDescending { it.sizeBytes }
        CleanupSort.ARTIST -> passed.sortedWith(compareBy({ it.leadArtist.lowercase() }, { it.track.title.lowercase() }))
    }
}

/** Why the built-in rule offers a song. Mirrors the branches of TrackDao.getPurgeableTracks. */
internal enum class SuggestionGroup(val title: String) {
    NEVER("No recorded plays"),
    RARELY("Rarely played"),
    SHORT("Under 1 minute long"),
    INCOMPLETE("Missing artwork or artist")
}

internal fun suggestionGroup(song: CleanupSong): SuggestionGroup = when {
    song.plays == 0 -> SuggestionGroup.NEVER
    song.track.durationSec < 60 -> SuggestionGroup.SHORT
    song.plays < 5 -> SuggestionGroup.RARELY
    else -> SuggestionGroup.INCOMPLETE
}

/** The facts behind a suggestion, such as "Played 4 times, last on 12 Dec". */
internal fun playSummary(song: CleanupSong, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault()): String {
    val track = song.track
    fun day(date: LocalDate) =
        date.format(DateTimeFormatter.ofPattern(if (date.year == today.year) "d MMM" else "d MMM yyyy", Locale.ENGLISH))
    if (track.playCount == 0) {
        song.startedOn?.let { return "Last started on ${day(it)}" }
        return track.savedOn(zone)?.let { "No recorded plays, saved on ${day(it)}" } ?: "No recorded plays"
    }
    val plays = if (track.playCount == 1) "Played once" else "Played ${track.playCount} times"
    val last = song.lastPlayed ?: return plays
    return if (track.playCount == 1 && last == track.playedOn()) "$plays, on ${day(last)}" else "$plays, last on ${day(last)}"
}

/** Extra facts for the filters in use, such as "Artist: 3 plays". Null when none apply. */
internal fun filterFacts(song: CleanupSong, filters: CleanupFilters?): String? {
    if (filters == null) return null
    fun plays(count: Int) = if (count == 1) "1 play" else "$count plays"
    return listOfNotNull(
        "Liked".takeIf { song.track.isFavourite },
        "In a playlist".takeIf { song.inPlaylist },
        "Artist: ${plays(song.artist.plays)}".takeIf { filters.artistMaxPlays != null || filters.artistIdleDays > 0 },
        song.album?.let { "Album: ${plays(it.plays)}" }?.takeIf { filters.albumMaxPlays != null || filters.albumIdleDays > 0 }
    ).joinToString(", ").ifEmpty { null }
}
