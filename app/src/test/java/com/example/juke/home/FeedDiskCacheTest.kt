package com.example.juke.home

import com.example.juke.models.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class FeedDiskCacheTest {
    private val now = 1_800_000_000_000L
    private val song = FeedSong("abcdefghijk", "Title", "Artist", FeedSong.art("abcdefghijk"), 185)
    private val seed = Track(uuid = "u1", title = "Seed", artist = "A", durationSec = 200)

    private fun feed(savedAt: Long = now, page1: List<HomeSection> = listOf(HomeSection.SongRow("r1", "Because you played Seed", listOf(song), seed))) =
        SavedFeed(
            savedAt = savedAt, page1 = page1, releases = emptyList(),
            trending = listOf(song), tail = listOf(HomeSection.HeroMix("h1", "Mix", "sub", listOf(song), seed)),
        )

    @Test fun `a feed survives encode and decode, sections and all`() {
        val out = FeedDiskCache.decode(FeedDiskCache.encode(feed()), now)
        assertNotNull(out)
        assertEquals(feed().page1, out!!.page1)
        assertEquals(feed().tail, out.tail)
        assertEquals(listOf(song), out.trending)
    }

    @Test fun `garbled text decodes to null`() {
        assertNull(FeedDiskCache.decode("{not json", now))
        assertNull(FeedDiskCache.decode("", now))
    }

    @Test fun `a feed older than three days is dropped`() {
        val old = FeedDiskCache.encode(feed(savedAt = now - FeedDiskCache.MAX_AGE_MS - 1))
        assertNull(FeedDiskCache.decode(old, now))
        assertNotNull(FeedDiskCache.decode(FeedDiskCache.encode(feed(savedAt = now - 60_000)), now))
    }

    @Test fun `a feed saved in the future is dropped`() {
        assertNull(FeedDiskCache.decode(FeedDiskCache.encode(feed(savedAt = now + 3_600_000)), now))
    }

    @Test fun `an empty feed is dropped`() {
        val empty = SavedFeed(savedAt = now, page1 = emptyList(), releases = emptyList(), trending = emptyList(), tail = emptyList())
        assertNull(FeedDiskCache.decode(FeedDiskCache.encode(empty), now))
    }

    @Test fun `another version is dropped`() {
        val other = SavedFeed(version = 99, savedAt = now, page1 = feed().page1, releases = emptyList(), trending = emptyList(), tail = emptyList())
        assertNull(FeedDiskCache.decode(FeedDiskCache.encode(other), now))
    }
}
