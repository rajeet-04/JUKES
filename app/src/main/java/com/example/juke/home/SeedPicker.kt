package com.example.juke.home

import com.example.juke.models.Track

/** Which songs seed the Home radio feed. Pure: listening history stays on the phone. */
object SeedPicker {
    /** Recent songs (one per artist, at most [recentMax]), then most played (at most [mostPlayedMax]), then favourites (at most [favouritesMax]). */
    fun pick(recent: List<Track>, mostPlayed: List<Track>, favourites: List<Track>, recentMax: Int, mostPlayedMax: Int, favouritesMax: Int): List<Track> =
        (recent.filter { it.ytVideoId != null }.distinctBy { it.artist }.take(recentMax) +
            mostPlayed.filter { it.ytVideoId != null }.take(mostPlayedMax) +
            favourites.filter { it.ytVideoId != null }.take(favouritesMax)).distinctBy { it.uuid }
}
