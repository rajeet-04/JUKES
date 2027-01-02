package com.example.juke.activity

import android.content.Context
import androidx.core.content.edit
import com.example.juke.models.SpotifyTrack
import com.example.juke.network.SongTitle
import com.example.juke.network.SpotifyApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Covers for songs that come without one. Days before daily reports began hold only a title and artists, and most of
 * those songs are no longer on the device, so the cover is looked up on Spotify once and its address is kept: by the
 * song's Spotify id where the history has it, otherwise by name.
 */
internal object ActivityCovers {
    /** Looked up, and Spotify has no such song. Kept for this run only. */
    private val none: MutableSet<String> = ConcurrentHashMap.newKeySet()
    /** A long list asks for every row at once. */
    private val gate = Semaphore(2)

    suspend fun find(context: Context, title: String, artist: String, spotifyId: String?): String? = withContext(Dispatchers.IO) {
        val key = SongTitle.key(title, artist)
        val saved = context.getSharedPreferences("activity_covers", Context.MODE_PRIVATE)
        saved.getString(key, null)?.let { return@withContext it }
        if (key in none) return@withContext null
        gate.withPermit {
            try {
                spotifyId?.let { id -> SpotifyApi.getTracks(listOf(id)).firstNotNullOfOrNull(::cover) }?.let { url ->
                    saved.edit { putString(key, url) }
                    return@withPermit url
                }
                val first = artist.substringBefore(", ")
                // Plain words find most songs; the exact fields find a common title that they bury.
                for (query in listOf("$title $first", "track:\"${title.replace("\"", "")}\" artist:\"${first.replace("\"", "")}\"")) {
                    // No track list at all is an error reply (too many requests), not "no such song": try again another time.
                    val tracks = SpotifyApi.search(query, listOf("track")).tracks?.items ?: return@withPermit null
                    val url = pick(title, artist, tracks) ?: continue
                    saved.edit { putString(key, url) }
                    return@withPermit url
                }
                none += key
                null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
    }

    /** The cover of the first result that is this song: same title, same version and an artist in common. */
    fun pick(title: String, artist: String, tracks: List<SpotifyTrack>): String? {
        val want = SongTitle.parse(title)
        val artists = SongTitle.artists(artist).toSet()
        return tracks.firstNotNullOfOrNull { t ->
            val got = SongTitle.parse(t.name)
            val same = got.core == want.core && got.versions == want.versions && t.artists.any { a -> SongTitle.artists(a.name).any { it in artists } }
            if (same) cover(t) else null
        }
    }

    /** The smallest image that is still sharp in a row. */
    private fun cover(t: SpotifyTrack): String? =
        t.album.images.let { all -> all.filter { (it.width ?: 0) >= 150 }.minByOrNull { it.width ?: 0 } ?: all.firstOrNull() }?.url
}
