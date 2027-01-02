package com.example.juke.activity

import com.example.juke.account.Account
import com.example.juke.network.ApiClient
import io.ktor.client.call.body
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.request.post
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Loads the signed-in account's listening from the Worker, and asks it to copy what is new from PostHog. */
internal object ActivityApi {
    sealed interface Result {
        data class Ready(val report: ActivityReport) : Result
        data class Failed(val message: String) : Result
    }

    @Serializable data class Step(val more: Boolean = false, val added: Int = 0)

    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    fun parse(raw: String): ActivityReport = json.decodeFromString(ActivityReport.serializer(), raw)

    suspend fun load(span: ActivitySpan): Result = try {
        val prev = if (span.prevFrom != null && span.prevTo != null) "&prev_from=${span.prevFrom}&prev_to=${span.prevTo}" else ""
        val res = ApiClient.httpClient.get("${Account.BASE}/account/activity?from=${span.from}&to=${span.to}$prev") { with(Account) { auth() } }
        when (res.status.value) {
            200 -> Result.Ready(parse(res.body<String>()))
            401 -> Result.Failed("You're logged out. Log in again from Settings.")
            else -> Result.Failed("Couldn't load your listening right now. Try again later.")
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        Result.Failed("Couldn't reach JUKES. Check your connection.")
    }

    /** One step of copying; null when it failed. Call again while `more` is true. */
    suspend fun sync(): Step? = try {
        val res = ApiClient.httpClient.post("${Account.BASE}/account/activity/sync") {
            with(Account) { auth() }
            // Up to two PostHog queries, each tried twice with a 15 s limit.
            timeout { requestTimeoutMillis = 65_000; socketTimeoutMillis = 65_000 }
        }
        if (res.status.value == 200) json.decodeFromString(Step.serializer(), res.body<String>()) else null
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}
