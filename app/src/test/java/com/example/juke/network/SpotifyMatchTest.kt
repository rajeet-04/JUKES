package com.example.juke.network

import com.example.juke.models.SpotifyAlbum
import com.example.juke.models.SpotifyArtist
import com.example.juke.models.SpotifyExternalUrls
import com.example.juke.models.SpotifyTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** [RecommenderApi.bestSpotifyMatch]: which Spotify result is the same song as a YouTube item. */
class SpotifyMatchTest {
    private fun track(name: String, artist: String, sec: Int): SpotifyTrack {
        val urls = SpotifyExternalUrls("https://open.spotify.com/track/${name.hashCode()}")
        val artists = listOf(SpotifyArtist(externalUrls = urls, name = artist))
        return SpotifyTrack(
            album = SpotifyAlbum(artists = artists, externalUrls = urls, images = emptyList(), name = "Album"),
            artists = artists, durationMs = sec * 1000, explicit = false, externalUrls = urls,
            name = name, uri = "spotify:track:${name.hashCode()}",
        )
    }

    private fun rec(title: String, artist: String, duration: String) =
        RecommenderApi.YouTubeRecommendation(id = "vid", title = title, artist = artist, duration = duration)

    @Test
    fun sameArtistAndLengthIsNotEnough() {
        // Seen on the emulator: Trending "Jawani Pa" played this song (title 27%, duration 100%).
        val wrong = track("Janua Se Jeet Jayi", "Pramod Premi Yadav", 201)
        assertNull(RecommenderApi.bestSpotifyMatch(rec("Jawani Pa", "Pramod Premi Yadav", "3:23"), listOf(wrong)))
    }

    @Test
    fun anotherSongByTheArtistIsRejected() {
        // Seen on the emulator: "Casa Tupka Anthemo" played "Millionaire" (title 11%).
        val wrong = track("Millionaire", "Yo Yo Honey Singh", 197)
        val query = rec("Casa Tupka Anthemo (feat. Priyanshi Srivastava)", "Yo Yo Honey Singh", "3:15")
        assertNull(RecommenderApi.bestSpotifyMatch(query, listOf(wrong)))
    }

    @Test
    fun theRightSongWinsOverAnotherByTheArtist() {
        val wrong = track("Millionaire", "Yo Yo Honey Singh", 195)
        val right = track("Casa Tupka Anthemo", "Yo Yo Honey Singh", 196)
        val query = rec("Casa Tupka Anthemo (feat. Priyanshi Srivastava)", "Yo Yo Honey Singh", "3:15")
        assertEquals(right, RecommenderApi.bestSpotifyMatch(query, listOf(wrong, right))?.track)
    }

    @Test
    fun labelsAndCreditsInTheTitleStillMatch() {
        val right = track("Apna Bana Le", "Sachin-Jigar, Arijit Singh", 261)
        val query = rec("Apna Bana Le - From \"Bhediya\"", "Sachin-Jigar & Arijit Singh", "4:21")
        assertEquals(right, RecommenderApi.bestSpotifyMatch(query, listOf(right))?.track)
    }

    @Test
    fun plainTitleMatches() {
        val right = track("Kesariya", "Arijit Singh", 268)
        assertEquals(right, RecommenderApi.bestSpotifyMatch(rec("Kesariya", "Arijit Singh", "4:28"), listOf(right))?.track)
    }

    @Test
    fun aRemixIsNotTheOriginal() {
        val remix = track("Kesariya - Remix", "Arijit Singh", 270)
        assertNull(RecommenderApi.bestSpotifyMatch(rec("Kesariya", "Arijit Singh", "4:28"), listOf(remix)))
    }
}
