package com.example.juke.models

import org.junit.Assert.assertEquals
import org.junit.Test

class StreamTrackMetadataTest {
    @Test fun lateStreamCacheKeepsPermanentDownload() {
        val saved = Track("id", "Song", "Artist", durationSec = 180, localUri = "/music/id.mp3")
        val cached = saved.copy(isStream = true, localUri = "/stream_files/id_stream.mp3")
        assertEquals(saved, mergeCompletedStream(cached, saved))
    }

    @Test fun downloadCompletionPreservesLyricsHydratedDuringPlayback() {
        val snapshot = Track("id", "Song", "Artist", durationSec = 180, localUri = "/stream.mp3", isStream = true)
        val latest = snapshot.copy(localUri = "https://stream", syncedLyrics = "[00:01] Lyrics", plainLyrics = "Lyrics", ytVideoId = "video", isFavourite = true, lyricsOffsetMs = 300)
        val result = mergeCompletedStream(snapshot, latest)
        assertEquals("/stream.mp3", result.localUri)
        assertEquals("[00:01] Lyrics", result.syncedLyrics)
        assertEquals("Lyrics", result.plainLyrics)
        assertEquals("video", result.ytVideoId)
        assertEquals(true, result.isFavourite)
        assertEquals(300L, result.lyricsOffsetMs)
    }

    @Test fun refetchedStreamKeepsSavedLyricsAndOffset() {
        val saved = Track("id", "Song", "Artist", durationSec = 180, syncedLyrics = "[00:01] Lyrics", plainLyrics = "Lyrics",
            romanizedSyncedLyrics = "[00:01] Roman", romanizedPlainLyrics = "Roman", ytVideoId = "video", lyricsOffsetMs = 300)
        val fresh = Track("id", "Song", "Artist", durationSec = 180, localUri = "/stream.mp3", isStream = true)
        assertEquals(saved.copy(localUri = "/stream.mp3", isStream = true), fresh.withSavedDetails(saved))
        assertEquals(fresh, fresh.withSavedDetails(null))
    }
}
