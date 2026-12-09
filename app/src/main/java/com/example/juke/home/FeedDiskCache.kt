package com.example.juke.home

import android.content.Context
import com.example.juke.models.SpotifyAlbum
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** The network parts of Home as last seen, kept on disk so a cold start paints them before the network answers. */
@Serializable
class SavedFeed(
    val version: Int = FeedDiskCache.VERSION,
    val savedAt: Long,
    val page1: List<HomeSection>,
    val releases: List<SpotifyAlbum>,
    val trending: List<FeedSong>,
    val tail: List<HomeSection>,
)

object FeedDiskCache {
    const val VERSION = 1
    const val MAX_AGE_MS = 3 * 24 * 60 * 60_000L
    private const val FILE = "home_feed.json"

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun encode(feed: SavedFeed): String = json.encodeToString(SavedFeed.serializer(), feed)

    /** Null for anything unusable: garbled, from another version, older than [MAX_AGE_MS] or empty. */
    fun decode(text: String, now: Long): SavedFeed? {
        val feed = try {
            json.decodeFromString(SavedFeed.serializer(), text)
        } catch (_: Exception) {
            return null
        }
        if (feed.version != VERSION || now - feed.savedAt > MAX_AGE_MS || feed.savedAt > now + 60_000L) return null
        if (feed.page1.isEmpty() && feed.trending.isEmpty() && feed.releases.isEmpty()) return null
        return feed
    }

    /** Blocking; call off the main thread. Writes to a temp file first so a kill mid-write keeps the old copy. */
    fun save(context: Context, feed: SavedFeed) {
        try {
            val file = File(context.filesDir, FILE)
            val tmp = File(context.filesDir, "$FILE.tmp")
            tmp.writeText(encode(feed))
            if (!tmp.renameTo(file)) tmp.delete()
        } catch (_: Exception) {
        }
    }

    /** Blocking; call off the main thread. */
    fun load(context: Context, now: Long): SavedFeed? = try {
        File(context.filesDir, FILE).takeIf { it.exists() }?.readText()?.let { decode(it, now) }
    } catch (_: Exception) {
        null
    }
}
