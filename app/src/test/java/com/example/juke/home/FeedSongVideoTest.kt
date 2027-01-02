package com.example.juke.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FeedSongVideoTest {
    private fun song(sec: Int?) = FeedSong("abcdefghijk", "Song", "Artist", "", sec)

    @Test fun onlyAVideoAsLongAsTheSongIsPlayedDirectly() {
        assertEquals("abcdefghijk", song(202).videoIdFor(200))
        assertNull(song(215).videoIdFor(200)) // a music video's intro
        assertNull(song(null).videoIdFor(200))
    }
}
