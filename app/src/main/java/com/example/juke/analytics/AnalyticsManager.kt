package com.example.juke.analytics

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.telephony.TelephonyManager
import android.util.Log
import androidx.core.content.edit
import kotlinx.coroutines.launch
import com.example.juke.BuildConfig
import com.example.juke.config.Cfg
import com.example.juke.config.Flags
import com.posthog.PersonProfiles
import com.posthog.PostHog
import com.posthog.android.PostHogAndroid
import com.posthog.android.PostHogAndroidConfig
import java.util.Date
import java.util.TimeZone
import java.util.UUID

class AnalyticsManager private constructor(context: Context) {
    private val appContext: Context = context.applicationContext

    companion object {
        private const val TAG = "AnalyticsManager"
        private const val PREFS_NAME = "analytics_prefs"
        private const val KEY_USER_ID = "user_id"
        private const val KEY_IS_NEW_USER = "is_new_user"
        private const val KEY_FIRST_INSTALL_TIME = "first_install_time"
        private const val KEY_ENABLED = "analytics_enabled"
        private const val KEY_LINKED_EMAIL = "linked_email"
        /** Set once an install has a fresh, never-identified PostHog id (older builds identified the install id, which blocks merging into an account later). */
        private const val KEY_IDENTITY_V2 = "identity_v2"
        /** Install ids this phone used before its current one, while the same person kept using it (not across a logout). */
        private const val KEY_PAST_IDS = "past_install_ids"
        /** Install ids the Worker has already accepted for the logged-in account. */
        private const val KEY_CLAIMED_IDS = "claimed_install_ids"
        private const val MAX_PAST_IDS = 10

        @SuppressLint("StaticFieldLeak")
        @Volatile
        private var instance: AnalyticsManager? = null

        @Volatile
        private var isPostHogInitialized = false

        fun initialize(context: Context) {
            getInstance(context)
        }

        fun getInstance(context: Context): AnalyticsManager {
            val appContext = context.applicationContext
            ensurePostHogInitialized(appContext)

            return instance ?: synchronized(this) {
                instance ?: AnalyticsManager(appContext).also { instance = it }
            }
        }

        fun getInstance(): AnalyticsManager {
            return instance ?: throw IllegalStateException("AnalyticsManager not initialized")
        }

        fun getIfInitialized(): AnalyticsManager? = instance

        /** Fire-and-forget from anywhere; does nothing before analytics is set up. */
        fun log(eventName: String, properties: Map<String, Any> = emptyMap()) {
            instance?.trackEvent(eventName, properties)
        }

        /** Listening stats and usage events are sent unless the listener turned this off. */
        private val consentEpoch = java.util.concurrent.atomic.AtomicInteger()

        /** Bumped each time analytics is switched off, so a listen that began before it can tell. */
        fun consentEpoch(): Int = consentEpoch.get()

        fun isEnabled(context: Context): Boolean =
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, true)

        internal suspend fun purgeListening(context: Context, owner: String) {
            com.example.juke.database.MusicDatabase.getDatabase(context.applicationContext).playEventDao().deleteOwner(owner)
        }

        /** Off stops PostHog capture and daily reports, and drops what is buffered for the next report. */
        fun setEnabled(context: Context, enabled: Boolean) {
            val app = context.applicationContext
            app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit { putBoolean(KEY_ENABLED, enabled) }
            ensurePostHogInitialized(app)
            if (enabled) PostHog.optIn() else PostHog.optOut()
            // PostHog ignores identity changes while opted out, so any login or logout in that time is applied now
            if (enabled) instance?.reconcileIdentity()
            if (!enabled) {
                consentEpoch.incrementAndGet()
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                    runCatching { com.example.juke.database.MusicDatabase.getDatabase(app).playEventDao().deleteAll() }
                }
            }
        }

        /** The anonymous id of this install, created on first use. It is what PostHog uses for anyone not logged in. */
        private fun installId(context: Context): String {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.getString(KEY_USER_ID, null)?.let { return it }
            val fresh = UUID.randomUUID().toString()
            prefs.edit {
                putString(KEY_USER_ID, fresh)
                    .putBoolean(KEY_IS_NEW_USER, true)
                    .putLong(KEY_FIRST_INSTALL_TIME, System.currentTimeMillis())
            }
            return fresh
        }

        /** PostHog alone, without starting a session: the Application does this first so crashes from any entry point (a cold-started service too) are captured. */
        fun setup(context: Context) = ensurePostHogInitialized(context.applicationContext)

        private fun ensurePostHogInitialized(context: Context) {
            if (isPostHogInitialized) return

            synchronized(this) {
                if (isPostHogInitialized) return

                val config = PostHogAndroidConfig(
                    projectToken = BuildConfig.POSTHOG_API_KEY,
                    host = BuildConfig.POSTHOG_HOST
                )
                // Uncaught exceptions go to PostHog Error tracking ($exception), sent on the next launch if the process dies first
                config.errorTrackingConfig.autoCapture = true
                config.optOut = !isEnabled(context)
                // 4.x turns surveys on by default; the app has none
                config.surveys = false
                // Flags.expose reports exposure with the applied value; the SDK's own event would report the live one
                config.sendFeatureFlagEvent = false
                // The install id is the anonymous id, so nobody is "identified" until they log in, and a login can then merge into the account
                config.getAnonymousId = { default -> runCatching { UUID.fromString(installId(context)) }.getOrDefault(default) }
                config.personProfiles = PersonProfiles.ALWAYS
                PostHogAndroid.setup(context, config)
                com.example.juke.config.listenForPostHogFlags(context)
                isPostHogInitialized = true
            }
        }
    }

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val telephonyManager =
        context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager

    /** Declared before init, which can already claim ids. */
    private val claimScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
    @Volatile private var userId: String = installId(context)
    private val isNewUser: Boolean = prefs.getBoolean(KEY_IS_NEW_USER, false)
    private var sessionStartTime: Long = 0
    private var isAppFromBackground = false

    init {
        registerBaseProperties()
        // Person fields only: the install id is the anonymous id, and identify() is kept for the login
        PostHog.setPersonProperties(
            userPropertiesToSet = mapOf(EventProperty.APP_VERSION to BuildConfig.VERSION_NAME, EventProperty.DEVICE_MODEL to Build.MODEL),
            userPropertiesToSetOnce = mapOf(EventProperty.FIRST_INSTALL_TIME to prefs.getLong(KEY_FIRST_INSTALL_TIME, System.currentTimeMillis()))
        )
        reconcileIdentity()
        claimInstallIds()
        startSession()
    }

    /** Sent with every event by the SDK, so events themselves only carry what is specific to them. Reset() clears them, so this runs again after it. */
    private fun registerBaseProperties() {
        mapOf(
            EventProperty.USER_ID to userId,
            EventProperty.DEVICE_MANUFACTURER to Build.MANUFACTURER,
            EventProperty.DEVICE_MODEL to Build.MODEL,
            EventProperty.DEVICE_NAME to Build.DEVICE,
            EventProperty.DEVICE_TYPE to if (appContext.resources.configuration.smallestScreenWidthDp >= 600) "tablet" else "phone",
            EventProperty.OS to "Android ${Build.VERSION.RELEASE}",
            EventProperty.OS_NAME to "Android",
            EventProperty.OS_VERSION to Build.VERSION.RELEASE,
            EventProperty.TIMEZONE to TimeZone.getDefault().id,
            EventProperty.APP_VERSION to BuildConfig.VERSION_NAME
        ).forEach { (k, v) -> PostHog.register(k, v) }
    }

    @Synchronized
    fun reconcileIdentity() {
        migrateIdentity()
        syncAccount(com.example.juke.account.Account.email.value)
    }

    /**
     * Older builds identified the install id on every start. PostHog then treats that person as identified, and
     * refuses to merge two identified persons, so a returning login could never join its account. Once, per
     * install, start over with a fresh anonymous id and let the next sync log the account in again.
     */
    private fun migrateIdentity() {
        if (prefs.getBoolean(KEY_IDENTITY_V2, false)) return
        if (!isEnabled(appContext)) return // PostHog ignores reset() while opted out; retried when it is turned back on
        // Same phone, same person: keep the old id, so its listening can still be claimed for the account at login.
        // Throwing it away left a year of listening unlinked on every phone that took this migration.
        keepPastId(userId)
        startFreshIdentity()
        prefs.edit {
            remove(KEY_LINKED_EMAIL)
            putBoolean(KEY_IDENTITY_V2, true)
        }
    }

    /**
     * Keeps PostHog's person in step with the login. Logging in merges this install's person into the
     * email's, so pre-login listening joins the account and every platform lands on one person. Logging
     * out starts a fresh install id, so the next person on this device is not merged into the last one.
     * Safe to call repeatedly; it acts only when the email changed since the last call.
     */
    @Synchronized
    fun syncAccount(email: String?) {
        val now = email?.trim()?.lowercase()
        val before = prefs.getString(KEY_LINKED_EMAIL, null)
        if (now == before) return
        if (!isEnabled(appContext)) return // PostHog ignores identify() and reset() while opted out; retried when it is turned back on
        try {
            if (now != null) {
                if (before != null) { forgetPastIds(); startFreshIdentity() } // switched account without logging out first
                // The install's anonymous person is not identified, so PostHog can merge it into the account's
                PostHog.identify(now, userProperties = mapOf("email" to now, EventProperty.APP_VERSION to BuildConfig.VERSION_NAME))
                PostHog.register(EventProperty.USER_ID, now)
            } else {
                forgetPastIds() // the next person on this phone must not claim them
                startFreshIdentity()
            }
            prefs.edit { if (now != null) putString(KEY_LINKED_EMAIL, now) else remove(KEY_LINKED_EMAIL) }
            claimInstallIds()
        } catch (e: Exception) {
            Log.w(TAG, "Could not sync the account to PostHog", e)
        }
    }

    private fun keepPastId(id: String) {
        val past = prefs.getStringSet(KEY_PAST_IDS, emptySet()).orEmpty()
        if (id in past || past.size >= MAX_PAST_IDS) return
        prefs.edit { putStringSet(KEY_PAST_IDS, past + id) }
    }

    private fun forgetPastIds() = prefs.edit { remove(KEY_PAST_IDS); remove(KEY_CLAIMED_IDS) }

    /**
     * While logged in, tells the Worker this phone's install ids (the current one and those kept by [keepPastId]),
     * so listening under them counts toward the account's Wrapped even where PostHog never linked them. Each id is
     * sent until the Worker accepts it once. Nothing is sent while analytics is off.
     */
    fun claimInstallIds() {
        if (prefs.getString(KEY_LINKED_EMAIL, null) == null || !isEnabled(appContext)) return
        val claimed = prefs.getStringSet(KEY_CLAIMED_IDS, emptySet()).orEmpty()
        val ids = (prefs.getStringSet(KEY_PAST_IDS, emptySet()).orEmpty() + userId).filter { it !in claimed }
        if (ids.isEmpty()) return
        claimScope.launch {
            if (com.example.juke.account.Account.claimInstalls(ids)) {
                prefs.edit { putStringSet(KEY_CLAIMED_IDS, prefs.getStringSet(KEY_CLAIMED_IDS, emptySet()).orEmpty() + ids) }
            }
        }
    }

    /** A new anonymous id for whoever uses this phone next. The SDK asks [installId] for it when it resets. */
    private fun startFreshIdentity() {
        val fresh = UUID.randomUUID().toString()
        prefs.edit { putString(KEY_USER_ID, fresh) }
        userId = fresh
        PostHog.reset()
        registerBaseProperties()
    }

    private fun networkProperties(): Map<String, Any> {
        val capabilities = connectivityManager.getNetworkCapabilities(connectivityManager.activeNetwork)
        val cellular = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ?: false
        return mapOf(
            EventProperty.NETWORK_CARRIER to if (cellular) telephonyManager?.networkOperatorName ?: "Unknown" else "N/A",
            EventProperty.NETWORK_CELLULAR to cellular,
            EventProperty.NETWORK_WIFI to (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ?: false)
        )
    }

    private fun startSession() {
        sessionStartTime = System.currentTimeMillis()
        trackEvent(
            EventType.SESSION_START,
            mapOf(
                EventProperty.FROM_BACKGROUND to isAppFromBackground,
                EventProperty.IS_NEW_USER to isNewUser
            ) + networkProperties()
        )
        if (isNewUser) prefs.edit { putBoolean(KEY_IS_NEW_USER, false) }
        isAppFromBackground = true // the next session in this process is a return from background
    }

    fun endSession() {
        val sessionLength = System.currentTimeMillis() - sessionStartTime
        trackEvent(
            EventType.SESSION_END,
            mapOf(EventProperty.SESSION_LENGTH to sessionLength, EventProperty.DURATION_SECONDS to sessionLength / 1000)
        )
        PostHog.flush()
    }

    private class Playing(val id: String, val title: String, val artist: String, val durationMs: Long, val startedAt: Long, val ids: Map<String, String>)

    @Volatile private var playing: Playing? = null

    /**
     * The song that was playing has been replaced: [completed] when it ran to its end, otherwise the listener moved on.
     * [listenedMs] is the time the player really played (pauses excluded) from PlayLog; without it the
     * time is wall-clock since the song started, capped at its length, so a long pause makes it an upper bound.
     */
    fun songTransition(completed: Boolean, listenedMs: Long? = null) {
        val p = playing ?: return
        playing = null
        val listened = listenedMs
            ?: (System.currentTimeMillis() - p.startedAt).coerceAtLeast(0).let { if (p.durationMs > 0) minOf(it, p.durationMs) else it }
        trackEvent(
            if (completed) EventType.SONG_COMPLETED else EventType.SONG_SKIPPED,
            p.ids + mapOf(
                EventProperty.SONG_ID to p.id,
                EventProperty.SONG_TITLE to p.title,
                EventProperty.SONG_ARTIST to p.artist,
                EventProperty.SONG_DURATION to p.durationMs,
                EventProperty.LISTENED_MS to listened,
                EventProperty.COMPLETION_PERCENTAGE to if (p.durationMs > 0) (listened * 100 / p.durationMs).toInt() else 0,
                EventProperty.IN_JAM to com.example.juke.jam.JamSession.state.value.active
            )
        )
    }

    fun trackSongPlayed(
        songId: String,
        songTitle: String,
        songArtist: String,
        songDuration: Long,
        positionInQueue: Int = 0,
        isStream: Boolean = false,
        trackUuid: String? = null,
        spotifyId: String? = null,
        ytVideoId: String? = null,
        source: String? = null
    ) {
        // song_id stays "Title - Artist" so old charts keep working; the real ids let plays be joined to tracks.
        val ids = listOfNotNull(
            trackUuid?.let { EventProperty.TRACK_UUID to it },
            spotifyId?.let { EventProperty.SPOTIFY_ID to it },
            ytVideoId?.let { EventProperty.YT_VIDEO_ID to it },
            source?.let { EventProperty.SOURCE to it }
        ).toMap()
        playing = Playing(songId, songTitle, songArtist, songDuration, System.currentTimeMillis(), ids)
        trackEvent(
            EventType.SONG_PLAYED,
            ids + mapOf(
                EventProperty.SONG_ID to songId,
                EventProperty.SONG_TITLE to songTitle,
                EventProperty.SONG_ARTIST to songArtist,
                EventProperty.SONG_DURATION to songDuration,
                EventProperty.POSITION_IN_QUEUE to positionInQueue,
                EventProperty.IS_STREAM to isStream,
                EventProperty.IN_JAM to com.example.juke.jam.JamSession.state.value.active
            )
        )
    }

    fun trackSearchQuery(searchTerm: String) {
        trackEvent(EventType.SEARCH_QUERY, mapOf(EventProperty.SEARCH_TERM to searchTerm))
    }

    fun trackAppOpened() = trackEvent(EventType.APP_OPENED, emptyMap())

    fun trackAppClosed() {
        trackEvent(EventType.APP_CLOSED, emptyMap())
        PostHog.flush()
    }

    /**
     * The SDK keeps its own on-disk queue, batches uploads and retries when offline, so events go straight to it
     * with their real time and their real types (numbers stay numbers, so they can be summed and averaged).
     */
    /** The anonymous per-install id (also the PostHog person), so a report can be matched to its events. */
    fun installId(): String = userId

    fun track(eventName: String, properties: Map<String, Any> = emptyMap()) = trackEvent(eventName, properties)

    private val logCounter = object : LogGate.Counter {
        override var day: String
            get() = prefs.getString("log_day", "") ?: ""
            set(v) = prefs.edit { putString("log_day", v) }
        override var count: Int
            get() = prefs.getInt("log_count", 0)
            set(v) = prefs.edit { putInt("log_count", v) }
        override var capSent: Boolean
            get() = prefs.getBoolean("log_cap_sent", false)
            set(v) = prefs.edit { putBoolean("log_cap_sent", v) }
    }

    /** Logging rules from config (frozen per process); the daily counter lives in prefs. */
    private fun logGate() = LogGate(
        Flags[Cfg.logRules], Flags[Cfg.logDailyCap], Flags[Cfg.logDebug], userId, logCounter,
        today = { java.time.LocalDate.now().toString() },
    )

    /** For Power Tools: is this device in the 24 h full-logging window. */
    fun debugLoggingActive(): Boolean = logGate().debugActive

    private fun trackEvent(eventName: String, properties: Map<String, Any>) {
        try {
            val v = logGate().check(eventName, properties)
            if (v.capHit) PostHog.capture(event = "log_cap_hit", properties = mapOf("cap" to Flags[Cfg.logDailyCap]), timestamp = Date())
            if (!v.send) return
            PostHog.capture(event = eventName, properties = v.props, timestamp = Date())
        } catch (e: Exception) {
            Log.w(TAG, "Could not record $eventName", e)
        }
    }
}
