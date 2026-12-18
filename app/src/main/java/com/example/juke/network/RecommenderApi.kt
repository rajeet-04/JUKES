package com.example.juke.network

import android.util.Log
import com.example.juke.models.SpotifyTrack
import io.ktor.client.call.body
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.math.abs
import kotlin.math.max

/**
 * YouTube Music Recommender API Service.
 * 
 * Provides:
 * 1. Best video match search for songs
 * 2. Full radio queue recommendations from YouTube Music
 * 3. Spotify validation and filtering
 */
object RecommenderApi {

    private const val TAG = "RecommenderApi"
    private const val YT_MUSIC_API_URL =
        "https://music.youtube.com/youtubei/v1/next?prettyPrint=true"

    private val OFFICIAL_KEYWORDS = listOf(
        "official", "official video", "official music video", "official lyric video",
        "music video", "vevo", "official audio", "audio", "visualizer", "official visualizer",
        "from the album", "album version", "single", "ep", "lp",
        "remastered", "anniversary edition", "deluxe edition",
        "radio edit", "clean", "explicit",
        "prod by", "produced by", "ft.", "feat.", "featuring",
        "original", "original song", "original soundtrack", "ost", "soundtrack",
        "theme", "title track", "lead single", "debut single",
        "official performance", "official live video", "session", "studio version"
    )


    private val SPAM_KEYWORDS = listOf(
        "remix", "cover", "fan made", "fanmade", "ai cover", "ai version", "voice model",
        "karaoke", "instrumental", "no vocals", "vocals removed",
        "8d", "8d audio", "slowed", "reverb", "nightcore", "bass boosted",
        "sped up", "speed up", "pitch shifted", "chipmunk",
        "live", "acoustic", "tutorial", "how to", "reaction", "review",
        "mashup", "mix", "lyrics", "lyric video", "english translation",
        "reaction video", "reactionplus", "mashup reaction",
        "tiktok", "shorts", "edit", "edit audio", "overlay", "transition",
        "loop", "extended", "hour version", "1 hour", "10 hour", "24/7",
        "background music", "study", "sleep", "relaxing", "meditation", "ambience", "ambient",
        "stem", "stems", "multitrack", "isolation",
        "behind the scenes", "bts", "making of", "explained", "breakdown",
        "teaser", "trailer", "preview", "snippet",
        "leak", "leaked", "unreleased", "demo", "rough mix", "work in progress", "wip"
    )


    /**
     * YouTube Music recommendation result.
     */
    @Serializable
    data class YouTubeRecommendation(
        val id: String,
        val title: String,
        val artist: String,
        val duration: String? = null // Duration in "MM:SS" format
    )

    private fun getOfficialScore(title: String): Double {
        val lowerTitle = title.lowercase()
        var score = 0.0

        OFFICIAL_KEYWORDS.forEach { keyword ->
            val kwLower = keyword.lowercase()
            // Use word boundaries to prevent substring matches (e.g. "ost" in "lost", "ep" in "deep")
            val pattern = if (kwLower.all { it.isLetterOrDigit() }) {
                Regex("\\b${Regex.escape(kwLower)}\\b")
            } else {
                // For keywords with special chars (like "ft.", "prod by"), match standalone
                Regex("(?:^|\\s)${Regex.escape(kwLower)}(?:\\s|$)")
            }
            if (pattern.containsMatchIn(lowerTitle)) {
                score += 1.0
            }
        }

        if (score > 1.0) {
            score += 0.5
        }

        return score
    }

    /**
     * Check if a song title contains spam/unwanted keywords.
     */
    private fun isSpamOrVariant(title: String): String? {
        val lowerTitle = title.lowercase()
        for (keyword in SPAM_KEYWORDS) {
            val kwLower = keyword.lowercase()
            // Use word boundaries to prevent substring matches (e.g. "mix" in "mixed signals")
            val pattern = Regex("\\b${Regex.escape(kwLower)}\\b")
            if (pattern.containsMatchIn(lowerTitle)) {
                return keyword
            }
        }
        return null
    }

    /**
     * Parse artist names from a comma/and-separated string.
     * 
     * Examples:
     * "Artist A, Artist B, Artist C" → ["Artist A", "Artist B", "Artist C"]
     * "Artist A and Artist B" → ["Artist A", "Artist B"]
     * "Artist A, Artist B and Artist C" → ["Artist A", "Artist B", "Artist C"]
     * "Artist A feat. Artist B" → ["Artist A feat. Artist B"] (keeps feat. together)
     */
    private fun parseArtists(artistString: String): List<String> {
        if (artistString.isEmpty()) return emptyList()

        // Replace " and " with a comma for uniform parsing
        val normalized = artistString.replace(" and ", ", ")

        // Split by comma or "&" (YouTube Music joins artists with "&", Spotify with ", ")
        return normalized
            .split(",", "&")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }

    /**
     * Compare two lists of artists and return a weighted similarity score.
     * 
     * Considers:
     * - How many artists match between the two lists
     * - Similarity of artist names using Levenshtein distance
     * - Gives higher weight to matching artists
     * 
     * @param spotifyArtists Artists from Spotify (original song)
     * @param youtubeArtists Artists from YouTube recommendation
     * @return Similarity score from 0.0 to 1.0
     */
    private fun artistListSimilarity(
        spotifyArtists: List<String>,
        youtubeArtists: List<String>
    ): Double {
        if (spotifyArtists.isEmpty() || youtubeArtists.isEmpty()) {
            return 0.0
        }

        var totalScore = 0.0
        var matchCount = 0

        // Check each Spotify artist against YouTube artists
        for (spotifyArtist in spotifyArtists) {
            var bestMatch = 0.0

            for (youtubeArtist in youtubeArtists) {
                val artistSim = similarity(spotifyArtist, youtubeArtist)
                if (artistSim > bestMatch) {
                    bestMatch = artistSim
                }
            }

            // If we found a good match (>60%), count it
            if (bestMatch > 0.6) {
                matchCount++
                totalScore += bestMatch
            }
        }

        // Calculate final score based on:
        // 1. How many artists matched
        // 2. Average similarity of matched artists
        // 3. Bonus for matching multiple artists

        if (matchCount == 0) {
            return 0.0 // No artist matches
        }

        val averageMatch = totalScore / spotifyArtists.size
        val matchRatio = matchCount.toDouble() / spotifyArtists.size

        // Combine: 70% weight to average match, 30% weight to match ratio
        // This gives preference to recommendations with multiple matching artists
        return (averageMatch * 0.7) + (matchRatio * 0.3)
    }

    /**
     * Calculate similarity between two strings using Levenshtein distance.
     */
    private fun similarity(a: String, b: String): Double {
        val dist = levenshtein(a.lowercase(), b.lowercase())
        return 1.0 - dist.toDouble() / max(a.length, b.length).coerceAtLeast(1)
    }

    private fun levenshtein(a: String, b: String): Int {
        val dp = Array(a.length + 1) { IntArray(b.length + 1) }

        for (i in 0..a.length) dp[i][0] = i
        for (j in 0..b.length) dp[0][j] = j

        for (i in 1..a.length) {
            for (j in 1..b.length) {
                dp[i][j] = minOf(
                    dp[i - 1][j] + 1,
                    dp[i][j - 1] + 1,
                    dp[i - 1][j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1
                )
            }
        }
        return dp[a.length][b.length]
    }

    /**
     * Clean title by removing content in parentheses or brackets to improve matching.
     * e.g., "Song Name (feat. Artist)" -> "Song Name"
     */
    private fun cleanTitle(title: String): String {
        return title.replace(Regex("\\s*[(\\[].*?[)\\]]"), "").trim()
    }

    /**
     * Extract all artist text from JSON runs array.
     * 
     * The YouTube Music API returns artist names in multiple runs separated by commas/and.
     * This function concatenates all runs to get the complete artist string.
     * 
     * Example JSON structure:
     * "shortBylineText": {
     *   "runs": [
     *     {"text": "Artist A"},
     *     {"text": ", "},
     *     {"text": "Artist B"},
     *     {"text": " and "},
     *     {"text": "Artist C"}
     *   ]
     * }
     * 
     * Result: "Artist A, Artist B and Artist C"
     */
    private fun extractArtistFromRuns(runsArray: JsonArray?): String {
        if (runsArray == null) return "Unknown"

        return try {
            runsArray
                .map { it.jsonObject.textAt("text")?.trim().orEmpty() }
                .filter { it.isNotEmpty() }
                .joinToString("")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to extract artist from runs: ${e.message}")
            "Unknown"
        }
    }

    /**
     * Parse duration string to seconds.
     */
    private fun parseDurationToSeconds(durationStr: String?): Int? {
        if (durationStr.isNullOrBlank()) return null

        return try {
            val parts = durationStr.split(":")
            when (parts.size) {
                2 -> { // MM:SS
                    val minutes = parts[0].toIntOrNull() ?: 0
                    val seconds = parts[1].toIntOrNull() ?: 0
                    minutes * 60 + seconds
                }

                3 -> { // HH:MM:SS
                    val hours = parts[0].toIntOrNull() ?: 0
                    val minutes = parts[1].toIntOrNull() ?: 0
                    val seconds = parts[2].toIntOrNull() ?: 0
                    hours * 3600 + minutes * 60 + seconds
                }

                else -> null
            }
        } catch (_: Exception) {
            Log.w(TAG, "Failed to parse duration: $durationStr")
            null
        }
    }

    /**
     * Calculate duration similarity (returns 1.0 for exact match, 0.0 for large difference).
     * More strict than before to ensure high confidence in duration matching.
     */
    private fun durationSimilarity(youtubeDuration: Int?, spotifyDuration: Int?): Double {
        if (youtubeDuration == null || spotifyDuration == null) return 0.3 // Lower neutral score

        val diff = abs(youtubeDuration - spotifyDuration)
        // Apply stricter thresholds
        return when {
            diff <= 15 -> 1.0    // Within 15 seconds = perfect match
            diff <= 30 -> 0.9    // Within 30 seconds = excellent match
            diff <= 45 -> 0.8    // Within 45 seconds = very good match
            diff <= 60 -> 0.7    // Within 1 minute = good match
            diff <= 90 -> 0.6    // Within 1.5 minutes = reasonable match
            diff <= 120 -> 0.4   // Within 2 minutes = marginal match
            diff <= 180 -> 0.2   // Within 3 minutes = poor match
            else -> 0.0          // Too different
        }
    }


    /** Renditions that are a different recording of the song; fine only when the request names them. */
    private val RENDITION_WORDS = listOf(
        "version", "instrumental", "lofi", "lo fi", "sped", "flute", "piano", "guitar", "violin", "sitar",
        "sax", "saxophone", "tabla", "harmonium", "santoor", "shehnai", "veena", "ukulele", "cello",
        "drum", "drums", "orchestral", "symphony", "ringtone", "bgm", "unplugged", "reprise"
    )
    private val NON_LETTER = Regex("""[^\p{L}\p{N}]+""")

    /** True when [title] is an instrument/alternate version of the song that [query] did not ask for. */
    fun isUnrequestedRendition(title: String, query: String): Boolean {
        fun words(text: String) = " " + NON_LETTER.replace(text.lowercase(), " ").trim() + " "
        val t = words(title)
        val q = words(query)
        return RENDITION_WORDS.any { " $it " in t && " $it " !in q }
    }

    /** True when a title looks like a remix/cover/spam variant that should never be auto-queued. */
    fun isSpamTitle(title: String): Boolean = isSpamOrVariant(title) != null

    /**
     * Stable identity for "the same song" across YouTube and Spotify spellings: upload labels and
     * credits dropped, version tags (remix, live, female version...) kept, first artist only.
     * See [SongTitle]; recordings that share a key are told apart by length ([SongIndex]).
     */
    fun songKey(title: String, artist: String): String = SongTitle.key(title, artist)

    /** Match one YouTube Music item to its Spotify track (null if no confident match). */
    suspend fun matchOnSpotify(rec: YouTubeRecommendation): ValidatedRecommendation? =
        validateSingleRecommendation(rec, ytIndex = 0)

    // A song's radio depends on which upload seeds it: YouTube Music seeds with the album-track
    // (audio) upload, while a stored id is often the music video, whose radio is quite different
    // (about a third of the audio radio's picks for the same song). Cached per song.
    private val audioSeeds = java.util.concurrent.ConcurrentHashMap<String, String>()
    private const val YT_MUSIC_SEARCH_URL = "https://music.youtube.com/youtubei/v1/search?prettyPrint=false"
    private const val YT_SONGS_FILTER = "EgWKAQIIAWoSEAMQBBAJEA4QChAFEBEQEBAV"

    /** The album-track (audio) video id for a song, or null when none matches the title and length. */
    suspend fun audioSeedFor(title: String, artist: String, durationSec: Int): String? {
        val key = songKey(title, artist)
        audioSeeds[key]?.let { return it.takeIf { id -> id.isNotEmpty() } }
        return try {
            val body = buildJsonObject {
                put("query", "$title $artist")
                put("params", YT_SONGS_FILTER)
                put("context", youtubeMusicContext())
            }
            val response = ApiClient.httpClient.post(YT_MUSIC_SEARCH_URL) {
                contentType(ContentType.Application.Json)
                setBody(body.toString())
                header("User-Agent", "Mozilla/5.0")
            }
            val root = Json.parseToJsonElement(response.body<ByteArray>().decodeToString()).jsonObject
            val wanted = SongTitle.parse(title)
            val found = songRows(root).firstNotNullOfOrNull { row ->
                val id = row.objectAt("playlistItemData")?.textAt("videoId") ?: return@firstNotNullOfOrNull null
                val columns = row.arrayAt("flexColumns") ?: return@firstNotNullOfOrNull null
                fun text(i: Int): String {
                    val runs = columns.getOrNull(i)?.jsonObject
                        ?.objectAt("musicResponsiveListItemFlexColumnRenderer")
                        ?.objectAt("text")?.arrayAt("runs") ?: return ""
                    return runs.joinToString("") { it.jsonObject.textAt("text").orEmpty() }
                }
                val rowTitle = text(0)
                val length = SongTitle.clockSeconds(text(1).substringAfterLast(" • "))
                val sameSong = SongTitle.parse(rowTitle).core == wanted.core && !SongTitle.differentVersion(rowTitle, title)
                val sameLength = durationSec <= 0 || length == null || abs(length - durationSec) <= 5
                id.takeIf { sameSong && sameLength }
            }
            audioSeeds[key] = found.orEmpty()
            found
        } catch (e: Exception) {
            Log.w(TAG, "Audio seed lookup failed for '$title': ${e.message}")
            null
        }
    }

    /** Song rows from a YouTube Music (songs-filtered) search response, best first. */
    private fun songRows(node: JsonElement, out: MutableList<JsonObject> = mutableListOf()): List<JsonObject> {
        when (node) {
            is JsonObject -> {
                node.objectAt("musicResponsiveListItemRenderer")?.let { out += it }
                node.values.forEach { songRows(it, out) }
            }
            is JsonArray -> node.forEach { songRows(it, out) }
            else -> Unit
        }
        return out
    }

    private fun youtubeMusicContext() = buildJsonObject {
        put("client", buildJsonObject {
            put("hl", "en-IN")
            put("gl", "IN")
            put("clientName", "WEB_REMIX")
            put("clientVersion", "1.20251203.02.00")
        })
    }

    private fun JsonObject.objectAt(name: String): JsonObject? = this[name]?.jsonObject
    private fun JsonObject.arrayAt(name: String): JsonArray? = this[name]?.jsonArray
    private fun JsonObject.textAt(name: String): String? = this[name]?.jsonPrimitive?.contentOrNull

    private fun JsonObject.radioTracks(): JsonArray? = objectAt("contents")
        ?.objectAt("singleColumnMusicWatchNextResultsRenderer")
        ?.objectAt("tabbedRenderer")
        ?.objectAt("watchNextTabbedResultsRenderer")
        ?.arrayAt("tabs")?.firstOrNull()?.jsonObject
        ?.objectAt("tabRenderer")
        ?.objectAt("content")
        ?.objectAt("musicQueueRenderer")
        ?.objectAt("content")
        ?.objectAt("playlistPanelRenderer")
        ?.arrayAt("contents")

    private fun JsonObject.firstRunText(name: String): String? =
        objectAt(name)?.arrayAt("runs")?.firstOrNull()?.jsonObject?.textAt("text")

    /**
     * Fetch full radio queue recommendations from YouTube Music.
     * 
     * This performs a 2-step process:
     * 1. Get the radio playlist ID for the given video
     * 2. Fetch the full queue (up to 50 songs)
     * 
     * @param videoId YouTube video ID to base recommendations on
     * @return List of recommended songs (index 1 to ~49)
     */
    suspend fun fetchFullRadioQueue(videoId: String): List<YouTubeRecommendation> {
        Log.d(TAG, "fetchFullRadioQueue called with videoId: $videoId")

        return try {
            val context = youtubeMusicContext()

            // STEP 1: Get Radio Playlist ID
            Log.d(TAG, "Step 1: Getting radio playlist ID")
            val step1Payload = buildJsonObject {
                put("videoId", videoId)
                put("context", context)
            }

            val step1Response = ApiClient.httpClient.post(YT_MUSIC_API_URL) {
                contentType(ContentType.Application.Json)
                setBody(step1Payload.toString())
                header("User-Agent", "Mozilla/5.0")
            }

            val step1Body: ByteArray = step1Response.body()
            val root = Json.parseToJsonElement(step1Body.decodeToString()).jsonObject

            val playlistId = try {
                root.radioTracks()?.firstOrNull()?.jsonObject
                    ?.objectAt("playlistPanelVideoRenderer")
                    ?.objectAt("menu")
                    ?.objectAt("menuRenderer")
                    ?.arrayAt("items")?.firstOrNull()?.jsonObject
                    ?.objectAt("menuNavigationItemRenderer")
                    ?.objectAt("navigationEndpoint")
                    ?.objectAt("watchEndpoint")
                    ?.textAt("playlistId")
                    ?: return emptyList()
            } catch (e: Exception) {
                Log.e(TAG, "Failed to extract playlist ID: ${e.message}", e)
                return emptyList()
            }

            Log.d(TAG, "Got playlist ID: $playlistId")

            // STEP 2: Fetch Full Queue
            val step2Payload = buildJsonObject {
                put("videoId", videoId)
                put("playlistId", playlistId)
                put("isAudioOnly", true)
                put("tunerSettingValue", "AUTOMIX_SETTING_NORMAL")
                put("context", context)
            }

            val step2Response = ApiClient.httpClient.post(YT_MUSIC_API_URL) {
                contentType(ContentType.Application.Json)
                setBody(step2Payload.toString())
                header("User-Agent", "Mozilla/5.0")
            }

            val step2Body: ByteArray = step2Response.body()
            val queueRoot = Json.parseToJsonElement(step2Body.decodeToString()).jsonObject

            val tracks = try {
                queueRoot.radioTracks() ?: return emptyList()
            } catch (e: Exception) {
                Log.e(TAG, "Failed to extract tracks: ${e.message}", e)
                return emptyList()
            }

            // A real radio starts with its seed. YouTube sometimes answers with an unrelated
            // generic list instead (seen on device: a Seedhe Maut seed returned folk/bhajan
            // trending songs); queueing that poisons the whole session, so reject it.
            val firstId = tracks.firstOrNull()?.jsonObject
                ?.objectAt("playlistPanelVideoRenderer")?.textAt("videoId")
            if (firstId != videoId) {
                Log.w(TAG, "Radio for $videoId starts with $firstId, not the seed; ignoring it")
                return emptyList()
            }

            val recommendations = mutableListOf<YouTubeRecommendation>()

            // Skip index 0 (the original song), get 1 to last
            tracks.forEachIndexed { index, el ->
                if (index == 0) return@forEachIndexed // Skip first track

                try {
                    val node = el.jsonObject.objectAt("playlistPanelVideoRenderer") ?: return@forEachIndexed
                    val videoIdRec = node.textAt("videoId") ?: return@forEachIndexed
                    val title = node.firstRunText("title") ?: return@forEachIndexed

                    val artist = extractArtistFromRuns(node.objectAt("shortBylineText")?.arrayAt("runs"))
                    val duration = try {
                        node.firstRunText("lengthText")
                    } catch (e: Exception) {
                        Log.w(TAG, "Could not extract duration for ${title}: ${e.message}")
                        null
                    }

                    recommendations.add(
                        YouTubeRecommendation(
                            id = videoIdRec,
                            title = title,
                            artist = artist,
                            duration = duration
                        )
                    )

                    Log.d(TAG, "[$index] $title — $artist (${duration ?: "unknown duration"})")

                } catch (e: Exception) {
                    Log.e(TAG, "Error parsing track at index $index: ${e.message}")
                }
            }

            Log.d(TAG, "Successfully fetched ${recommendations.size} recommendations")
            recommendations

        } catch (e: Exception) {
            Log.e(TAG, "Error fetching radio queue: ${e.message}", e)
            emptyList()
        }
    }

    /** A Spotify result accepted as the same song as a YouTube item, with its scores. */
    data class SpotifyMatch(
        val track: SpotifyTrack,
        val titleSimilarity: Double,
        val durationSimilarity: Double,
        val confidence: Double,
    )

    /**
     * Which of Spotify's top 5 [tracks] is the same song as [rec], or null if none is.
     *
     * The title has to match: the same core title and version ([SongTitle.parse]), or a close
     * spelling. Artist and length alone are not enough. Without that gate, another song by the
     * same artist of about the same length scored 0.97 and was accepted (Trending "Jawani Pa"
     * played "Janua Se Jeet Jayi", "Casa Tupka Anthemo" played "Millionaire").
     */
    fun bestSpotifyMatch(rec: YouTubeRecommendation, tracks: List<SpotifyTrack>): SpotifyMatch? {
        val youtubeDurationSec = parseDurationToSeconds(rec.duration)
        val youtubeArtists = parseArtists(rec.artist)
        val ourTitle = SongTitle.parse(rec.title)
        var best: SpotifyMatch? = null

        for (spotifyTrack in tracks.take(5)) {
            val spotifyDurationSec = spotifyTrack.durationMs / 1000
            // A clearly different length is a different recording (live, extended, wrong song).
            if (youtubeDurationSec != null && abs(youtubeDurationSec - spotifyDurationSec) > 20) continue

            val rawTitleSim = similarity(rec.title, spotifyTrack.name)
            val cleanTitleSim = similarity(cleanTitle(rec.title), cleanTitle(spotifyTrack.name))
            // A different version (remix vs original, live vs studio) is not the same song even
            // when the bare titles match: judge it on the raw title and halve that.
            val titleSimilarity = if (SongTitle.differentVersion(rec.title, spotifyTrack.name)) rawTitleSim * 0.5
            else maxOf(rawTitleSim, cleanTitleSim)
            val theirTitle = SongTitle.parse(spotifyTrack.name)
            val sameCoreTitle = ourTitle.core.isNotEmpty() && ourTitle.core == theirTitle.core &&
                ourTitle.versions == theirTitle.versions
            if (!sameCoreTitle && titleSimilarity < MIN_TITLE_SIMILARITY) continue

            val spotifyArtists = parseArtists(spotifyTrack.artists.joinToString(", ") { it.name })
            val artistSimilarity = artistListSimilarity(spotifyArtists, youtubeArtists)
            val durSim = durationSimilarity(youtubeDurationSec, spotifyDurationSec)

            // Text confidence: 70% artist, 30% title
            val textConfidence = (titleSimilarity * 0.3) + (artistSimilarity * 0.7)
            var confidence = (textConfidence * 0.6) + (durSim * 0.4)
            // Boost for excellent artist matches
            confidence += when {
                artistSimilarity >= 0.9 -> 0.15
                artistSimilarity >= 0.7 -> 0.1
                artistSimilarity >= 0.5 -> 0.05
                else -> 0.0
            }

            val accepted = when {
                titleSimilarity >= 0.8 && durSim >= 0.8 && confidence >= 0.75 -> true
                titleSimilarity >= 0.7 && durSim >= 0.6 && confidence >= 0.65 -> true
                durSim >= 0.95 && confidence >= 0.5 -> true
                confidence >= 0.7 -> true
                else -> false
            }
            if (accepted && confidence > (best?.confidence ?: 0.0)) {
                best = SpotifyMatch(spotifyTrack, titleSimilarity, durSim, confidence)
            }
        }
        return best
    }

    /** Below this (and without the same core title) a Spotify result is a different song. */
    private const val MIN_TITLE_SIMILARITY = 0.7

    /**
     * Validate a single YouTube recommendation against Spotify.
     * Returns a ValidatedRecommendation if the match is accepted, null otherwise.
     *
     * @param rec The YouTube recommendation to validate
     * @param ytIndex The original index in the YouTube recommendations list
     */
    private suspend fun validateSingleRecommendation(
        rec: YouTubeRecommendation,
        ytIndex: Int
    ): ValidatedRecommendation? {
        try {
            // Search Spotify
            val query = "${rec.title} ${rec.artist}"
            val searchResponse = try {
                SpotifyApi.search(query, listOf("track"))
            } catch (offlineEx: OfflineException) {
                Log.w(TAG, "Device offline while validating '${rec.title}'. Stopping.")
                throw offlineEx
            }

            val spotifyResults = searchResponse.tracks?.items ?: emptyList()
            if (spotifyResults.isEmpty()) {
                Log.d(TAG, "No Spotify results for: $query")
                return null
            }

            val match = bestSpotifyMatch(rec, spotifyResults)
            val spotifyUrl = match?.track?.externalUrls?.spotify
            if (match != null && spotifyUrl != null) {
                val bestMatch = match.track
                Log.d(
                    TAG,
                    "✓ Validated [$ytIndex]: ${bestMatch.name} by ${bestMatch.artists.first().name} (Title: ${(match.titleSimilarity * 100).toInt()}%, Duration: ${(match.durationSimilarity * 100).toInt()}%, Conf: ${(match.confidence * 100).toInt()}%)"
                )

                return ValidatedRecommendation(
                    youtubeVideoId = rec.id,
                    title = bestMatch.name,
                    artist = bestMatch.artists.joinToString(", ") { it.name },
                    spotifyUrl = spotifyUrl,
                    confidence = match.confidence,
                    isOfficial = getOfficialScore(rec.title) > 0.0,
                    durationSec = bestMatch.durationMs / 1000,
                    ytIndex = ytIndex
                )
            } else {
                Log.d(TAG, "✗ Rejected [$ytIndex]: ${rec.title} (no Spotify result with the same title, length and artist)")
            }
        } catch (e: OfflineException) {
            throw e // Propagate offline to stop all batches
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e // canceled (e.g. a new song started), not a failure
        } catch (e: Exception) {
            Log.e(TAG, "Error validating ${rec.title}: ${e.message}", e)
        }
        return null
    }


    /**
     * Validated recommendation with Spotify link.
     */
    @Serializable
    data class ValidatedRecommendation(
        val youtubeVideoId: String,
        val title: String,
        val artist: String,
        val spotifyUrl: String,
        val confidence: Double,
        val isOfficial: Boolean,
        val durationSec: Int,
        val ytIndex: Int = 0,
        val composite: Double = 0.0
    )

}