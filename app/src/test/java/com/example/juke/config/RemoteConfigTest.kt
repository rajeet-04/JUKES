package com.example.juke.config

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.io.File
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RemoteConfigTest {
    @get:Rule val tmp = TemporaryFolder()
    private val now = Instant.parse("2026-12-06T12:00:00Z")
    private val good = """{"v":1,"id":"x","screen":"home","sections":[{"id":"a","type":"auto","source":"radio_page:0"}]}"""
    private val sent = mutableListOf<Pair<String, String?>>()

    private fun client(status: Int, body: String, vararg h: Pair<String, String>) = HttpClient(MockEngine { req ->
        sent += req.url.toString() to req.headers[HttpHeaders.IfNoneMatch]
        respond(body, HttpStatusCode.fromValue(status), headersOf(*h.map { it.first to listOf(it.second) }.toTypedArray()))
    })

    private fun cache() = LayoutCache(File(tmp.root, "ui"))
    private suspend fun fetch(c: HttpClient, cache: LayoutCache = cache()) = RemoteConfig.fetch(c, "https://w.test", cache, "x", 36, now)

    @Test fun `a valid 200 is cached with its etag`() = runBlocking {
        val cache = cache()
        assertEquals(FetchOutcome.Updated, fetch(client(200, good, HttpHeaders.ETag to "\"abc\""), cache))
        assertEquals("https://w.test/ui/layout/x", sent.single().first)
        assertEquals(CachedLayout(good, "\"abc\"").text, cache.read("x")!!.text)
        assertEquals("\"abc\"", cache.read("x")!!.etag)
    }

    @Test fun `the cached etag is sent and a 304 keeps the cache`() = runBlocking {
        val cache = cache(); cache.write("x", good, "\"abc\"")
        assertEquals(FetchOutcome.NotModified, fetch(client(304, ""), cache))
        assertEquals("\"abc\"", sent.single().second)
        assertEquals(good, cache.read("x")!!.text)
    }

    @Test fun `a 404 or server error keeps the cache and reports a fetch failure`() = runBlocking {
        val cache = cache(); cache.write("x", good, "\"old\"")
        assertEquals(FetchOutcome.Failed("layout_fetch", "HTTP 404"), fetch(client(404, "{}"), cache))
        assertEquals(FetchOutcome.Failed("layout_fetch", "HTTP 500"), fetch(client(500, ""), cache))
        assertEquals("\"old\"", cache.read("x")!!.etag)
    }

    @Test fun `a network error is a fetch failure, not a crash`() = runBlocking {
        val boom = HttpClient(MockEngine { throw java.io.IOException("offline") })
        val out = fetch(boom) as FetchOutcome.Failed
        assertEquals("layout_fetch", out.kind)
        assertNull(cache().read("x"))
    }

    @Test fun `an invalid document is not cached`() = runBlocking {
        val cache = cache(); cache.write("x", good, "\"old\"")
        val out = fetch(client(200, """{"sections":[{"id":"a","type":"nope","source":"radio_page:0"}]}""", HttpHeaders.ETag to "\"new\""), cache)
        assertEquals("layout_invalid", (out as FetchOutcome.Failed).kind)
        assertEquals("\"old\"", cache.read("x")!!.etag)
    }

    @Test fun `over 64 KiB is rejected by header and by size`() = runBlocking {
        val big = good.dropLast(2) + "," + "\"pad\":\"" + "x".repeat(70_000) + "\"}"
        val byHeader = fetch(client(200, big, HttpHeaders.ContentLength to big.length.toString()))
        assertEquals("layout_invalid", (byHeader as FetchOutcome.Failed).kind)
        val byBytes = fetch(client(200, big)) as FetchOutcome.Failed
        assertEquals("layout_invalid", byBytes.kind)
        assertNull(cache().read("x"))
    }

    @Test fun `a document that leaves no section for this app is rejected`() = runBlocking {
        val future = """{"sections":[{"id":"a","type":"auto","source":"radio_page:0","min_app":99}]}"""
        assertTrue(fetch(client(200, future)) is FetchOutcome.Failed)
    }

    @Test fun `no leftover temp files after a write`() {
        val c = cache(); c.write("x", good, "\"e\""); c.write("x", good, "\"f\"")
        assertEquals(listOf("home-x.etag", "home-x.json"), File(tmp.root, "ui").list()!!.sorted())
    }
}

class ChooseLayoutTest {
    @get:Rule val tmp = TemporaryFolder()
    private val now = Instant.parse("2026-12-06T12:00:00Z")
    private val doc = """{"v":1,"id":"rf","screen":"home","sections":[{"id":"only","type":"auto","source":"radio_page:0"}]}"""
    private fun cache(text: String? = doc) = LayoutCache(File(tmp.root, "ui")).also { c -> text?.let { c.write("rf", it, "\"e1\"") } }
    private fun choose(variant: String = "rf", on: Boolean = true, cache: LayoutCache = cache()) = chooseLayout(variant, on, cache, 36, now)

    @Test fun `a cached layout is applied`() {
        val a = choose()
        assertEquals("rf", a.layoutId); assertEquals("rf", a.variant); assertEquals("\"e1\"", a.etag)
        assertEquals(listOf("only"), a.layout.sections.map { it.id })
    }

    @Test fun `the default variant is the compiled default`() {
        val a = choose("default")
        assertEquals("default", a.layoutId); assertEquals(10, a.layout.sections.size)
    }

    @Test fun `analytics off is the compiled default even with a cache`() {
        val a = choose(on = false)
        assertEquals("default", a.layoutId); assertEquals("rf", a.variant)
    }

    @Test fun `no cache falls back and remembers the variant`() {
        val a = choose(cache = cache(null))
        assertEquals("default", a.layoutId); assertEquals("rf", a.variant)
    }

    @Test fun `an unusable cache falls back and reports why`() {
        val a = choose(cache = cache("""{"sections":[]}"""))
        assertEquals("default", a.layoutId); assertEquals("layout_invalid", a.issues.last().kind)
    }
}
