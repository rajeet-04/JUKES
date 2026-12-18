package com.example.juke.report

import android.content.Context
import androidx.core.content.edit
import com.example.juke.BuildConfig
import com.example.juke.analytics.AnalyticsManager
import com.example.juke.network.ApiClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** An answer to a request or bug report this install filed. Only this install can fetch it. */
@Serializable
data class SupportReply(val id: String, val question: String? = null, val reply: String, val replied_at: Long)

/**
 * Replies written for this install's requests. They are fetched on app open, and only if this install has filed a
 * request (or has not been checked once yet, for requests filed before replies existed).
 */
object SupportReplies {
    private const val PREFS = "support_replies"
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class Reply(val replies: List<SupportReply> = emptyList())

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Called when a request or report was filed: its reply, if any, is worth fetching from now on. */
    fun markAsked(c: Context) = prefs(c).edit { putBoolean("asked", true) }

    /** A reply counts as seen by its id and edit time, so an edited answer shows again. */
    fun key(r: SupportReply) = "${r.id}:${r.replied_at}"

    fun unseen(all: List<SupportReply>, seen: Set<String>) = all.filter { key(it) !in seen }

    fun markSeen(c: Context, replies: List<SupportReply>) {
        val p = prefs(c)
        p.edit { putStringSet("seen", (p.getStringSet("seen", emptySet()).orEmpty() + replies.map(::key))) }
    }

    /** New replies for this install, oldest first; empty when offline, nothing was filed, or nothing is new. */
    suspend fun fetchUnseen(c: Context): List<SupportReply> {
        val p = prefs(c)
        val checkedOnce = p.getBoolean("checked_once", false)
        if (!p.getBoolean("asked", false) && checkedOnce) return emptyList()
        return try {
            val res = ApiClient.httpClient.get("${BuildConfig.SHARE_BASE_URL.trimEnd('/')}/report/replies") {
                header("X-App-Secret", BuildConfig.SPOTIFY_TOKEN_KEY)
                header("X-Install-Id", AnalyticsManager.getInstance(c).installId())
            }
            if (!res.status.isSuccess()) return emptyList()
            val all = json.decodeFromString<Reply>(res.bodyAsText()).replies
            p.edit { putBoolean("checked_once", true) }
            unseen(all, p.getStringSet("seen", emptySet()).orEmpty()).sortedBy { it.replied_at }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }
}
