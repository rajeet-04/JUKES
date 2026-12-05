package com.example.juke.wrapped

import com.example.juke.account.Account
import com.example.juke.network.ApiClient
import io.ktor.client.call.body
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Loads the signed-in account's Wrapped from the Worker. Keeps the last answer for this process. */
internal object WrappedApi {
    sealed interface Result {
        data class Ready(val report: WrappedReport) : Result
        data class Failed(val message: String, val canRetry: Boolean) : Result
    }

    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    private const val KEEP_MS = 30 * 60_000L

    @Volatile private var last: Triple<String, Int, Pair<Long, WrappedReport>>? = null

    fun parse(raw: String): WrappedReport = json.decodeFromString(WrappedReport.serializer(), raw)

    suspend fun load(year: Int): Result {
        val email = Account.email.value ?: return Result.Failed("Log in from Settings to see your Wrapped.", canRetry = false)
        last?.let { (who, y, hit) ->
            if (who == email && y == year && System.currentTimeMillis() - hit.first < KEEP_MS) return Result.Ready(hit.second)
        }
        return try {
            val res = ApiClient.httpClient.get("${Account.BASE}/account/wrapped?year=$year") {
                with(Account) { auth() }
                // A cold count runs up to nine PostHog queries of 15 s each before the Worker answers.
                timeout { requestTimeoutMillis = 170_000; socketTimeoutMillis = 170_000 }
            }
            val raw = res.body<String>()
            when (res.status.value) {
                200 -> parse(raw).also { last = Triple(email, year, System.currentTimeMillis() to it) }.let(Result::Ready)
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

    private fun serverMessage(raw: String) =
        runCatching { json.parseToJsonElement(raw).jsonObject["error"]?.jsonPrimitive?.content }.getOrNull()
}
