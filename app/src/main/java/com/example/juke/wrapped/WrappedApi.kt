package com.example.juke.wrapped

import com.example.juke.account.Account
import com.example.juke.network.ApiClient
import io.ktor.client.call.body
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Loads the signed-in account's Wrapped from the Worker. Keeps the last answer for this process.
 * The Worker answers from its nightly snapshot at once; a snapshot marked stale is recounted in the background
 * (`refresh=1`), and the fresh report replaces the kept one and is offered on [fresh].
 */
internal object WrappedApi {
    sealed interface Result {
        data class Ready(val report: WrappedReport) : Result
        data class Failed(val message: String, val canRetry: Boolean) : Result
    }

    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    private const val KEEP_MS = 30 * 60_000L

    @Volatile private var last: Triple<String, Int, Pair<Long, WrappedReport>>? = null
    @Volatile private var refreshing: Pair<String, Int>? = null

    /** Outlives the story, so a recount started there still lands when it is closed. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val freshFlow = MutableSharedFlow<WrappedReport>(extraBufferCapacity = 1)
    val fresh: SharedFlow<WrappedReport> = freshFlow

    fun parse(raw: String): WrappedReport = json.decodeFromString(WrappedReport.serializer(), raw)

    suspend fun load(year: Int): Result {
        val email = Account.email.value ?: return Result.Failed("Log in from Settings to see your Wrapped.", canRetry = false)
        last?.let { (who, y, hit) ->
            if (who == email && y == year && System.currentTimeMillis() - hit.first < KEEP_MS) return Result.Ready(hit.second)
        }
        return try {
            val res = request(year, refresh = false)
            val raw = res.body<String>()
            when (res.status.value) {
                200 -> parse(raw).also { keep(email, it); if (it.stale) recount(email, year) }.let(Result::Ready)
                401 -> Result.Failed("You're logged out. Log in again from Settings.", canRetry = false)
                410 -> Result.Failed("This year's listening has expired.", canRetry = false)
                503 -> Result.Failed("Wrapped isn't switched on yet. Try again later.", canRetry = true)
                else -> Result.Failed(serverMessage(raw) ?: "Couldn't count your year right now. Try again later.", canRetry = true)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.Failed("Couldn't reach JUKES. Check your connection.", canRetry = true)
        }
    }

    private suspend fun request(year: Int, refresh: Boolean) =
        ApiClient.httpClient.get("${Account.BASE}/account/wrapped?year=$year" + if (refresh) "&refresh=1" else "") {
            with(Account) { auth() }
            // A cold count runs up to nine PostHog queries of 15 s each before the Worker answers.
            timeout { requestTimeoutMillis = 170_000; socketTimeoutMillis = 170_000 }
        }

    private fun keep(email: String, r: WrappedReport) { last = Triple(email, r.year, System.currentTimeMillis() to r) }

    /** One background recount per account and year at a time; failures keep the stale copy until the next open. */
    private fun recount(email: String, year: Int) {
        if (refreshing == email to year) return
        refreshing = email to year
        scope.launch {
            try {
                val res = request(year, refresh = true)
                if (res.status.value != 200 || Account.email.value != email) return@launch
                val r = parse(res.body<String>()).copy(stale = false)
                keep(email, r)
                freshFlow.emit(r)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            } finally {
                refreshing = null
            }
        }
    }

    private fun serverMessage(raw: String) =
        runCatching { json.parseToJsonElement(raw).jsonObject["error"]?.jsonPrimitive?.content }.getOrNull()
}
