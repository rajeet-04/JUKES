package com.example.juke.network

import com.example.juke.BuildConfig
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class JukesApiTest {
    private val base = BuildConfig.JUKE_BACKEND_URL.trimEnd('/')
    private val requests = mutableListOf<HttpRequestData>()

    private fun client(vararg replies: MockRequestHandleScope.(HttpRequestData) -> HttpResponseData): HttpClient {
        var i = 0
        return HttpClient(MockEngine { request ->
            requests += request
            replies.getOrElse(i++) { error("unexpected request ${request.url}") }(this, request)
        })
    }

    private fun json(status: HttpStatusCode, body: String, vararg headers: Pair<String, String>):
            MockRequestHandleScope.(HttpRequestData) -> HttpResponseData = {
        respond(body, status, headersOf(HttpHeaders.ContentType to listOf("application/json"),
            *headers.map { it.first to listOf(it.second) }.toTypedArray()))
    }

    private fun prepared(status: String, title: String = "Tum Hi Ho", artist: String = "Arijit Singh", durationMs: Int = 262000) =
        json(HttpStatusCode.fromValue(if (status == "ready") 200 else 202), """
            {"video_id":"fsiPzT50ZiM","title":"$title","artists":["$artist"],"artist":"$artist",
             "duration_ms":$durationMs,"job_id":"j1","status":"$status","pool":"requested",
             ${if (status == "ready") "\"audio_url\":\"$base/v1/audio/fsiPzT50ZiM\"," else ""}
             "personalization_status":"anonymous"}""")

    private fun job(status: String, extra: String = "") = json(HttpStatusCode.OK,
        """{"job_id":"j1","video_id":"fsiPzT50ZiM","status":"$status","pool":"requested"$extra}""")

    private val ready = job("ready", ""","audio_url":"$base/v1/audio/fsiPzT50ZiM"""")

    private fun error(status: Int, code: String, retryable: Boolean = false, vararg headers: Pair<String, String>) =
        json(HttpStatusCode.fromValue(status), """{"error":{"code":"$code","message":"x","retryable":$retryable}}""", *headers)

    private suspend fun play(client: HttpClient, title: String = "Tum Hi Ho", artist: String = "Arijit Singh", sec: Int? = 262) =
        JukesApi.requestForPlayback(title, artist, sec, showPreparing = true, client = client)

    @Test
    fun readyOnPrepare_playsAudioUrlWithRanges() = runTest {
        val request = play(client(prepared("ready")), artist = "Arijit Singh, Mithoon")
        assertEquals("$base/v1/audio/fsiPzT50ZiM", request.url)
        assertTrue(request.probeRanges)
        val body = (requests.single().body as TextContent).text
        // Every artist (the server searches with the first); seconds sent as milliseconds.
        assertTrue(body, "\"artist\":\"Arijit Singh, Mithoon\"" in body && "\"duration_ms\":262000" in body)
        assertEquals("$base/v1/audio/prepare?wait=10", requests.single().url.toString())
        assertNull(JukesApi.preparing.value)
    }

    @Test
    fun loudness_isReportedWithThePeakOnlyWhenTheServerMeasuredIt() = runTest {
        val seen = mutableListOf<Triple<String, Float, Float?>>()
        JukesApi.onLoudness = { id, lufs, peak -> seen += Triple(id, lufs, peak) }
        try {
            play(client(prepared("queued"),
                job("ready", ""","audio_url":"$base/v1/audio/fsiPzT50ZiM","loudness_lufs":-7.5,"loudness_source":"youtube"""")))
            play(client(prepared("queued"),
                job("ready", ""","audio_url":"$base/v1/audio/fsiPzT50ZiM","loudness_lufs":-11.2,"loudness_peak":-0.4,"loudness_source":"measured"""")))
        } finally {
            JukesApi.onLoudness = null
        }
        assertEquals(listOf(Triple("fsiPzT50ZiM", -7.5f, null), Triple("fsiPzT50ZiM", -11.2f, -0.4f)), seen)
    }

    @Test
    fun refreshLoudness_asksInChunksOf100AndReportsWhatTheServerMeasured() = runTest {
        val seen = mutableListOf<Triple<String, Float, Float?>>()
        JukesApi.onLoudness = { id, lufs, peak -> seen += Triple(id, lufs, peak) }
        val ids = (0 until 150).map { "v%010d".format(it) } + "not a video id"
        try {
            val found = JukesApi.refreshLoudness(ids, client(
                json(HttpStatusCode.OK, """{"loudness":{"v0000000001":{"lufs":-12.5,"peak":-3.1}}}"""),
                json(HttpStatusCode.OK, """{"loudness":{}}""")))
            assertEquals(1, found)
        } finally {
            JukesApi.onLoudness = null
        }
        assertEquals(listOf(Triple("v0000000001", -12.5f, -3.1f)), seen)
        assertEquals(listOf(100, 50), requests.map { it.url.parameters["ids"]!!.split(",").size })
        assertTrue(requests.all { it.url.encodedPath == "/v1/loudness" })
    }

    @Test
    fun audioSource_namesTheBackendVideoOrNoneForOtherSources() {
        val seen = mutableListOf<Pair<String, String?>>()
        JukesApi.onAudioSource = { media, video -> seen += media to video }
        try {
            JukesApi.noteAudioSource("m1", "$base/v1/audio/fsiPzT50ZiM")
            JukesApi.noteAudioSource("m2", "https://other.example/file.mp3")
        } finally {
            JukesApi.onAudioSource = null
        }
        assertEquals(listOf("m1" to "fsiPzT50ZiM", "m2" to null), seen)
    }

    private val streamUrl = "$base/v1/streams/s1/index.m3u8?video_id=fsiPzT50ZiM"
    private val streaming = job("downloading", ""","streamable":true,"stream_url":"$streamUrl","stream_id":"s1"""")

    @Test
    fun streamablePrepare_returnsPlaylistAndVideoIdWithoutWaitingForFile() = runTest {
        val response = json(HttpStatusCode.Accepted, """
            {"video_id":"fsiPzT50ZiM","title":"Song","artist":"Artist","duration_ms":180000,
             "job_id":"j1","status":"downloading","streamable":true,"stream_url":"$streamUrl"}""")
        val request = JukesApi.requestForPlayback(
            "Song", "Artist", 180, showPreparing = true, client = client(response), progressive = true
        )
        assertEquals(streamUrl, request.url)
        assertEquals("fsiPzT50ZiM", JukesApi.videoIdOf(request.url))
        assertEquals(1, requests.size)
        assertTrue(request.awaitFile != null)
    }

    @Test
    fun progressive_playsStreamWhileDownloading_thenDownloadsCompletedFile() = runTest {
        val request = JukesApi.requestForPlayback(
            "Tum Hi Ho", "Arijit Singh", 262, showPreparing = true,
            client = client(prepared("queued"), streaming, job("downloading"), ready), progressive = true
        )
        assertEquals(streamUrl, request.url)
        assertTrue(!request.probeRanges)
        assertTrue(JukesApi.isStreamPlaylist(request.url))
        assertEquals("$base/v1/audio/prepare?progressive=1&wait=10", requests[0].url.toString())
        assertEquals("$base/v1/jobs/j1?wait=10&progressive=1", requests[1].url.toString())

        // The background download waits for the completed file with a normal (non-progressive) poll.
        val file = request.awaitFile!!.invoke()
        assertEquals("$base/v1/audio/fsiPzT50ZiM", file.url)
        assertTrue(file.probeRanges)
        assertEquals("$base/v1/jobs/j1?wait=10", requests.last().url.toString())
    }

    @Test
    fun progressive_readyFileStillWins() = runTest {
        val request = JukesApi.requestForPlayback(
            "Tum Hi Ho", "Arijit Singh", 262, showPreparing = true, client = client(prepared("ready")), progressive = true
        )
        assertEquals("$base/v1/audio/fsiPzT50ZiM", request.url)
        assertNull(request.awaitFile)
    }

    @Test
    fun withoutProgressive_streamIsIgnoredAndJobPolledToReady() = runTest {
        val request = play(client(prepared("queued"), streaming, ready))
        assertEquals("$base/v1/audio/fsiPzT50ZiM", request.url)
        assertNull(request.awaitFile)
        assertTrue(requests.none { "progressive" in it.url.toString() })
    }

    @Test
    fun queued_pollsJobUntilReady() = runTest {
        val request = play(client(prepared("queued"), job("downloading"), job("downloading"), ready))
        assertEquals("$base/v1/audio/fsiPzT50ZiM", request.url)
        assertEquals("$base/v1/jobs/j1?wait=10", requests.last().url.toString())
        // Polls at once; a server that answers instantly (no long poll) gets the 1 s, 2 s backoff.
        assertEquals(1_000L + 2_000L, currentTime)
    }

    @Test
    fun wrongSong_isRejectedBeforePolling() = runTest {
        try {
            play(client(prepared("queued", title = "Pal Pal", artist = "Afusic")), title = "Wishes", artist = "Hasan Raheem")
            fail("expected a mismatch")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("Pal Pal"))
        }
        assertEquals(1, requests.size)
        assertNull(JukesApi.preparing.value)
    }

    @Test
    fun wrongLength_isRejected() = runTest {
        try {
            play(client(prepared("ready", durationMs = 330000)))
            fail("expected a length mismatch")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("330s"))
        }
    }

    @Test
    fun rateLimited_honoursRetryAfterThenRetries() = runTest {
        val request = play(client(error(429, "rate_limited", true, HttpHeaders.RetryAfter to "7"), prepared("ready")))
        assertEquals("$base/v1/audio/fsiPzT50ZiM", request.url)
        assertEquals(7_000L, currentTime)
    }

    @Test
    fun pendingAndCapacity_areRetriedNotFailed() = runTest {
        play(client(error(503, "pending", true, HttpHeaders.RetryAfter to "2"), error(503, "cache_capacity", true), prepared("ready")))
        assertEquals(3, requests.size)
    }

    @Test
    fun unknownJob_preparesAgain() = runTest {
        play(client(prepared("queued"), error(404, "job_not_found"), prepared("ready")))
        assertEquals("$base/v1/audio/prepare?wait=10", requests.last().url.toString())
    }

    @Test
    fun networkErrorWhilePolling_keepsPolling() = runTest {
        play(client(prepared("queued"), { throw IOException("airplane mode") }, { throw IOException("no route") }, ready))
        assertEquals(4, requests.size)
    }

    @Test
    fun retryableJobFailure_preparesAgain_terminalOneFallsThrough() = runTest {
        play(client(prepared("queued"), job("failed", ""","error":{"code":"extraction_timeout","retryable":true}"""), prepared("ready")))
        requests.clear()
        try {
            play(client(prepared("queued"), job("failed", ""","error":{"code":"video_unavailable","retryable":false}""")))
            fail("expected a terminal failure")
        } catch (e: JukesApi.JukesException) {
            assertEquals("video_unavailable", e.code)
        }
    }

    @Test
    fun extractionFailure_isNotRePrepared_evenWhenMarkedRetryable() = runTest {
        try {
            play(client(prepared("queued"), job("failed", ""","error":{"code":"extraction_failed","retryable":true}""")))
            fail("expected a terminal failure")
        } catch (e: JukesApi.JukesException) {
            assertEquals("extraction_failed", e.code)
            assertEquals(2, requests.size) // one prepare, one poll
        }
    }

    @Test
    fun noMatch_isTerminal() = runTest {
        try {
            play(client(error(404, "no_match")))
            fail("expected no_match")
        } catch (e: JukesApi.JukesException) {
            assertEquals(404, e.http)
            assertEquals("no_match", e.code)
        }
        assertEquals(1, requests.size)
    }

    @Test
    fun serverWithoutV1_isReportedAsMissing() = runTest {
        for (reply in listOf(
            json(HttpStatusCode.NotFound, """{"error":{"code":"not_found","message":"not found","retryable":false}}"""),
            { _: HttpRequestData -> respond("<html>Page not found</html>", HttpStatusCode.NotFound) },
        )) {
            try {
                play(client(reply))
                fail("expected V1MissingException")
            } catch (_: JukesApi.V1MissingException) {
            }
        }
    }

    @Test
    fun videoIdOf_readsBackendAudioUrls() {
        assertEquals("fsiPzT50ZiM", JukesApi.videoIdOf("$base/v1/audio/fsiPzT50ZiM"))
        assertEquals("ab_c-1", JukesApi.videoIdOf("$base/audio/?video_id=ab_c-1&wait=1"))
        assertNull(JukesApi.videoIdOf("https://example.com/v1/audio/fsiPzT50ZiM"))
        assertNull(JukesApi.videoIdOf("/data/user/0/music/x.mp3"))
    }

    @Test
    fun lengthTolerance_matchesServer() {
        assertTrue(JukesApi.isLengthOk(270, 262))   // within 8 s
        assertTrue(!JukesApi.isLengthOk(281, 262))  // 7 % of 262 s = 18 s
        assertTrue(JukesApi.isLengthOk(640, 600))   // 7 % of 600 s = 42 s
        assertTrue(JukesApi.isLengthOk(0, 262))     // unknown
    }

    @Test
    fun resolveOnlyWarmupsStayOffTheDownloadBudgetAndConfidenceNeedsTheTitle() {
        JukesApi.resetWarmups()
        for (i in 1..30) assertTrue(JukesApi.admitWarmup("r$i:r", 1_000L + i, counted = false))
        assertTrue(JukesApi.admitWarmup("download", 2_000L))                // budget untouched
        assertTrue(JukesApi.confidentMatch("Goray Goray Gaal omar mukhtar", "Goray Goray Gaal"))
        assertTrue(JukesApi.confidentMatch("believer", "Believer"))
        assertTrue(!JukesApi.confidentMatch("gora gora", "Gora Gora Gaal")) // query is only part of the title
        JukesApi.resetWarmups()
    }

    @Test
    fun warmups_areDedupedAndRateLimited() {
        JukesApi.resetWarmups()
        val t0 = 1_000_000L
        assertTrue(JukesApi.admitWarmup("a", t0))
        assertTrue(!JukesApi.admitWarmup("a", t0 + 1_000))            // same song again: skipped
        for (i in 1 until 40) assertTrue(JukesApi.admitWarmup("s$i", t0 + i))
        assertTrue(!JukesApi.admitWarmup("over", t0 + 30_000))        // 40 per minute
        assertTrue(JukesApi.admitWarmup("later", t0 + 61_000))        // window moved on
        assertTrue(JukesApi.admitWarmup("a", t0 + 31 * 60_000L))      // re-warm after 30 min
        JukesApi.resetWarmups()
    }

    @Test
    fun prepareFindsItsWarmByVideoIdOrByTitle() {
        JukesApi.noteWarm("v:warmById11", JukesApi.WarmInfo("queue", resolveOnly = false, at = 1L))
        JukesApi.noteWarm("v:resolveOnly1:r", JukesApi.WarmInfo("mix", resolveOnly = true, at = 2L))
        JukesApi.noteWarm("t:some title|some artist", JukesApi.WarmInfo("playlist", resolveOnly = false, at = 3L))

        // A prepare by id follows a warm sent for that id (radio, mix, the queue), full or resolve-only.
        assertEquals("queue", JukesApi.warmForPrepare("Whatever", "Anyone", "warmById11")?.source)
        assertEquals("mix", JukesApi.warmForPrepare("Whatever", "Anyone", "resolveOnly1")?.source)
        // A prepare by title follows a warm sent for the title; only the first credited artist counts.
        assertEquals("playlist", JukesApi.warmForPrepare("Some Title", "Some Artist, Other", null)?.source)
        // The id wins over the title when both were warmed.
        assertEquals("queue", JukesApi.warmForPrepare("Some Title", "Some Artist", "warmById11")?.source)
        // Nothing warmed: no match, so the event says "none".
        assertNull(JukesApi.warmForPrepare("Unwarmed", "Nobody", "neverWarmed1"))
        assertNull(JukesApi.warmForPrepare("Unwarmed", "Nobody", ""))
    }
}
