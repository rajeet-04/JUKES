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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** An answer to a request or bug report this install filed. Only this install can fetch it. */
@Serializable
data class SupportReply(val id: String, val question: String? = null, val reply: String, val replied_at: Long)

/** A request or report this phone sent, kept so the Answers tab can show it while it waits. */
@Serializable
data class SentRequest(val id: String, val question: String, val at: Long)

/** One line of the Answers tab: a question, and its answer once there is one. */
data class HelpEntry(val id: String, val question: String?, val reply: String?, val at: Long)

/**
 * Requests this phone sent and the answers written for them. Answers are fetched on app open and when the Help sheet
 * opens, only if this install has filed a request (or has not been checked once yet, for requests filed before replies
 * existed), and are kept on the phone so they can be read again after the server forgets them.
 */
object SupportReplies {
    private const val PREFS = "support_replies"
    private const val SERVER_KEEPS_MS = 30L * 86400 * 1000
    private val json = Json { ignoreUnknownKeys = true }

    private val _unseenCount = MutableStateFlow(0)
    /** Answers not yet looked at in the Answers tab; the dot on Home's lightbulb. */
    val unseenCount: StateFlow<Int> = _unseenCount

    @Serializable
    private data class Reply(val replies: List<SupportReply> = emptyList())

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** A reply counts as seen by its id and edit time, so an edited answer shows again. */
    fun key(r: SupportReply) = "${r.id}:${r.replied_at}"

    fun unseen(all: List<SupportReply>, seen: Set<String>) = all.filter { key(it) !in seen }

    /** Newest first; a reply with the same id (an edited answer) replaces the older copy. Keeps the latest 50. */
    fun merge(old: List<SupportReply>, fresh: List<SupportReply>): List<SupportReply> =
        (old.filter { o -> fresh.none { it.id == o.id } } + fresh).sortedByDescending { it.replied_at }.take(50)

    /** Answers, then questions still waiting (newer than the server's 30 days), newest first. */
    fun entries(sent: List<SentRequest>, replies: List<SupportReply>, now: Long): List<HelpEntry> {
        val answered = replies.map { HelpEntry(it.id, it.question, it.reply, it.replied_at) }
        val waiting = sent.filter { s -> replies.none { it.id == s.id } && now - s.at < SERVER_KEEPS_MS }
            .map { HelpEntry(it.id, it.question, null, it.at) }
        return (answered + waiting).sortedByDescending { it.at }
    }

    fun stored(c: Context): List<SupportReply> = runCatching {
        json.decodeFromString<List<SupportReply>>(prefs(c).getString("stored", null) ?: "[]")
    }.getOrDefault(emptyList())

    fun sent(c: Context): List<SentRequest> = runCatching {
        json.decodeFromString<List<SentRequest>>(prefs(c).getString("sent", null) ?: "[]")
    }.getOrDefault(emptyList())

    fun entries(c: Context): List<HelpEntry> = entries(sent(c), stored(c), System.currentTimeMillis())

    private fun seen(c: Context) = prefs(c).getStringSet("seen", emptySet()).orEmpty()

    /** Answers on the phone that the Answers tab has not shown yet. */
    fun unseenReplies(c: Context): List<SupportReply> = unseen(stored(c), seen(c))

    /** Recounts what is new from what is on the phone; cheap, no network. */
    fun load(c: Context) { _unseenCount.value = unseen(stored(c), seen(c)).size }

    /** Called when a request or report was filed ([id] from the Worker, null if it didn't send one). */
    fun addSent(c: Context, id: String?, question: String) {
        prefs(c).edit {
            putBoolean("asked", true)
            if (id != null) putString("sent", json.encodeToString((sent(c) + SentRequest(id, question.take(300), System.currentTimeMillis())).takeLast(20)))
        }
    }

    /** The Answers tab was looked at: nothing is new any more. */
    fun markAllSeen(c: Context) {
        prefs(c).edit { putStringSet("seen", seen(c) + stored(c).map(::key)) }
        load(c)
    }

    /** Fetches this install's answers, keeps them on the phone and updates [unseenCount]. Offline or nothing filed: no change. */
    suspend fun refresh(c: Context) {
        val p = prefs(c)
        val checkedOnce = p.getBoolean("checked_once", false)
        if (!p.getBoolean("asked", false) && checkedOnce) return
        try {
            val res = ApiClient.httpClient.get("${BuildConfig.SHARE_BASE_URL.trimEnd('/')}/report/replies") {
                header("X-App-Secret", BuildConfig.SPOTIFY_TOKEN_KEY)
                header("X-Install-Id", AnalyticsManager.getInstance(c).installId())
            }
            if (!res.status.isSuccess()) return
            val all = json.decodeFromString<Reply>(res.bodyAsText()).replies
            p.edit {
                putBoolean("checked_once", true)
                if (all.isNotEmpty()) putString("stored", json.encodeToString(merge(stored(c), all)))
            }
            load(c)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }
}
