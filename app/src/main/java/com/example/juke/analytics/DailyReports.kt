package com.example.juke.analytics

import com.example.juke.account.Account
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.launch
import java.util.UUID

/** Wires the uploader to PostHog's /batch endpoint, the account email and the install id. */
object DailyReports {
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

    /** The account email when logged in, so every platform reports under one person; else the install id. */
    fun distinctId(context: android.content.Context): String =
        Account.email.value?.trim()?.lowercase()
            ?: AnalyticsManager.getInstance(context).installId()

    /** One id per install that outlives login and logout, so a report's uuid is the same on every retry. */
    private fun deviceId(context: android.content.Context): String {
        val prefs = context.applicationContext.getSharedPreferences("analytics_prefs", android.content.Context.MODE_PRIVATE)
        return prefs.getString("device_id", null) ?: UUID.randomUUID().toString().also {
            check(prefs.edit().putString("device_id", it).commit()) { "Could not save the report device ID" }
        }
    }

    /** A 4xx other than 408 (timeout) and 429 (slow down) will not get better by retrying the same body. */
    internal fun isPermanent(status: Int) = status in 400..499 && status != 408 && status != 429

    /**
     * Fire and forget; safe to call on every app open. A run that fails for a reason that may pass (offline, a server
     * error) is tried again after 20 s and after 90 s while the process lives, and a run that still fails is reported
     * once a day as `daily_report_failed` with its reason, so a stuck upload explains itself.
     */
    fun uploadPending(context: android.content.Context) {
        val app = context.applicationContext
        scope.launch {
            var attempt = 0
            while (true) {
                // Per run, so two app opens in a row never read each other's outcome.
                val failure = java.util.concurrent.atomic.AtomicReference<String?>(null)
                val permanent = java.util.concurrent.atomic.AtomicBoolean(false)
                runCatching {
                    DailyReportUploader(
                        dao = com.example.juke.database.MusicDatabase.getDatabase(app).playEventDao(),
                        pending = PrefsPendingBatches(app),
                        distinctId = { distinctId(app) },
                        deviceId = { deviceId(app) },
                        enabled = { AnalyticsManager.isEnabled(app) },
                        lock = Account.listeningUploadLock,
                        consentEpoch = AnalyticsManager::consentEpoch,
                        apiKey = { com.example.juke.BuildConfig.POSTHOG_API_KEY },
                        rejected = { permanent.get() },
                        send = { body ->
                            val url = com.example.juke.BuildConfig.POSTHOG_HOST.trimEnd('/') + "/batch/"
                            try {
                                val status = com.example.juke.network.ApiClient.httpClient.post(url) {
                                    contentType(ContentType.Application.Json)
                                    setBody(body.toString())
                                }.status
                                if (!status.isSuccess()) { failure.set("http ${status.value}"); permanent.set(isPermanent(status.value)) }
                                status.isSuccess()
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                failure.set(e.javaClass.simpleName)
                                false
                            }
                        }
                    ).uploadPending().let { if (it > 0) diag(app).edit().putLong("last_sent", System.currentTimeMillis()).apply() }
                }.onFailure { failure.set("error ${it.javaClass.simpleName}: ${it.message?.take(80)}") } // swallowed before: a failing prefs write or database read left no trace
                val reason = failure.get() ?: return@launch
                if (!permanent.get() && attempt < RETRY_DELAYS_MS.size) {
                    kotlinx.coroutines.delay(RETRY_DELAYS_MS[attempt++])
                    continue
                }
                reportFailure(app, reason, attempt + 1)
                return@launch
            }
        }
    }

    private fun diag(context: android.content.Context) =
        context.applicationContext.getSharedPreferences("daily_report_diag", android.content.Context.MODE_PRIVATE)

    /** When a finished day was last accepted by PostHog, or 0. It can take minutes to show up in queries. */
    internal fun lastSent(context: android.content.Context): Long = diag(context).getLong("last_sent", 0)

    private val RETRY_DELAYS_MS = longArrayOf(20_000, 90_000)

    /** At most one event a day, with no listening data: the reason, the attempts and how many days are waiting. */
    private suspend fun reportFailure(app: android.content.Context, reason: String, attempts: Int) {
        val prefs = diag(app)
        val today = java.time.LocalDate.now().toString()
        if (prefs.getString("last_day", null) == today) return
        prefs.edit().putString("last_day", today).apply()
        val waiting = runCatching { com.example.juke.database.MusicDatabase.getDatabase(app).playEventDao().dates().size }.getOrDefault(-1)
        AnalyticsManager.getInstance(app).track("daily_report_failed", mapOf("reason" to reason, "attempts" to attempts, "days_waiting" to waiting))
    }
}

/** Keeps the frozen batches across restarts, so a retry after a crash still repeats the same report. */
class PrefsPendingBatches(context: android.content.Context) : PendingBatches {
    private val prefs = context.applicationContext.getSharedPreferences("daily_report_pending", android.content.Context.MODE_PRIVATE)
    override fun get(key: String): List<Long>? = prefs.getString(key, null)?.split(',')?.mapNotNull { it.toLongOrNull() }
    override fun put(key: String, ids: List<Long>) {
        check(prefs.edit().putString(key, ids.joinToString(",")).commit()) { "Could not save the pending report" }
    }
    override fun remove(key: String) { prefs.edit().remove(key).apply() }
}
