package com.example.juke.home.layout

import com.example.juke.home.FeedSong
import com.example.juke.home.HomeSection
import com.example.juke.models.SpotifyAlbum
import com.example.juke.models.Track

/** The items a source produced, before a layout section picks the shape. */
sealed interface Items {
    data class Songs(val songs: List<FeedSong>, val seed: Track?) : Items
    data class Tracks(val tracks: List<Track>) : Items
    data class Albums(val albums: List<SpotifyAlbum>) : Items
}

/**
 * [id] is set when the section already has a stable id (radio sections keep the pager's); otherwise the layout's id is used.
 * [slots] are the `{name}` values a title template may use.
 */
class Produced(val items: Items, val defaultShape: String, val defaultTitle: String, val id: String? = null, val slots: Map<String, String> = emptyMap())

/** Maps a v1 source name to Home's existing data (design section 3.3). */
fun interface SectionSource {
    fun produce(parts: HomeParts): Produced?
}

object SectionSources {
    private val RADIO = Regex("^radio_page:(\\d{1,2})$")

    private val named = mapOf(
        "local_speed_dial" to SectionSource { Produced(Items.Tracks(it.speedDial), "speed_dial", "Speed dial") },
        "local_forgotten" to SectionSource { Produced(Items.Tracks(it.forgotten), "local_row", "Forgotten favourites") },
        "local_rotation" to SectionSource { Produced(Items.Tracks(it.rotation), "local_row", "Back in rotation") },
        "spotify_releases" to SectionSource { Produced(Items.Albums(it.releases), "releases", "New releases") },
        "ytm_trending" to SectionSource { Produced(Items.Songs(it.trending, null), "ranked", "Trending songs") },
    )

    /** The page-1 index of a `radio_page:N` source, or null. */
    fun radioIndex(source: String): Int? = RADIO.matchEntire(source)?.groupValues?.get(1)?.toInt()

    fun produce(source: String, parts: HomeParts): Produced? {
        radioIndex(source)?.let { return radio(parts.page1.getOrNull(it)) }
        return named[source]?.produce(parts)
    }

    private fun radio(s: HomeSection?): Produced? {
        val (songs, seed, shape) = when (s) {
            is HomeSection.QuickPicks -> Triple(s.songs, s.seed, "quick_picks")
            is HomeSection.SongRow -> Triple(s.songs, s.seed, "song_row")
            is HomeSection.HeroMix -> Triple(s.songs, s.seed, "hero_mix")
            else -> return null
        }
        val slots = seed?.let { mapOf("seed_title" to it.title, "seed_artist" to it.artist) }.orEmpty()
        return Produced(Items.Songs(songs, seed), shape, s.title, id = s.id, slots = slots)
    }
}
