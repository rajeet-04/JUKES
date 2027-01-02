package com.example.juke.home

import com.example.juke.models.Track
import com.example.juke.network.RecommenderApi
import com.example.juke.network.SongTitle
import com.example.juke.models.SpotifyAlbum
import kotlinx.serialization.Serializable

/** One song in a home row, straight from YouTube radio; matched on Spotify only when played. */
@Serializable
data class FeedSong(
    val videoId: String,
    val title: String,
    val artist: String,
    val art: String,
    val durationSec: Int?,
) {
    /** Dedupe key shared with the library ([RecommenderApi.songKey]). */
    val key: String get() = SongTitle.key(title, artist)

    /** This video's id when it is as long as the song: a music video's intro or a cut version isn't what was asked for. */
    fun videoIdFor(songSec: Int): String? =
        videoId.takeIf { durationSec != null && kotlin.math.abs(durationSec - songSec) <= 3 }

    fun toRec() = RecommenderApi.YouTubeRecommendation(
        id = videoId, title = title, artist = artist,
        duration = durationSec?.let { "%d:%02d".format(it / 60, it % 60) },
    )

    companion object {
        fun art(videoId: String) = "https://i.ytimg.com/vi/$videoId/mqdefault.jpg"

        fun from(rec: RecommenderApi.YouTubeRecommendation) = FeedSong(
            videoId = rec.id,
            title = YtmCharts.displayTitle(rec.title),
            artist = rec.artist,
            art = art(rec.id),
            durationSec = SongTitle.clockSeconds(rec.duration),
        )
    }
}

/** A home feed section. Each shape renders differently; [id] is stable for LazyColumn keys. */
@Serializable
sealed interface HomeSection {
    val id: String
    val title: String

    /** 4-row paged grid of songs. */
    @Serializable data class QuickPicks(override val id: String, override val title: String, val songs: List<FeedSong>, val seed: Track?) : HomeSection

    /** 3×3 tiles of the listener's own most played songs. */
    @Serializable data class SpeedDial(override val id: String, override val title: String, val tracks: List<Track>) : HomeSection

    /** Horizontal cards of radio picks ("Because you played X", "Fresh finds"). */
    @Serializable data class SongRow(override val id: String, override val title: String, val songs: List<FeedSong>, val seed: Track?) : HomeSection

    /** Horizontal cards of library tracks ("Forgotten favourites", "Back in rotation"). */
    @Serializable data class LocalRow(override val id: String, override val title: String, val tracks: List<Track>) : HomeSection

    @Serializable data class Releases(override val id: String, override val title: String, val albums: List<SpotifyAlbum>) : HomeSection

    /** One big glass card standing in for a whole mix. */
    @Serializable data class HeroMix(override val id: String, override val title: String, val subtitle: String, val songs: List<FeedSong>, val seed: Track) : HomeSection

    /** Numbered list (Trending). */
    @Serializable data class Ranked(override val id: String, override val title: String, val songs: List<FeedSong>) : HomeSection
}
