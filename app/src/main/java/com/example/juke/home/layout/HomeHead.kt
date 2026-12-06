package com.example.juke.home.layout

import com.example.juke.home.FeedSong
import com.example.juke.home.HomeSection
import com.example.juke.models.SpotifyAlbum
import com.example.juke.models.Track

/** What Home's head is assembled from; each part lands on its own. */
data class HomeParts(
    val page1: List<HomeSection> = emptyList(),
    val speedDial: List<Track> = emptyList(),
    val forgotten: List<Track> = emptyList(),
    val rotation: List<Track> = emptyList(),
    val releases: List<SpotifyAlbum> = emptyList(),
    val trending: List<FeedSong> = emptyList(),
)

object HomeHead {
    /** Head order alternates shapes so the eye never meets the same row twice in a row. */
    fun build(p: HomeParts): List<HomeSection> = buildList {
        p.page1.getOrNull(0)?.let(::add)
        if (p.speedDial.size >= 4) add(HomeSection.SpeedDial("speed_dial", "Speed dial", p.speedDial))
        p.page1.getOrNull(1)?.let(::add)
        if (p.forgotten.size >= 3) add(HomeSection.LocalRow("forgotten", "Forgotten favourites", p.forgotten))
        if (p.releases.isNotEmpty()) add(HomeSection.Releases("releases", "New releases", p.releases))
        p.page1.getOrNull(2)?.let(::add)
        if (p.trending.isNotEmpty()) add(HomeSection.Ranked("trending", "Trending songs", p.trending.take(10)))
        if (p.rotation.isNotEmpty()) add(HomeSection.LocalRow("rotation", "Back in rotation", p.rotation))
    }
}
