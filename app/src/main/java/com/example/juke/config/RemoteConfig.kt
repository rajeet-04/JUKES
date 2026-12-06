package com.example.juke.config

import com.example.juke.home.layout.HomeLayoutParser
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.io.readByteArray
import java.io.File
import java.time.Instant

/** A layout document as fetched: the raw text (re-parsed at use, so `start`/`end` follow the clock) and its ETag. */
class CachedLayout(val text: String, val etag: String?)

/** One file per layout id under [dir], written atomically so a reader never sees half a document. */
class LayoutCache(private val dir: File) {
    private fun body(id: String) = File(dir, "home-$id.json")
    private fun etag(id: String) = File(dir, "home-$id.etag")

    fun read(id: String): CachedLayout? {
        val text = runCatching { body(id).readText() }.getOrNull() ?: return null
        return CachedLayout(text, runCatching { etag(id).readText().trim() }.getOrNull()?.takeIf { it.isNotEmpty() })
    }

    fun write(id: String, text: String, etag: String?) {
        dir.mkdirs()
        replace(body(id), text)
        if (etag != null) replace(etag(id), etag) else etag(id).delete()
    }

    private fun replace(target: File, text: String) {
        val tmp = File(dir, target.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(target)) { target.delete(); check(tmp.renameTo(target)) { "rename failed" } }
    }
}

sealed interface FetchOutcome {
    object Updated : FetchOutcome
    object NotModified : FetchOutcome
    /** [kind] is a `ui_error` kind: layout_invalid (it arrived but cannot be used) or layout_fetch (it did not arrive). */
    data class Failed(val kind: String, val detail: String) : FetchOutcome
}

object RemoteConfig {
    private const val FETCH_TIMEOUT_MS = 10_000L

    /**
     * GET {base}/ui/layout/{id} with the cached ETag. A 200 is kept only if it is within 64 KiB, parses and leaves at
     * least one section that works on [app]. Anything else leaves the cache as it was.
     */
    suspend fun fetch(client: HttpClient, base: String, cache: LayoutCache, id: String, app: Int, now: Instant): FetchOutcome = try {
        withTimeout(FETCH_TIMEOUT_MS) {
            client.prepareGet("$base/ui/layout/$id") {
                cache.read(id)?.etag?.let { header(HttpHeaders.IfNoneMatch, it) }
            }.execute { res ->
                when {
                    res.status == HttpStatusCode.NotModified -> FetchOutcome.NotModified
                    res.status != HttpStatusCode.OK -> FetchOutcome.Failed("layout_fetch", "HTTP ${res.status.value}")
                    (res.headers[HttpHeaders.ContentLength]?.toLongOrNull() ?: 0) > HomeLayoutParser.MAX_BYTES ->
                        FetchOutcome.Failed("layout_invalid", "larger than 64 KiB")
                    else -> {
                        val bytes = res.bodyAsChannel().readRemaining(HomeLayoutParser.MAX_BYTES + 1L).readByteArray()
                        val parsed = if (bytes.size > HomeLayoutParser.MAX_BYTES) null else HomeLayoutParser.parse(String(bytes, Charsets.UTF_8), app, now)
                        if (parsed?.layout == null) {
                            FetchOutcome.Failed("layout_invalid", parsed?.issues?.lastOrNull()?.detail ?: "larger than 64 KiB")
                        } else {
                            cache.write(id, String(bytes, Charsets.UTF_8), res.headers[HttpHeaders.ETag])
                            FetchOutcome.Updated
                        }
                    }
                }
            }
        }
    } catch (e: CancellationException) {
        if (e is kotlinx.coroutines.TimeoutCancellationException) FetchOutcome.Failed("layout_fetch", "timeout") else throw e
    } catch (e: Exception) {
        FetchOutcome.Failed("layout_fetch", (e.message ?: e::class.java.simpleName).take(100))
    }
}
