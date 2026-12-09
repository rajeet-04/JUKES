package com.example.juke.home

import com.example.juke.models.Track
import java.time.Duration
import java.time.Instant

/** Home sections built from the library alone: no network. */
object LocalSections {
    private val FORGOTTEN_AFTER: Duration = Duration.ofDays(30)

    private const val DIAL_SIZE = 9
    private const val DIAL_ANCHORS = 5
    private const val DIAL_POOL = 15

    /**
     * 9 songs, one per artist, skipping songs the user removed (the next best fills in). The 5 most
     * played always stay; the other 4 are drawn from the next 15 and change once a day ([day] seeds
     * the draw, so the tiles don't jump on a refresh).
     */
    fun speedDial(
        tracks: List<Track>,
        hidden: Set<String> = emptySet(),
        day: Long = java.time.LocalDate.now().toEpochDay(),
    ): List<Track> {
        val ranked = tracks.filter { it.uuid !in hidden }.sortedByDescending { it.playCount }.distinctBy { it.artist }
        val anchors = ranked.take(DIAL_ANCHORS)
        val rotating = ranked.drop(DIAL_ANCHORS).take(DIAL_POOL).shuffled(kotlin.random.Random(day))
            .take(DIAL_SIZE - anchors.size)
        return anchors + rotating
    }

    /** Favourites not played for 30 days (never played first, then oldest), at most 12. */
    fun forgottenFavourites(tracks: List<Track>, now: Instant): List<Track> {
        val cutoff = now.minus(FORGOTTEN_AFTER)
        return tracks.asSequence()
            .filter { it.isFavourite }
            .map { it to it.lastPlayedAt?.let { s -> runCatching { Instant.parse(s) }.getOrNull() } }
            .filter { (_, at) -> at == null || at < cutoff }
            .sortedBy { (_, at) -> at ?: Instant.MIN }
            .map { it.first }
            .take(12)
            .toList()
    }
}
