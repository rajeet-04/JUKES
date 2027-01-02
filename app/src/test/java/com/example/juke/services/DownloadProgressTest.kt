package com.example.juke.services

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadProgressTest {
    @Test fun progressRunsFromPreparingToGone() {
        val key = DownloadProgress.key("Song", "Artist")
        DownloadProgress.preparing(key)
        assertEquals(DownloadProgress.PREPARING, DownloadProgress.active.value[key])
        DownloadProgress.report(key, 50, 200)
        assertEquals(25, DownloadProgress.active.value[DownloadProgress.key("SONG", "artist")])
        val before = DownloadProgress.active.value
        DownloadProgress.report(key, 51, 200) // same whole percent: nothing new to draw
        assert(before === DownloadProgress.active.value)
        DownloadProgress.preparing(key) // the next source starts over
        assertEquals(DownloadProgress.PREPARING, DownloadProgress.active.value[key])
        DownloadProgress.report(key, 10, 0) // unknown size
        assertEquals(DownloadProgress.PREPARING, DownloadProgress.active.value[key])
        DownloadProgress.finish(key)
        assertNull(DownloadProgress.active.value[key])
    }
}
