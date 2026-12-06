package com.example.juke.home

import com.example.juke.models.Track
import java.time.Duration
import java.time.Instant

/** Home sections built from the library alone: no network. */
object LocalSections {
    /** Top [max] by play count, one per artist. */
    fun speedDial(tracks: List<Track>, max: Int = 9): List<Track> =
        tracks.sortedByDescending { it.playCount }.distinctBy { it.artist }.take(max)

    /** Favourites not played for [afterDays] days (never played first, then oldest), at most [max]. */
    fun forgottenFavourites(tracks: List<Track>, now: Instant, afterDays: Int = 30, max: Int = 12): List<Track> {
        val cutoff = now.minus(Duration.ofDays(afterDays.toLong()))
        return tracks.asSequence()
            .filter { it.isFavourite }
            .map { it to it.lastPlayedAt?.let { s -> runCatching { Instant.parse(s) }.getOrNull() } }
            .filter { (_, at) -> at == null || at < cutoff }
            .sortedBy { (_, at) -> at ?: Instant.MIN }
            .map { it.first }
            .take(max)
            .toList()
    }
}
