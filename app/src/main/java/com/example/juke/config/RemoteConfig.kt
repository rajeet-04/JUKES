package com.example.juke.config

import com.example.juke.home.layout.DEFAULT_LAYOUT
import com.example.juke.home.layout.HomeLayout
import com.example.juke.home.layout.HomeLayoutParser
import com.example.juke.home.layout.LayoutIssue
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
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

/** The layout Home renders this process: [variant] is what the flag said, [layoutId] what is actually on screen (`default` when it fell back). */
class AppliedLayout(val variant: String, val layoutId: String, val layout: HomeLayout, val etag: String?, val issues: List<LayoutIssue>) {
    val key get() = LayoutGuard.key(layoutId, etag)
}

/**
 * Picks the layout for [variant]: the compiled default for `default`, when analytics is off, or when the cache has
 * nothing usable; otherwise the cached document, parsed against this app and clock.
 */
fun chooseLayout(variant: String, analyticsOn: Boolean, cache: LayoutCache, app: Int, now: Instant, isBad: (String) -> Boolean = { false }): AppliedLayout {
    val fallback = { issues: List<LayoutIssue> -> AppliedLayout(variant, "default", DEFAULT_LAYOUT, null, issues) }
    if (!analyticsOn || variant == "default") return fallback(emptyList())
    val cached = cache.read(variant) ?: return fallback(emptyList())
    if (isBad(LayoutGuard.key(variant, cached.etag))) return fallback(emptyList())
    val parsed = HomeLayoutParser.parse(cached.text, app, now)
    val layout = parsed.layout ?: return fallback(parsed.issues)
    return AppliedLayout(variant, variant, layout, cached.etag, parsed.issues)
}

object RemoteConfig {
    private const val FETCH_TIMEOUT_MS = 10_000L

    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
    @Volatile private var applied: AppliedLayout? = null
    private var guard: LayoutGuard? = null

    private fun cache(context: android.content.Context) = LayoutCache(File(context.applicationContext.filesDir, "ui"))

    /**
     * The layout for this process. Chosen on the first call (cold start) and kept; [refresh] re-reads the cache for the
     * same variant, so new content shows on pull-to-refresh but the variant never changes mid-process. Reads a file:
     * call it off the main thread.
     */
    @Synchronized
    fun appliedLayout(context: android.content.Context, refresh: Boolean = false): AppliedLayout {
        applied?.takeUnless { refresh }?.let { return it }
        val guard = guard ?: LayoutGuard(SharedPrefsGuardStore(context)).also { guard = it }
        // Runs on Home's first load, well before CrashReporter.sendPending (1.5 s after the first frame, after a network call) can delete a crash file
        val crashed = if (applied == null) guard.recoverFromCrash { com.example.juke.report.CrashReporter.crashedSince(context, it) } else null
        val variant = applied?.variant ?: Flags[Cfg.homeLayout]
        val on = com.example.juke.analytics.AnalyticsManager.isEnabled(context)
        val choice = chooseLayout(variant, on, cache(context), com.example.juke.BuildConfig.VERSION_CODE, Instant.now(), guard::isBad)
        if (choice.layoutId != "default") guard.begin(choice.key)
        val result = if (crashed == null) choice else AppliedLayout(choice.variant, choice.layoutId, choice.layout, choice.etag,
            choice.issues + LayoutIssue("crash_loop", null, crashed.take(100)))
        applied = result
        return result
    }

    /** Home has been up for a few seconds with this layout: it did not crash the app. */
    fun layoutRendered() { guard?.rendered() }

    /**
     * After PostHog answers: fetch the layouts the next cold start (and this process's refresh) will want, so they are
     * cached by then. Nothing is fetched while analytics is off: opted-out installs run on the compiled default.
     */
    fun prefetch(context: android.content.Context) {
        if (!com.example.juke.analytics.AnalyticsManager.isEnabled(context)) return
        val ids = setOf(Flags.next(Cfg.homeLayout), Flags[Cfg.homeLayout]) - "default"
        val cache = cache(context)
        scope.launch {
            for (id in ids) {
                val out = fetch(com.example.juke.network.ApiClient.httpClient, com.example.juke.account.Account.BASE, cache, id, com.example.juke.BuildConfig.VERSION_CODE, Instant.now())
                if (out is FetchOutcome.Failed) com.example.juke.home.layout.HomeTelemetry.uiError(out.kind, null, id, null, out.detail)
            }
        }
    }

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
