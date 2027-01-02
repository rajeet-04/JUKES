package com.example.juke.activity

import com.example.juke.models.SpotifyTrack
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ActivityCoversTest {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    private fun track(name: String, artists: List<String>, cover: String, sizes: List<Int> = listOf(640, 300, 64)) = json.decodeFromString(SpotifyTrack.serializer(), """
        {"name":"$name","uri":"u","duration_ms":1,"explicit":false,"external_urls":{},
         "artists":[${artists.joinToString(",") { """{"name":"$it","external_urls":{}}""" }}],
         "album":{"name":"A","artists":[],"external_urls":{},"images":[${sizes.joinToString(",") { """{"url":"$cover$it","width":$it,"height":$it}""" }}]}}""")

    @Test fun `takes the cover of the same song only`() {
        val results = listOf(
            track("Protocol", listOf("Somebody Else"), "other"),
            track("Protocol (Slowed + Reverb)", listOf("Naam Sujal"), "slowed"),
            track("Protocol - Official Video", listOf("naam sujal"), "right"),
        )
        assertEquals("right300", ActivityCovers.pick("Protocol", "Naam Sujal, Aditya Pushkarna", results))
        assertNull(ActivityCovers.pick("Protocol", "Naam Sujal", results.take(2)))
        assertNull(ActivityCovers.pick("Protocol", "Naam Sujal", emptyList()))
    }

    @Test fun `a song without a usable cover is passed over`() {
        val results = listOf(track("Raat", listOf("AUJ"), "none", emptyList()), track("Raat", listOf("AUJ"), "small", listOf(64)))
        assertEquals("small64", ActivityCovers.pick("Raat", "Auj", results))
    }
}
