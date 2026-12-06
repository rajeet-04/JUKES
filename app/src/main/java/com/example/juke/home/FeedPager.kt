package com.example.juke.home

import com.example.juke.models.Track
import com.example.juke.network.RecommenderApi
import com.example.juke.network.SongTitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The endless part of Home. Each page turns the next seeds into three radio sections, never
 * repeating a song anywhere in the feed (or one already in the library). When the listener's own
 * seeds run out, the first song of every section shown so far becomes a seed, so the feed keeps
 * going into new territory instead of ending.
 */
class FeedPager(
    private val radio: suspend (videoId: String) -> List<RecommenderApi.YouTubeRecommendation>,
    private val isSpam: (String) -> Boolean = RecommenderApi::isSpamTitle,
    private val tuning: Tuning = Tuning(),
) {
    /** The knobs, with today's values as defaults. [heroEvery] 0 = never a hero mix. */
    data class Tuning(
        val pageSize: Int = 3,
        val maxAttempts: Int = 6,
        val quickPicks: Int = 20,
        val rowMax: Int = 16,
        val minSongs: Int = 4,
        val heroEvery: Int = 4,
        /** Percent of a row's size that may be songs the listener already has. */
        val familiarityPct: Int = 0,
        /** 0 = no limit. */
        val artistCap: Int = 0,
    )

    data class Page(val sections: List<HomeSection>, val failed: Boolean)

    private class Seed(val track: Track, val derived: Boolean)

    private val mutex = Mutex()
    private val seeds = ArrayDeque<Seed>()
    private val derivedPool = ArrayDeque<Seed>()
    private val seen = HashSet<String>()
    private val known = HashSet<String>()
    private var produced = 0

    val exhausted: Boolean get() = seeds.isEmpty() && derivedPool.isEmpty()

    fun reset(seeds: List<Track>, knownKeys: Set<String>) {
        this.seeds.clear()
        derivedPool.clear()
        seen.clear()
        known.clear()
        produced = 0
        known += knownKeys
        seeds.filter { it.ytVideoId != null }.distinctBy { it.uuid }
            .forEach { this.seeds.addLast(Seed(it, derived = false)) }
    }

    /** One page at a time: a second caller waits and then gets the page after. */
    suspend fun nextPage(): Page = mutex.withLock {
        val out = mutableListOf<HomeSection>()
        val taken = mutableListOf<Seed>()
        var attempts = 0
        var errors = 0
        while (out.size < tuning.pageSize && attempts < tuning.maxAttempts) {
            val batch = (0 until minOf(tuning.pageSize - out.size, tuning.maxAttempts - attempts))
                .mapNotNull { seeds.removeFirstOrNull() ?: derivedPool.removeFirstOrNull() }
            if (batch.isEmpty()) break
            taken += batch
            attempts += batch.size
            val results = coroutineScope {
                batch.map { s -> async { fetch(s.track.ytVideoId!!) } }.awaitAll()
            }
            // Assembled in seed order so the feed reads the same however the fetches finish.
            batch.zip(results).forEach { (s, recs) ->
                if (recs == null) errors++ else build(s, recs)?.let { out += it }
            }
        }
        if (out.isEmpty() && errors > 0 && errors == attempts) {
            // Nothing landed (offline): put the seeds back so a retry asks for the same page.
            taken.asReversed().forEach { if (it.derived) derivedPool.addFirst(it) else seeds.addFirst(it) }
            return@withLock Page(emptyList(), failed = true)
        }
        Page(out, failed = false)
    }

    private suspend fun fetch(videoId: String) = try {
        radio(videoId)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun build(seed: Seed, recs: List<RecommenderApi.YouTubeRecommendation>): HomeSection? {
        val n = produced
        val limit = if (n == 0) tuning.quickPicks else tuning.rowMax
        val seedKey = SongTitle.key(seed.track.title, seed.track.artist)
        val picked = ArrayList<FeedSong>()
        var familiar = limit * tuning.familiarityPct / 100
        for (rec in recs) {
            if (picked.size >= limit) break
            if (rec.id.isBlank() || isSpam(rec.title)) continue
            val song = FeedSong.from(rec)
            val key = song.key
            if (key == seedKey || key in seen || picked.any { it.key == key }) continue
            if (key in known && familiar-- <= 0) continue
            if (tuning.artistCap > 0 && picked.count { it.artist == song.artist } >= tuning.artistCap) continue
            picked += song
        }
        if (picked.size < tuning.minSongs) return null
        seen += picked.map { it.key }
        produced++
        picked.first().let {
            derivedPool.addLast(
                Seed(Track(uuid = "yt:${it.videoId}", title = it.title, artist = it.artist, durationSec = 0, ytVideoId = it.videoId), derived = true)
            )
        }
        val id = "s$n-${seed.track.uuid}"
        val t = seed.track
        return when {
            n == 0 -> HomeSection.QuickPicks(id, "Quick picks", picked, t)
            tuning.heroEvery > 0 && n % tuning.heroEvery == tuning.heroEvery - 1 -> HomeSection.HeroMix(id, "Mixed for you", "Based on ${t.artist}", picked, t)
            seed.derived -> HomeSection.SongRow(id, "Fresh finds", picked, t)
            else -> HomeSection.SongRow(id, "Because you played ${t.title}", picked, t)
        }
    }
}
