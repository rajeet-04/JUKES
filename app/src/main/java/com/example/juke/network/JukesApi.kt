package com.example.juke.network

import com.example.juke.models.withWordSync
import com.example.juke.models.trusted
import android.content.Context
import androidx.core.content.edit
import android.content.SharedPreferences
import android.util.Log
import com.example.juke.BuildConfig
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds

/**
 * The JUKES backend's `/v1` API (docs: API_handbook/JUKES_API.md and JUKES_APP_HANDBOOK.md).
 *
 * The server downloads the whole file before serving it, so playback is prepare, then poll the job
 * until it is ready, then play `audio_url` (a complete file with Content-Length and byte ranges).
 * Anonymous: no key or token is sent.
 */
object JukesApi {
    private const val TAG = "JukesApi"
    private val json = Json { ignoreUnknownKeys = true }
    private val base get() = BuildConfig.JUKE_BACKEND_URL.trimEnd('/')

    /** How long a play or download waits for the server to finish the file (handbook: ~2 min). */
    const val PREPARE_BUDGET_MS = 120_000L
    private const val MAX_PREPARES = 3
    private val NO_RETRY_CODES = setOf("extraction_failed", "authentication_required")
    private val POLL_DELAYS_MS = longArrayOf(1_000, 2_000, 3_000) // then every 3 s
    /** The server holds a job poll up to this long and answers the moment the job finishes. */
    private const val LONG_POLL_SEC = 10
    /** How long prepare may hold the request: a cold song is ready in ~1 s, an age-gated one in ~12 s (then the job poll takes over). */
    private const val PREPARE_WAIT_SEC = 10

    /**
     * Audio settings toggle (on by default): for immediate playback, ask for the server's progressive HLS
     * stream and start on it while the file is still downloading. Downloads keep the completed file.
     */
    @Volatile var progressiveEnabled = true

    /**
     * Receives a video's loudness as the server reports it; set by the audio effects. [peak] (dBTP) is
     * there only when the server measured the file itself; YouTube's figure comes without one.
     */
    @Volatile var onLoudness: ((videoId: String, lufs: Float, peak: Float?) -> Unit)? = null

    /**
     * Receives (media id, backend video id) when a song's audio comes from [url]; the video id is
     * null when another source supplied it. Set by the audio effects, which then look the saved file's
     * loudness up by that video.
     */
    @Volatile var onAudioSource: ((mediaId: String, videoId: String?) -> Unit)? = null

    fun noteAudioSource(mediaId: String, url: String) = onAudioSource?.invoke(mediaId, videoIdOf(url))

    @Serializable
    private data class LoudnessBatch(val loudness: Map<String, Figure> = emptyMap()) {
        @Serializable
        data class Figure(val lufs: Float, val peak: Float? = null)
    }

    /**
     * Ask the server for its measurements of [videoIds] (100 per request) and pass each one found to
     * [onLoudness]. Returns how many it had; videos it hasn't measured yet are left out.
     */
    suspend fun refreshLoudness(videoIds: List<String>, client: HttpClient = ApiClient.httpClient): Int {
        if (!AlexaBackendApi.isConfigured || !BuildConfig.JUKE_BACKEND_V1) return 0
        var found = 0
        for (chunk in videoIds.filter { VIDEO_ID.matches(it) }.chunked(100)) {
            val batch = try {
                call<LoudnessBatch>(client, HttpMethod.Get, "/v1/loudness?ids=${chunk.joinToString(",")}")
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.d(TAG, "Loudness refresh failed: ${e.message}")
                break
            }
            for ((id, f) in batch.loudness) { noteLoudness(id, f.lufs, f.peak); found++ }
        }
        return found
    }

    private val VIDEO_ID = Regex("[\\w-]{11}")

    private fun noteLoudness(videoId: String, lufs: Float?, peak: Float?) {
        if (lufs != null && lufs.isFinite() && videoId.isNotBlank())
            onLoudness?.invoke(videoId, lufs, peak?.takeIf { it.isFinite() })
    }

    @Serializable
    data class Prepared(
        @SerialName("video_id") val videoId: String,
        val title: String = "",
        val artist: String = "",
        @SerialName("duration_ms") val durationMs: Long? = null,
        @SerialName("job_id") val jobId: String,
        val status: String,
        @SerialName("audio_url") val audioUrl: String? = null,
        val streamable: Boolean = false,
        @SerialName("stream_url") val streamUrl: String? = null,
        /** "warmup" when a warmup produced this file, "requested" otherwise. */
        val pool: String? = null,
        /** Exact title and artist, but a longer upload (music videos carry intros): skip our length check. */
        @SerialName("length_relaxed") val lengthRelaxed: Boolean = false,
        /** Right song and length, but the singer is credited instead of the composer (or vice versa): skip our artist check. */
        @SerialName("artist_relaxed") val artistRelaxed: Boolean = false,
        /** The song's loudness (LUFS): the server's own measurement, or YouTube's figure. */
        @SerialName("loudness_lufs") val loudnessLufs: Float? = null,
        /** True peak (dBTP); only with the server's own measurement. */
        @SerialName("loudness_peak") val loudnessPeak: Float? = null,
        /** Why the server could not prepare the song (set when [status] is "failed"). */
        val error: JobError? = null,
    )

    @Serializable
    data class Job(
        @SerialName("job_id") val jobId: String,
        val status: String,
        @SerialName("audio_url") val audioUrl: String? = null,
        val error: JobError? = null,
        val streamable: Boolean = false,
        @SerialName("stream_url") val streamUrl: String? = null,
        @SerialName("loudness_lufs") val loudnessLufs: Float? = null,
        @SerialName("loudness_peak") val loudnessPeak: Float? = null,
    )

    @Serializable
    data class JobError(val code: String = "", val retryable: Boolean = false)

    @Serializable
    data class RadioTrack(
        @SerialName("video_id") val videoId: String,
        val title: String = "",
        val artist: String = "",
        @SerialName("duration_ms") val durationMs: Long? = null,
    )

    @Serializable
    private data class Radio(
        val tracks: List<RadioTrack> = emptyList(),
        @SerialName("personalization_status") val status: String = "",
    )

    @Serializable
    private data class Issued(val token: String)

    // -- Optional personalisation: the user's YouTube Music session lives on the backend, tied to
    // an installation token kept here. ponytail: token in app-private prefs, Keystore if it matters.
    enum class Session { OFF, CONNECTED, RECONNECT }

    private var prefs: SharedPreferences? = null
    private val _session = MutableStateFlow(Session.OFF)
    val session: StateFlow<Session> = _session.asStateFlow()

    /** Settings toggle: backend (signed-in account) radio first instead of anonymous direct radio. */
    @Volatile var personalisedRadio = false
        private set
    // Serialize account changes, but never hold the lock during a radio lookup.
    private val identityLock = Mutex()
    private class Identity(val token: String?)
    @Volatile private var identity = Identity(null)
    internal var clearRadioBrowser: suspend () -> Unit = {}

    fun init(context: Context) {
        restoreRadio(context.getSharedPreferences("jukes_identity", Context.MODE_PRIVATE))
    }

    internal fun restoreRadio(p: SharedPreferences) {
        prefs = p
        personalisedRadio = p.getBoolean("personalised", false)
        identity = Identity(p.getString("token", null)?.takeIf { it.isNotBlank() })
        val saved = runCatching { Session.valueOf(p.getString("session", "OFF")!!) }.getOrDefault(Session.OFF)
        _session.value = if (saved == Session.CONNECTED && identity.token == null) Session.RECONNECT else saved
    }

    fun setPersonalisedRadio(on: Boolean) {
        personalisedRadio = on
        prefs?.edit { putBoolean("personalised", on) }
    }

    private fun saveIdentity(token: String?, state: Session) {
        identity = Identity(token)
        prefs?.edit {
            if (token == null) remove("token") else putString("token", token)
            putString("session", state.name)
            putBoolean("personalised", personalisedRadio)
        }
        _session.value = state
    }

    @Serializable
    private data class Connection(val connected: Boolean)

    private fun JukesException.invalidToken() = http == 401 && code == "invalid_token"

    private suspend fun stale(request: Identity, revoked: Boolean = false) = identityLock.withLock {
        // Ignore responses from requests sent before disconnect or credential replacement.
        if (identity === request) saveIdentity(if (revoked) null else request.token, Session.RECONNECT)
    }

    suspend fun checkRadioSession(client: HttpClient = ApiClient.httpClient) {
        val request = identity
        if (_session.value != Session.CONNECTED || request.token == null) return
        try {
            val status = call<Connection>(client, HttpMethod.Get, "/v1/me/youtube?verify=1", auth = request.token)
            if (!status.connected) stale(request)
        } catch (e: CancellationException) {
            throw e
        } catch (e: JukesException) {
            if (e.invalidToken()) stale(request, revoked = true)
        } catch (_: Exception) {
            // Offline, timeout or incompatible response. Leave the saved login alone.
        }
    }

    suspend fun connectYoutube(cookie: String, client: HttpClient = ApiClient.httpClient) = identityLock.withLock {
        val existing = identity.token
        suspend fun issue(): String {
            val token = call<Issued>(client, HttpMethod.Post, "/v1/installations").token
            check(token.isNotBlank())
            saveIdentity(token, _session.value)
            return token
        }
        suspend fun connect(token: String) {
            val result = call<Connection>(
                client, HttpMethod.Put, "/v1/me/youtube",
                buildJsonObject { put("cookie", cookie); put("account_index", 0) }, auth = token
            )
            check(result.connected)
            saveIdentity(token, Session.CONNECTED)
        }
        try {
            connect(existing ?: issue())
        } catch (e: JukesException) {
            if (existing == null || !e.invalidToken()) throw e
            saveIdentity(null, Session.RECONNECT)
            connect(issue())
        }
    }

    suspend fun disconnectYoutube(client: HttpClient = ApiClient.httpClient) = identityLock.withLock {
        clearRadioBrowser()
        identity.token?.let {
            try {
                call<Unit>(client, HttpMethod.Delete, "/v1/me", auth = it)
            } catch (e: JukesException) {
                if (!e.invalidToken()) throw e
            }
        }
        personalisedRadio = false
        saveIdentity(null, Session.OFF)
    }

    @Serializable
    private data class ErrorBody(val error: Detail) {
        @Serializable
        data class Detail(val code: String = "", val retryable: Boolean = false)
    }

    /** A non-2xx answer. [code] is the server's error code, or `http_<status>` when it had none. */
    class JukesException(
        val http: Int,
        val code: String,
        val retryable: Boolean,
        val retryAfterSec: Int?,
    ) : Exception("JUKES backend HTTP $http $code")

    /** The server has no `/v1` routes (an older deployment): use the legacy `/audio/` endpoint. */
    class V1MissingException : Exception("Backend has no /v1 API")

    /** Title of the song the server is preparing for playback right now, for the UI. */
    private val _preparing = MutableStateFlow<String?>(null)
    val preparing: StateFlow<String?> = _preparing.asStateFlow()

    /** Songs the listener is waiting on right now. The link to YouTube is shared, so background fills hold back meanwhile. */
    private val foreground = MutableStateFlow(0)

    /** Returns once no listener-chosen song is loading, or after [maxMs] so fills never starve. */
    suspend fun awaitForegroundIdle(maxMs: Long = 20_000) {
        kotlinx.coroutines.withTimeoutOrNull(maxMs.milliseconds) { foreground.first { it == 0 } }
    }

    /** Opens the TLS connection to the backend (a new one costs ~1.2 s) so the first real call reuses it. */
    fun preconnect() {
        warmScope.launch {
            runCatching {
                ApiClient.okHttp.newCall(okhttp3.Request.Builder().head().url(base).build()).execute().close()
            }
        }
    }

    private val warmScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private suspend inline fun <reified T> call(
        client: HttpClient,
        method: HttpMethod,
        path: String,
        body: JsonObject? = null,
        auth: String? = null,
    ): T {
        val response = client.request("$base$path") {
            this.method = method
            auth?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            if (body != null) {
                contentType(ContentType.Application.Json)
                setBody(body.toString())
            }
        }
        val text = response.bodyAsText()
        val status = response.status.value
        if (status in 200..299) {
            @Suppress("UNCHECKED_CAST")
            return if (text.isBlank()) Unit as T else json.decodeFromString(text)
        }
        val error = runCatching { json.decodeFromString<ErrorBody>(text).error }.getOrNull()
        // An unknown route is a JSON 404 `not_found` on new servers and an HTML page on old ones.
        if (status == 404 && (error == null || error.code == "not_found")) throw V1MissingException()
        throw JukesException(
            http = status,
            code = error?.code ?: "http_$status",
            retryable = error?.retryable == true,
            retryAfterSec = response.headers[HttpHeaders.RetryAfter]?.toIntOrNull(),
        )
    }

    @Serializable
    private data class MatchReply(val matches: List<Match> = emptyList()) {
        @Serializable
        data class Match(val match: Found? = null, val error: String? = null)
        @Serializable
        data class Found(@SerialName("video_id") val videoId: String)
    }

    /**
     * YouTube Music video ids for up to 10 songs in one call, in order; null where the server found
     * no confident match (or could not be reached). The server applies the admin-pinned matches.
     */
    suspend fun matchVideoIds(
        songs: List<Triple<String, String, Int?>>,
        client: HttpClient = ApiClient.httpClient,
    ): List<String?> {
        if (songs.isEmpty()) return emptyList()
        val body = buildJsonObject {
            put("tracks", kotlinx.serialization.json.buildJsonArray {
                songs.forEach { (title, artist, sec) ->
                    add(track(title, artist.split(", ").first(), sec?.let { it * 1000L }))
                }
            })
        }
        return try {
            val reply = call<MatchReply>(client, HttpMethod.Post, "/v1/match", body)
            songs.indices.map { reply.matches.getOrNull(it)?.match?.videoId }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            songs.map { null }
        }
    }

    suspend fun matchVideoId(title: String, artist: String, durationSec: Int?): String? =
        matchVideoIds(listOf(Triple(title, artist, durationSec))).firstOrNull()

    private fun track(title: String, artist: String, durationMs: Long?) = buildJsonObject {
        put("title", title)
        put("artist", artist)
        durationMs?.takeIf { it > 0 }?.let { put("duration_ms", it) }
    }

    /**
     * Audio for the song, once the server has the whole file. Throws [JukesException] for a song
     * this source can't serve (no match, wrong version, unavailable video, ...) so the next provider
     * takes over, and [V1MissingException] when the server predates `/v1`.
     *
     * [progressive]: also accept the server's HLS stream while the file is still downloading
     * (returned with [SpotifyApi.DirectDownloadRequest.awaitFile] for the completed file).
     */
    suspend fun requestForPlayback(
        title: String,
        artist: String,
        durationSec: Int?,
        showPreparing: Boolean,
        client: HttpClient = ApiClient.httpClient,
        progressive: Boolean = false,
        videoId: String? = null,
    ): SpotifyApi.DirectDownloadRequest {
        val opt = if (progressive) "progressive=1" else ""
        // wait=10: the server holds prepare up to 10 s and answers "ready" with audio_url for a cold song,
        // so one request replaces prepare + poll (and progressive HLS) for the usual case.
        val prepareQuery = "?" + listOfNotNull(opt.ifEmpty { null }, "wait=$PREPARE_WAIT_SEC").joinToString("&")
        val started = System.nanoTime()
        fun elapsed() = (System.nanoTime() - started) / 1_000_000
        // Every artist: Bollywood credits list the composer first, while YouTube Music credits the
        // singer. The server searches with the first and accepts a match on any of them.
        // A known video id skips the server's 1.5-2 s title search and starts the download at once.
        val body = if (videoId != null) buildJsonObject { put("video_id", videoId) }
        else track(title, artist, durationSec?.let { it * 1000L })
        val deadline = System.currentTimeMillis() + PREPARE_BUDGET_MS
        if (showPreparing) { _preparing.value = title; foreground.update { it + 1 } }
        try {
            var prepares = 0
            prepare@ while (true) {
                if (System.currentTimeMillis() >= deadline) error("Backend still preparing '$title'")
                prepares++
                val prepared = try {
                    call<Prepared>(client, HttpMethod.Post, "/v1/audio/prepare$prepareQuery", body)
                } catch (e: JukesException) {
                    // 429 / 502 / 503 (pending, capacity): wait as told, then ask again.
                    if (prepares < MAX_PREPARES && (e.retryable || e.http in setOf(429, 502, 503))) {
                        waitBefore(e.retryAfterSec, deadline)
                        continue@prepare
                    }
                    throw e
                }
                wlog("prepare '$title' -> ${prepared.status} pool=${prepared.pool} video=${prepared.videoId} after ${elapsed()}ms")
                noteLoudness(prepared.videoId, prepared.loudnessLufs, prepared.loudnessPeak)
                reportPrepare(title, artist, prepared, elapsed(), videoId)
                // The server picks the best match; the app makes the final call.
                // An id we sent was already validated by the radio/Spotify match; only title searches need our check.
                // artist_relaxed: the title must still match, only the credited artist may differ.
                val expectedArtist = if (prepared.artistRelaxed) prepared.artist else artist
                check(videoId != null || AlexaBackendApi.isSameSong(prepared.title, prepared.artist, title, expectedArtist)) {
                    "Backend match '${prepared.title}' by ${prepared.artist} is not '$title'"
                }
                val foundSec = ((prepared.durationMs ?: 0L) / 1000).toInt()
                check(videoId != null || isLengthOk(foundSec, durationSec, relaxed = prepared.lengthRelaxed)) {
                    "Backend match ${prepared.videoId} is ${foundSec}s, expected ${durationSec}s"
                }
                prepared.audioUrl?.takeIf { prepared.status == "ready" }?.let {
                    if (progressive) logProgressive("'$title' file ready at prepare (${elapsed()}ms)")
                    return audio(it)
                }
                if (progressive && prepared.streamable) prepared.streamUrl?.let {
                    logProgressive("'$title' stream ready at prepare (${elapsed()}ms)")
                    return stream(it, prepared.jobId, title, started, client)
                }

                // Long-poll the job; network errors (airplane mode, a cell handover) just mean "poll
                // again". A server without long polls answers at once, so then back off 1 s, 2 s, 3 s.
                var i = 0
                suspend fun backOff() = delay(POLL_DELAYS_MS.getOrElse(i++) { 3_000L }.milliseconds)
                while (System.currentTimeMillis() < deadline) {
                    val asked = System.currentTimeMillis()
                    val job = try {
                        call<Job>(client, HttpMethod.Get, "/v1/jobs/${prepared.jobId}?wait=$LONG_POLL_SEC" + (if (progressive) "&$opt" else ""))
                            .also { noteLoudness(prepared.videoId, it.loudnessLufs, it.loudnessPeak) }
                    } catch (e: JukesException) {
                        when {
                            // The job aged out; that is not "audio deleted". Prepare again (idempotent).
                            e.http == 404 -> continue@prepare
                            e.retryable || e.http == 429 || e.http == 503 -> {
                                waitBefore(e.retryAfterSec, deadline); continue
                            }
                            else -> throw e
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: V1MissingException) {
                        throw e
                    } catch (_: Exception) {
                        backOff(); continue // offline for a moment
                    }
                    when (job.status) {
                        "ready" -> job.audioUrl?.let {
                            if (progressive) logProgressive("'$title' file ready before stream (${elapsed()}ms)")
                            return audio(it)
                        }
                        "failed" -> {
                            val err = job.error
                            // A video that can't be extracted won't be better a moment later: fall through to the next source.
                            if (err?.retryable == true && err.code !in NO_RETRY_CODES && prepares < MAX_PREPARES) {
                                delay((prepares * 1_000L).milliseconds) // 1 s, then 2 s
                                continue@prepare
                            }
                            throw JukesException(422, err?.code ?: "job_failed", false, null)
                        }
                        else -> if (progressive && job.streamable) job.streamUrl?.let {
                            logProgressive("'$title' stream ready (${elapsed()}ms)")
                            return stream(it, prepared.jobId, title, started, client)
                        }
                    }
                    if (System.currentTimeMillis() - asked < 1_000) backOff()
                }
                error("Backend still preparing '$title'")
            }
        } finally {
            if (showPreparing) {
                _preparing.update { if (it == title) null else it }
                foreground.update { it - 1 }
            }
        }
    }

    private fun audio(url: String) = SpotifyApi.DirectDownloadRequest(
        url = if (url.startsWith("/")) "$base$url" else url,
        probeRanges = true, // a finished file: Content-Length and byte ranges
    )

    /** The HLS playlist to play now; [SpotifyApi.DirectDownloadRequest.awaitFile] gives the file later. */
    private fun stream(url: String, jobId: String, title: String, started: Long, client: HttpClient) =
        SpotifyApi.DirectDownloadRequest(
            url = if (url.startsWith("/")) "$base$url" else url,
            probeRanges = false,
            awaitFile = { awaitFile(jobId, title, started, client) },
        )

    /** Long-poll [jobId] (without progressive) until the completed file is ready. */
    private suspend fun awaitFile(jobId: String, title: String, started: Long, client: HttpClient): SpotifyApi.DirectDownloadRequest {
        val deadline = System.currentTimeMillis() + PREPARE_BUDGET_MS
        var i = 0
        while (System.currentTimeMillis() < deadline) {
            val asked = System.currentTimeMillis()
            val job = try {
                call<Job>(client, HttpMethod.Get, "/v1/jobs/$jobId?wait=$LONG_POLL_SEC")
            } catch (e: JukesException) {
                if (e.retryable || e.http == 429 || e.http == 503) {
                    waitBefore(e.retryAfterSec, deadline); continue
                }
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: V1MissingException) {
                throw e
            } catch (_: Exception) {
                delay(POLL_DELAYS_MS.getOrElse(i++) { 3_000L }.milliseconds); continue
            }
            when (job.status) {
                "ready" -> job.audioUrl?.let {
                    logProgressive("'$title' file ready (${(System.nanoTime() - started) / 1_000_000}ms after request)")
                    return audio(it)
                }
                "failed", "evicted" -> throw JukesException(422, job.error?.code ?: "job_${job.status}", false, null)
            }
            if (System.currentTimeMillis() - asked < 1_000) delay(POLL_DELAYS_MS.getOrElse(i++) { 3_000L }.milliseconds)
        }
        error("Backend still preparing '$title'")
    }

    /** Timing lines for comparing progressive playback on a device (`adb logcat -s JukesApi`). */
    /** Warmup behaviour, one line per event: `adb logcat -s JukesWarmup`. */
    private fun wlog(message: String) {
        try {
            Log.println(Log.INFO, "JukesWarmup", message) // not Log.i: release R8 strips Log.i
        } catch (_: RuntimeException) {
        }
    }

    private fun logProgressive(message: String) {
        try {
            Log.d(TAG, "Progressive: $message")
        } catch (_: RuntimeException) {
            // android.util.Log is not available in JVM unit tests
        }
    }

    /** True for this backend's progressive HLS playlist URLs. */
    fun isStreamPlaylist(url: String?): Boolean = url != null && "/v1/streams/" in url && ".m3u8" in url

    // -- lyrics (GET /v1/lyrics; backend docs/LYRICS_API.md) ------------------------------------

    @Serializable
    internal data class ServerLyrics(
        val source: String = "",
        val sync: String = "none",
        @SerialName("plain_lyrics") val plainLyrics: String? = null,
        @SerialName("synced_lyrics") val syncedLyrics: String? = null,
        /** LRCLIB's YAML for LRCLIB results; carries word timings when the record has them. */
        val lyricsfile: String? = null,
        val lines: List<Line> = emptyList(),
        val upgrading: Boolean = false,
    ) {
        @Serializable
        data class Line(val text: String = "", @SerialName("start_ms") val startMs: Long = 0)
    }

    /** The server's answer: [result] null means it has none; [retryAfterMs] set means ask again then. */
    data class LyricsAnswer(val result: com.example.juke.models.LRCLibResult?, val retryAfterMs: Long? = null)

    /**
     * Lyrics from the server, which applies the trust rules and can align official subtitles.
     * Throws when the server can't answer (offline, 5xx, busy, old deployment): the caller then
     * uses its own sources.
     */
    suspend fun lyrics(
        title: String, artist: String, album: String, durationSec: Int?, videoId: String?,
        client: HttpClient = ApiClient.httpClient,
    ): LyricsAnswer {
        fun enc(v: String) = java.net.URLEncoder.encode(v, "UTF-8")
        val query = buildList {
            add("title=${enc(title)}"); add("artist=${enc(artist)}")
            if (album.isNotBlank()) add("album=${enc(album)}")
            if (durationSec != null && durationSec > 0) add("duration_ms=${durationSec * 1000L}")
            if (!videoId.isNullOrBlank()) add("video_id=${enc(videoId)}")
        }.joinToString("&")
        val found = try {
            call<ServerLyrics>(client, HttpMethod.Get, "/v1/lyrics?$query")
        } catch (e: JukesException) {
            if (e.http == 404 && e.code == "lyrics_not_found") {
                return LyricsAnswer(null, if (e.retryable) (e.retryAfterSec ?: 60) * 1000L else null)
            }
            throw e
        }
        return LyricsAnswer(found.toResult(title, artist, album, durationSec), if (found.upgrading) 60_000L else null)
    }

    internal fun ServerLyrics.toResult(title: String, artist: String, album: String, durationSec: Int?) =
        com.example.juke.models.LRCLibResult(
            id = -1, name = title, trackName = title, artistName = artist, albumName = album,
            duration = durationSec?.toDouble(), instrumental = sync == "instrumental",
            plainLyrics = plainLyrics?.takeIf { it.isNotBlank() } ?: lines.joinToString("\n") { it.text }.takeIf { it.isNotBlank() },
            syncedLyrics = when {
                sync == "none" || sync == "instrumental" -> null
                !syncedLyrics.isNullOrBlank() -> syncedLyrics
                lines.isNotEmpty() -> lines.joinToString("\n") { "[%02d:%05.2f] %s".format(java.util.Locale.US, it.startMs / 60_000, it.startMs % 60_000 / 1000.0, it.text) }
                else -> null
            },
            lyricsfile = lyricsfile.takeIf { sync != "none" },
        ).withWordSync().trusted(durationSec)

    /** Honor Retry-After (1–30 s), never past the deadline. */
    private suspend fun waitBefore(retryAfterSec: Int?, deadline: Long) {
        val ms = (retryAfterSec ?: 2).coerceIn(1, 30) * 1000L
        val left = deadline - System.currentTimeMillis()
        if (left <= 0) return
        delay(minOf(ms, left).milliseconds)
    }

    /**
     * Same tolerance as the server: within max(8 s, 7 %). 0 or unknown = can't tell, accept.
     * [relaxed] (the server flagged a longer music video): an intro may add up to 30 s, no more.
     */
    internal fun isLengthOk(foundSec: Int, expectedSec: Int?, relaxed: Boolean = false): Boolean {
        if (expectedSec == null || expectedSec <= 0 || foundSec <= 0) return true
        val gap = abs(foundSec - expectedSec)
        return gap <= maxOf(8, expectedSec * 7 / 100) || (relaxed && gap <= 30)
    }

    /**
     * Speculative: the user will probably play this soon. The server starts downloading right away;
     * a later prepare promotes it. Fire-and-forget: failures are ignored, and a 429 pauses warmups
     * for its Retry-After.
     */
    fun warmup(title: String, artist: String, durationMs: Long?, source: String? = null, resolveOnly: Boolean = false) {
        val mainArtist = artist.split(", ").first()
        // Same artist string as the tap's prepare, so the server's cached match is reused (it searches with the first artist itself).
        warm("t:${title.trim().lowercase()}|${mainArtist.trim().lowercase()}" + if (resolveOnly) ":r" else "",
            track(title, artist, durationMs), source, resolveOnly)
    }

    /**
     * Search screen: ask the server to search YouTube Music for [query] and start downloading its top
     * hits while Spotify's results are still on the way. Fire-and-forget; the tap's prepare then finds
     * the song downloading or ready. A 429 pauses warmups like [warmup].
     */
    fun searchWarm(query: String, count: Int = 2) {
        val q = query.trim()
        if (q.length < 2 || !BuildConfig.JUKE_BACKEND_V1 || !admitWarmup("s:${q.lowercase()}")) return
        warmScope.launch {
            try {
                call<JsonObject>(ApiClient.httpClient, HttpMethod.Post, "/v1/search", buildJsonObject {
                    put("query", q); put("warm", count)
                })
            } catch (e: CancellationException) {
                throw e
            } catch (e: JukesException) {
                if (e.http == 429) warmPausedUntil = System.currentTimeMillis() + (e.retryAfterSec ?: 30) * 1000L
            } catch (_: Exception) {
            }
        }
    }

    /** The query names this title (plus maybe the artist): worth a full download, not just a resolve. */
    internal fun confidentMatch(query: String, title: String): Boolean {
        fun norm(t: String) = t.lowercase().replace(Regex("""[^\p{L}\p{N}]+"""), " ").trim()
        val q = norm(query); val t = norm(title)
        return t.isNotEmpty() && (q == t || q.startsWith("$t "))
    }

    fun warmupVideo(videoId: String, source: String? = null, resolveOnly: Boolean = false) =
        warm("v:$videoId" + if (resolveOnly) ":r" else "", buildJsonObject { put("video_id", videoId) }, source, resolveOnly)

    /** Server limit is 60 warmups/min per IP; stay well under it and never warm a song twice in a row. */
    private const val WARMUPS_PER_MINUTE = 40
    private const val REWARM_AFTER_MS = 30 * 60_000L
    private val warmed = LinkedHashMap<String, Long>()
    private val recentWarmups = ArrayDeque<Long>()
    @Volatile private var warmPausedUntil = 0L

    /** Whether a warmup for [key] may be sent now; records it when it may. */
    @Synchronized
    internal fun admitWarmup(key: String, now: Long = System.currentTimeMillis(), counted: Boolean = true): Boolean {
        if (now < warmPausedUntil) return false
        warmed[key]?.let { if (now - it < REWARM_AFTER_MS) return false }
        while (recentWarmups.isNotEmpty() && now - recentWarmups.first() >= 60_000L) recentWarmups.removeFirst()
        if (counted) {  // resolve-only warmups download nothing, so they stay off the download budget
            if (recentWarmups.size >= WARMUPS_PER_MINUTE) return false
            recentWarmups.addLast(now)
        }
        warmed[key] = now
        if (warmed.size > 500) warmed.remove(warmed.keys.first())
        return true
    }

    @Synchronized
    internal fun resetWarmups() {
        warmed.clear(); recentWarmups.clear(); warmPausedUntil = 0L
    }

    /** What this app instance warmed, to join with the prepare that follows (permanent record: PostHog `warmup_prepare`). */
    internal class WarmInfo(val source: String?, val resolveOnly: Boolean, val at: Long)
    private val warmInfo = LinkedHashMap<String, WarmInfo>()
    private val warmSent = java.util.concurrent.atomic.AtomicInteger()
    private val warmSkipped = java.util.concurrent.atomic.AtomicInteger()

    @Synchronized internal fun noteWarm(key: String, info: WarmInfo) {
        warmInfo[key] = info
        if (warmInfo.size > 500) warmInfo.remove(warmInfo.keys.first())
    }

    @Synchronized private fun warmFor(key: String): WarmInfo? = warmInfo[key] ?: warmInfo["$key:r"]

    /**
     * The warm this prepare follows. A warm sent for a video id (radio, mix, the queue) is stored under
     * `v:<id>`, one sent for a title under `t:<title>|<artist>`; a prepare by id has the first, a prepare
     * by title the second, and either can follow either kind of warm.
     */
    @Synchronized internal fun warmForPrepare(title: String, artist: String, videoId: String?): WarmInfo? =
        videoId?.takeIf { it.isNotBlank() }?.let { warmFor("v:$it") }
            ?: warmFor("t:${title.trim().lowercase()}|${artist.split(", ").first().trim().lowercase()}")

    private fun reportPrepare(title: String, artist: String, prepared: Prepared, ms: Long, videoId: String?) {
        val info = warmForPrepare(title, artist, videoId ?: prepared.videoId)
        com.example.juke.analytics.AnalyticsManager.log("warmup_prepare", mapOf(
                "status" to prepared.status,
                "pool" to (prepared.pool ?: "unknown"),
                "ms_to_prepare_response" to ms,
                "warm_source" to (info?.source ?: if (info != null) "untagged" else "none"),
                "warm_mode" to (if (info == null) "none" else if (info.resolveOnly) "resolve" else "full"),
                "warm_age_s" to (info?.let { (System.currentTimeMillis() - it.at) / 1000 } ?: -1L),
                "warms_sent" to warmSent.get(),
                "warms_skipped" to warmSkipped.get(),
                // Why a failed prepare failed: the server's error code, and whether it is worth retrying.
                "error_code" to (prepared.error?.code?.takeIf { it.isNotBlank() } ?: "none"),
                "error_retryable" to (prepared.error?.retryable ?: false),
        ))
    }

    private fun warm(key: String, body: JsonObject, source: String? = null, resolveOnly: Boolean = false) {
        if (!AlexaBackendApi.isConfigured || !BuildConfig.JUKE_BACKEND_V1) return
        if (!admitWarmup(key, counted = !resolveOnly)) { warmSkipped.incrementAndGet(); wlog("warm skip ($key) src=$source: deduped or over budget"); return }
        warmSent.incrementAndGet()
        noteWarm(key, WarmInfo(source, resolveOnly, System.currentTimeMillis()))
        val query = listOfNotNull(source?.let { "source=$it" }, if (resolveOnly) "resolve_only=1" else null)
            .joinToString("&").let { if (it.isEmpty()) "" else "?$it" }
        warmScope.launch {
            val t0 = System.nanoTime()
            try {
                val r = call<Prepared>(ApiClient.httpClient, HttpMethod.Post, "/v1/warmup$query", body)
                wlog("warm sent ($key) src=$source resolveOnly=$resolveOnly -> ${r.status} video=${r.videoId} ${(System.nanoTime() - t0) / 1_000_000}ms")
                noteLoudness(r.videoId, r.loudnessLufs, r.loudnessPeak)
            } catch (e: JukesException) {
                wlog("warm failed ($key) src=$source http=${e.http} code=${e.code}")
                if (e.http == 429) {
                    warmPausedUntil = System.currentTimeMillis() + (e.retryAfterSec ?: 30).coerceIn(5, 120) * 1000L
                }
            } catch (_: Exception) {
            }
        }
    }

    /** The video id in one of this backend's audio URLs (`/v1/audio/<id>` or `/audio/?video_id=`). */
    fun videoIdOf(url: String): String? {
        if (base.isBlank() || !url.startsWith(base)) return null
        val path = url.removePrefix(base)
        return when {
            path.startsWith("/v1/audio/") -> path.removePrefix("/v1/audio/").substringBefore('?')
            path.startsWith("/audio/") || path.startsWith("/v1/streams/") ->
                Regex("""[?&]video_id=([\w-]+)""").find(path)?.groupValues?.get(1)
            else -> null
        }?.takeIf { it.isNotBlank() }
    }

    /**
     * YouTube Music radio for [videoId], seed first, in the shape the queue engine already filters,
     * dedupes and reseeds. Used when the direct YouTube Music radio fetch returns nothing.
     * Null when the backend can't answer.
     */
    suspend fun radio(videoId: String, limit: Int = 50, client: HttpClient = ApiClient.httpClient): List<RecommenderApi.YouTubeRecommendation>? {
        if (!AlexaBackendApi.isConfigured || !BuildConfig.JUKE_BACKEND_V1) return null
        // Signed-in users only: anonymous backend radio is heavy and not wanted.
        val request = identity
        if (request.token == null || _session.value != Session.CONNECTED) return null
        return try {
            val radio = call<Radio>(
                client, HttpMethod.Post, "/v1/recommendations",
                buildJsonObject { put("video_id", videoId); put("limit", limit.coerceIn(1, 100)) },
                auth = request.token
            )
            if (identity !== request) return null
            if (radio.status == "reconnect_required" || radio.status == "anonymous") stale(request)
            if (radio.status != "connected") return null
            radio.tracks.filter { it.videoId.isNotBlank() && it.title.isNotBlank() }.map {
                RecommenderApi.YouTubeRecommendation(
                    id = it.videoId,
                    title = it.title,
                    artist = it.artist,
                    duration = it.durationMs?.takeIf { ms -> ms > 0 }?.let { ms ->
                        val sec = ms / 1000
                        "%d:%02d".format(sec / 60, sec % 60)
                    }
                )
            }.takeIf { it.isNotEmpty() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is JukesException && e.invalidToken()) stale(request, revoked = true)
            Log.w(TAG, "Backend radio for $videoId failed: ${e.message}")
            null
        }
    }

    /** Radio for [videoId]: signed-in backend first when personalised, else direct YouTube Music first. */
    suspend fun fullRadio(videoId: String): List<RecommenderApi.YouTubeRecommendation> {
        val direct: suspend () -> List<RecommenderApi.YouTubeRecommendation>? =
            { RecommenderApi.fetchFullRadioQueue(videoId) }
        val backend: suspend () -> List<RecommenderApi.YouTubeRecommendation>? = { radio(videoId) }
        val order = if (personalisedRadio) "backend,direct" else "direct,backend"
        return (if (personalisedRadio) listOf(backend, direct) else listOf(direct, backend)).firstNonEmpty()
            .also { Log.d(TAG, "Radio for $videoId: order=$order tracks=${it.size}") }
    }

    internal suspend fun <T> List<suspend () -> List<T>?>.firstNonEmpty(): List<T> {
        for (source in this) source()?.takeIf { it.isNotEmpty() }?.let { return it }
        return emptyList()
    }
}
