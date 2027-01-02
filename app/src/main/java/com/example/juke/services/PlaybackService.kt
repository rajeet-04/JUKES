package com.example.juke.services

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaController
import androidx.media3.session.MediaLibraryService
import androidx.room.withTransaction
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import com.example.juke.R
import com.example.juke.account.Account
import com.example.juke.analytics.AnalyticsManager
import com.example.juke.analytics.EventProperty
import com.example.juke.analytics.EventType
import com.example.juke.database.MusicDatabase
import com.example.juke.database.toEntity
import com.example.juke.database.toTrack
import com.example.juke.jam.JamControls
import com.example.juke.jam.JamSession
import com.example.juke.models.SpotdownSong
import com.example.juke.models.Track
import com.example.juke.models.mergeCompletedStream
import com.example.juke.network.SpotifyApi
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.time.Duration.Companion.milliseconds

/**
 * Media Playback Service using Media3 (ExoPlayer) with Android Auto support.
 */
/** Songs already retried once after an HTTP 429 (a second 429 is left alone, no retry loops). */
private val retriedAfter429: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())

@UnstableApi
class PlaybackService : MediaLibraryService() {

    private val tag = "PlaybackService"

    companion object {
        /** Audio prefs that decide whether offloaded (battery saver) playback can engage. */
        private val OFFLOAD_KEYS = setOf(
            "battery_saver_playback", "skip_silence_enabled", "booster_enabled", "normalization_enabled",
            "even_out_enabled"
        )
        private const val CUSTOM_COMMAND_TOGGLE_FAVORITE_ACTION_ID =
            "CUSTOM_COMMAND_TOGGLE_FAVORITE"
        private const val CUSTOM_COMMAND_DOWNLOAD_TRACK_ACTION_ID =
            "CUSTOM_COMMAND_DOWNLOAD_TRACK"

        /**
         * Resolve artwork for a track into MediaMetadata.
         *
         * Use artwork URIs for both remote and local images so queue operations do not clone large
         * embedded byte arrays for every MediaItem. The session bitmap loader can resolve the URI
         * lazily when artwork is actually needed for the active item/notification.
         */
        /**
         * The backend's progressive stream is an HLS EVENT playlist, which Media3 treats as live: it
         * would start near the newest segment and nudge the playback speed to hold a live offset.
         * Pin it to start at 0:00 (target offset is clamped to the window) at normal speed.
         */
        internal fun applyStreamHints(builder: MediaItem.Builder, uri: String?): MediaItem.Builder {
            if (!com.example.juke.network.JukesApi.isStreamPlaylist(uri)) return builder
            return builder
                .setMimeType(androidx.media3.common.MimeTypes.APPLICATION_M3U8)
                .setLiveConfiguration(
                    MediaItem.LiveConfiguration.Builder()
                        .setTargetOffsetMs(24 * 60 * 60 * 1000L)
                        .setMinPlaybackSpeed(1f)
                        .setMaxPlaybackSpeed(1f)
                        .build()
                )
        }

        internal fun applyArtwork(metadataBuilder: MediaMetadata.Builder, thumbnailUri: String?) {
            thumbnailUri?.takeIf { it.isNotEmpty() }?.let { uriString ->
                try {
                    val artworkUri = when {
                        uriString.startsWith("http", ignoreCase = true) -> uriString.toUri()
                        uriString.startsWith("file://", ignoreCase = true) -> uriString.toUri()
                        uriString.startsWith("content://", ignoreCase = true) -> uriString.toUri()
                        else -> {
                            val file = java.io.File(uriString)
                            if (file.exists() && file.canRead() && file.length() > 0) {
                                file.toUri()
                            } else {
                                null
                            }
                        }
                    }

                    artworkUri?.let(metadataBuilder::setArtworkUri)
                } catch (_: Exception) {
                    // Silently ignore artwork errors — notification will just show no art
                }
            }
        }
    }

    /**
     * Singleton that owns the ExoPlayer stream cache for the process lifetime.
     * Removed 'private' so PlaybackManager can trigger explicit cleanup rules.
     */
    @UnstableApi
    object StreamCacheManager { // <-- Removed 'private' modifier
        private const val MAX_CACHE_BYTES = 256L * 1024 * 1024 // 256 MB

        @Volatile
        private var cache: SimpleCache? = null

        fun getCache(context: Context): SimpleCache {
            return cache ?: synchronized(this) {
                cache ?: run {
                    val cacheDir = java.io.File(context.cacheDir, "stream_cache")
                    val evictor = LeastRecentlyUsedCacheEvictor(MAX_CACHE_BYTES)
                    val databaseProvider =
                        androidx.media3.database.StandaloneDatabaseProvider(context)
                    SimpleCache(cacheDir, evictor, databaseProvider).also { cache = it }
                }
            }
        }

        // Add this to clear everything (e.g. queue replacement)
        fun clearAllCache() {
            synchronized(this) {
                cache?.let { c ->
                    c.keys.toList().forEach { key ->
                        c.removeResource(key)
                    }
                }
            }
        }

        // Add this to clear specific tracks
        fun removeTrackCache(uri: String?) {
            if (uri == null) return
            synchronized(this) {
                cache?.removeResource(uri)
            }
        }

        fun release() {
            synchronized(this) {
                cache?.release()
                cache = null
            }
        }
    }

    private var mediaSession: MediaLibrarySession? = null
    private lateinit var player: ExoPlayer

    /**
     * What the session (notification, lock screen, Bluetooth, car) talks to. In a Jam this phone's own player holds
     * just the song that is playing, so on its own it would say there is no next or previous song; this wrapper says
     * there is whenever the room has more than one, and passes those two commands to the room.
     */
    private val jamAwarePlayer: JamAwarePlayer by lazy { JamAwarePlayer(player) }

    private class JamAwarePlayer(wrapped: Player) : androidx.media3.common.ForwardingPlayer(wrapped) {
        private val listeners = java.util.concurrent.CopyOnWriteArraySet<Player.Listener>()

        fun roomHasQueue(): Boolean = JamSession.state.value.let { it.active && it.status == JamSession.Status.CONNECTED && it.queue.size > 1 }

        override fun addListener(listener: Player.Listener) { listeners += listener; super.addListener(listener) }
        override fun removeListener(listener: Player.Listener) { listeners -= listener; super.removeListener(listener) }

        override fun getAvailableCommands(): Player.Commands {
            val base = super.getAvailableCommands()
            if (!roomHasQueue()) return base
            return base.buildUpon().addAll(
                COMMAND_SEEK_TO_NEXT, COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                COMMAND_SEEK_TO_PREVIOUS, COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM
            ).build()
        }

        override fun isCommandAvailable(command: Int): Boolean = availableCommands.contains(command)
        override fun hasNextMediaItem(): Boolean = roomHasQueue() || super.hasNextMediaItem()
        override fun hasPreviousMediaItem(): Boolean = roomHasQueue() || super.hasPreviousMediaItem()

        override fun seekToNext() { if (!JamControls.next()) super.seekToNext() }
        override fun seekToNextMediaItem() { if (!JamControls.next()) super.seekToNextMediaItem() }
        override fun seekToPrevious() { if (!JamControls.previous()) super.seekToPrevious() }
        override fun seekToPreviousMediaItem() { if (!JamControls.previous()) super.seekToPreviousMediaItem() }

        /** The room gained or lost its queue: tell the session so the notification shows or hides Next and Previous. */
        fun commandsMayHaveChanged() {
            val commands = availableCommands
            listeners.forEach { it.onAvailableCommandsChanged(commands) }
        }
    }
    private lateinit var database: MusicDatabase
    private val musicService by lazy { MusicService(applicationContext) }
    private val queueManager by lazy { QueueManager.getInstance(applicationContext) }
    val audioEffectController: AudioEffectController by lazy { AudioEffectController.get(this) }

    // For Stream Mode cleanup and progress tracking
    private var previousTrackId: String? = null

    // Track which songs have reached 50% during this playback session
    private val tracksPlayCountedThisSession = mutableSetOf<String>()
    private val EARLY_SKIP_MS = 30_000L
    private var currentPlayingTrackId: String? = null
    private val progressHandler = Handler(Looper.getMainLooper())
    private val progressRunnable = object : Runnable {
        override fun run() {
            if (::player.isInitialized && player.isPlaying) {
                queueManager.checkPreFetch(player.currentPosition, player.duration)
                // Check if current track has reached 50% of total duration
                this@PlaybackService.checkPlayCountThreshold()
                progressHandler.postDelayed(this, nextProgressCheckDelay())
            }
        }
    }

    /**
     * Sleep until the next position that matters (50% play-count mark, 15 s pre-fetch window)
     * instead of waking every second; capped so a missed event is never more than 10 s late.
     */
    private fun nextProgressCheckDelay(): Long {
        val duration = player.duration
        val position = player.currentPosition
        if (duration <= 0) return 1_000L
        val events = buildList {
            if (currentPlayingTrackId !in tracksPlayCountedThisSession) add(duration / 2 - position)
            add(duration - 15_000L - position)
        }.filter { it > 0 }
        val speed = player.playbackParameters.speed.coerceAtLeast(0.25f)
        val untilNext = ((events.minOrNull() ?: 10_000L) / speed).toLong()
        return untilNext.coerceIn(1_000L, 10_000L)
    }

    // Preference listener for skip silence 
    private val audioSettingsListener =
        android.content.SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
            if (key == "skip_silence_enabled") {
                val isEnabled = prefs.getBoolean("skip_silence_enabled", false)
                // Edge-only skipping (own processor); ExoPlayer's skipSilenceEnabled would cut mid-song gaps.
                audioEffectController.edgeSilence.enabled = isEnabled
                Log.d(tag, "Skip silence (edges) enabled: $isEnabled")
            }
            if (key in OFFLOAD_KEYS) applyOffloadPreference(prefs)
        }

    /**
     * Battery saver: hand compressed audio to the phone's audio DSP (offload) so the CPU can sleep
     * between large buffers. Offloaded audio bypasses our PCM processors, so it only engages while
     * skip-silence, boost and stable volume are all off; Media3 falls back to normal playback
     * whenever the device or format can't offload.
     */
    @OptIn(UnstableApi::class)
    private fun applyOffloadPreference(prefs: android.content.SharedPreferences) {
        if (!::player.isInitialized) return
        // "offload_unusable" is set by abandonOffload() once offloaded playback failed on this device.
        val allowed = !prefs.getBoolean("offload_unusable", false) &&
            prefs.getBoolean("battery_saver_playback", false) &&
            !prefs.getBoolean("skip_silence_enabled", false) &&
            !prefs.getBoolean("booster_enabled", false) &&
            !prefs.getBoolean("normalization_enabled", false) &&
            !prefs.getBoolean("even_out_enabled", false)
        val offload = TrackSelectionParameters.AudioOffloadPreferences.Builder()
            .setAudioOffloadMode(
                if (allowed) TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED
                else TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED
            )
            .setIsGaplessSupportRequired(false)
            .setIsSpeedChangeSupportRequired(true)
            .build()
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setAudioOffloadPreferences(offload)
            .build()
        Log.d(tag, "Audio offload ${if (allowed) "enabled" else "disabled"}")
    }

    /**
     * Offload support as Media3 reports it, minus devices whose own answers disagree. Media3 1.11 asks
     * AudioManager.getDirectPlaybackSupport on Android 13+; an iQOO I2220 (Android 16) says "supported"
     * there while isOffloadedPlaybackSupported says no (vivo keeps offload off for third-party apps),
     * and the offloaded track then plays nothing. Offload only when both agree.
     */
    @OptIn(UnstableApi::class)
    private val offloadSupportProvider = object : DefaultAudioSink.AudioOffloadSupportProvider {
        private val default by lazy {
            androidx.media3.exoplayer.audio.DefaultAudioOffloadSupportProvider(this@PlaybackService)
        }

        override fun getAudioOffloadSupport(
            format: androidx.media3.common.Format,
            audioAttributes: AudioAttributes
        ): androidx.media3.exoplayer.audio.AudioOffloadSupport {
            val support = default.getAudioOffloadSupport(format, audioAttributes)
            if (!support.isFormatSupported || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return support
            val platformAgrees = runCatching {
                val encoding = androidx.media3.common.MimeTypes.getEncoding(format.sampleMimeType!!, format.codecs)
                AudioManager.isOffloadedPlaybackSupported(
                    androidx.media3.common.util.Util.getAudioFormat(
                        format.sampleRate,
                        androidx.media3.common.util.Util.getAudioTrackChannelConfig(format),
                        encoding
                    ),
                    audioAttributes.platformAudioAttributes
                )
            }.getOrDefault(false)
            return if (platformAgrees) support
            else androidx.media3.exoplayer.audio.AudioOffloadSupport.DEFAULT_UNSUPPORTED
        }
    }

    // Offload safety net for any device that passes the check above and still doesn't play: an offloaded
    // track that is "playing" without the position moving (or that ends in a player error) switches this
    // device back to the normal PCM sink for good. It cannot catch a DSP that consumes audio silently.
    private var offloadedTrack = false
    private var offloadCheckFromMs = 0L
    private val offloadWatchdog = Runnable {
        if (offloadedTrack && player.isPlaying && player.currentPosition - offloadCheckFromMs < 500) {
            abandonOffload("no progress in 4 s")
        }
    }

    private fun armOffloadWatchdog() {
        mainHandler.removeCallbacks(offloadWatchdog)
        if (offloadedTrack && player.isPlaying) {
            offloadCheckFromMs = player.currentPosition
            mainHandler.postDelayed(offloadWatchdog, 4_000)
        }
    }

    private fun abandonOffload(why: String) {
        Log.w(tag, "Offloaded playback failed ($why); switching to the normal audio sink")
        com.example.juke.report.Breadcrumbs.add("offload_abandoned")
        offloadedTrack = false
        mainHandler.removeCallbacks(offloadWatchdog)
        val prefs = getSharedPreferences("audio_effects_prefs", MODE_PRIVATE)
        prefs.edit { putBoolean("offload_unusable", true) }
        applyOffloadPreference(prefs)
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
    }

    private lateinit var audioManager: AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingPlayAfterManualTrackChangeFromIndex: Int? = null

    private fun rememberManualTrackChangeRequest(@Player.Command playerCommand: Int) {
        pendingPlayAfterManualTrackChangeFromIndex =
            if (willTrackChangeForCommand(playerCommand)) {
                player.currentMediaItemIndex.takeIf { it != C.INDEX_UNSET }
            } else {
                null
            }
    }

    private fun willTrackChangeForCommand(@Player.Command playerCommand: Int): Boolean {
        return when (playerCommand) {
            Player.COMMAND_SEEK_TO_NEXT,
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> player.hasNextMediaItem()

            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> player.hasPreviousMediaItem()

            Player.COMMAND_SEEK_TO_PREVIOUS -> {
                player.hasPreviousMediaItem() && (
                    (player.isCurrentMediaItemLive && !player.isCurrentMediaItemSeekable) ||
                        player.currentPosition <= player.maxSeekToPreviousPosition
                    )
            }

            else -> false
        }
    }

    private fun maybeStartPlaybackAfterManualTrackChange() {
        val previousIndex = pendingPlayAfterManualTrackChangeFromIndex ?: return
        pendingPlayAfterManualTrackChangeFromIndex = null

        if (player.currentMediaItemIndex != previousIndex) {
            player.play()
            Log.d(tag, "Started playback after manual next/previous track change")
        }
    }

    // Calls: ExoPlayer owns audio focus (handleAudioFocus = true). A call takes transient focus, so
    // playback pauses and resumes by itself - no READ_PHONE_STATE needed. Focus can come back
    // briefly while the call is connecting; AudioManager.mode (no permission) tells us a call is
    // still live, so we hold the resume until the mode returns to normal.
    private fun inCall() = audioManager.mode == AudioManager.MODE_IN_CALL ||
        audioManager.mode == AudioManager.MODE_IN_COMMUNICATION ||
        audioManager.mode == AudioManager.MODE_RINGTONE

    private val resumeAfterCall = object : Runnable {
        override fun run() {
            if (inCall()) mainHandler.postDelayed(this, 1_500)
            else {
                player.play()
                Log.d(tag, "Call ended - resumed")
            }
        }
    }

    private val callGuard = object : Player.Listener {
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS && inCall()) {
                player.pause()
                mainHandler.removeCallbacks(resumeAfterCall)
                mainHandler.postDelayed(resumeAfterCall, 500)
                Log.d(tag, "Focus returned during a call - held")
            }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private fun showResumeHint() {
        if (!androidx.core.app.NotificationManagerCompat.from(this).areNotificationsEnabled()) return
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, com.example.juke.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(this, "media_playback")
            .setSmallIcon(androidx.media3.session.R.drawable.media3_notification_small_icon)
            .setContentTitle("Tap to resume playback")
            .setContentText("Android needs JUKE open to restart the music")
            .setContentIntent(open).setAutoCancel(true).build()
        try { androidx.core.app.NotificationManagerCompat.from(this).notify(2, n) } catch (_: SecurityException) {}
    }

    /** Fulfil startForegroundService immediately, before asynchronous queue restoration. */
    private fun promoteForMediaButton(): Boolean {
        val notification = getSystemService(NotificationManager::class.java).activeNotifications
            .firstOrNull { it.id == 1 }?.notification
            ?: NotificationCompat.Builder(this, "media_playback")
                .setSmallIcon(androidx.media3.session.R.drawable.media3_notification_small_icon)
                .setContentTitle(getString(R.string.app_name))
                .setSilent(true)
                .build()
        return try {
            ServiceCompat.startForeground(this, 1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            true
        } catch (e: Exception) {
            Log.w(tag, "Media button foreground promotion refused: ${e.message}")
            false
        }
    }

    /** Drop the temporary foreground notification if the media command never starts playback. */
    private val foregroundGuard = Runnable {
        val starting = ::player.isInitialized && player.playWhenReady &&
            (player.playbackState == Player.STATE_BUFFERING || player.playbackState == Player.STATE_READY)
        if (starting) return@Runnable
        val empty = !::player.isInitialized || player.mediaItemCount == 0
        Log.w(tag, "Media button didn't start playback; leaving the foreground (empty=$empty)")
        ServiceCompat.stopForeground(this, if (empty) ServiceCompat.STOP_FOREGROUND_REMOVE else ServiceCompat.STOP_FOREGROUND_DETACH)
        if (empty) stopSelf()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        com.example.juke.report.Breadcrumbs.add("service start ${intent?.action?.substringAfterLast('.') ?: "-"}")
        // Fix: Check if app is in background before attempting anything that might require foreground
        // This prevents ForegroundServiceStartNotAllowedException on Android 12+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                val currentState =
                    androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.currentState
                val isAppInForeground =
                    currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
                if (!isAppInForeground) {
                    Log.w(
                        tag,
                        "App is in background, suppressing initial startForeground to avoid crash"
                    )
                }
            } catch (e: Exception) {
                Log.w(tag, "Failed to check app lifecycle state: ${e.message}")
            }
        }

        // We DO NOT startForeground here with a placeholder anymore.
        // We let MediaLibraryService (Media3) handle notification and foreground promotion
        // when playback actually starts or a notification is explicitly requested by the session.
        // Play from the notification (or a headset) after a long pause arrives through
        // startForegroundService, often into a freshly restarted process. Media3 only goes
        // foreground once the player really plays; if it doesn't (resumption found nothing, a Jam
        // took the command, the stream failed), the system killed the app a few seconds later.
        if (intent?.action == Intent.ACTION_MEDIA_BUTTON) {
            if (promoteForMediaButton()) {
                mainHandler.removeCallbacks(foregroundGuard)
                // Resumption loads the saved queue asynchronously; do not stop it mid-restore.
                mainHandler.postDelayed(foregroundGuard, 20_000)
            }
        }

        return try {
            super.onStartCommand(intent, flags, startId)
        } catch (e: Exception) {
            Log.e(tag, "Error in super.onStartCommand: ${e.message}", e)
            START_STICKY
        }
    }

    /**
     * Helper function to create validated MediaItem with artwork checking
     */
    private fun createValidatedMediaItem(t: Track): MediaItem? {
        val track = t.withStreamPath(filesDir)
        if (track.localUri == null) return null

        // Check if it's a remote URL (http/https)
        val isRemote = track.localUri.startsWith("http", ignoreCase = true)

        // Only validate file existence if it's a local path
        if (!isRemote) {
            try {
                val uri = track.localUri.toUri()
                val file = java.io.File(uri.path ?: "")
                if (!file.exists() || !file.canRead() || file.length() <= 0) {
                    // Start of workaround for content:// URIs
                    if (!track.localUri.startsWith("content://")) {
                        return null
                    }
                }
            } catch (e: Exception) {
                Log.w(tag, "Error validating local file: ${e.message}")
            }
        }

        val metadataBuilder = MediaMetadata.Builder()
            .setTitle(track.title)
            .setArtist(track.artist)
            // Lets normalization treat an album played in order as one (album gain).
            .setExtras(track.albumSpotifyId?.let { android.os.Bundle().apply { putString(BoostAudioProcessor.EXTRA_ALBUM_KEY, it) } })

        applyArtwork(metadataBuilder, track.thumbnailUri)

        return MediaItem.Builder()
            .setMediaId(track.uuid)
            .setUri(track.localUri)
            .setMediaMetadata(metadataBuilder.build())
            .let { applyStreamHints(it, track.localUri) }
            .build()
    }

    private val audioAttributes = AudioAttributes.Builder()
        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
        .setUsage(C.USAGE_MEDIA)
        .build()

    /**
     * Media3 publishes a track's metadata twice when its artwork is still loading: first without the
     * image, then again with it. vivo/iQOO's media card only reads the first one and stays on its
     * placeholder for the whole song, so the image has to be ready before the track becomes current.
     * Downloaded tracks keep their artwork as a small local JPEG, decoded right in loadBitmap (about
     * 640x640, a few ms). Remote artwork (stream tracks) is fetched ahead for the neighbouring queue
     * items by [preloadArtwork] and served from memory; only a jump to a far-away stream track still
     * loads late.
     */
    @OptIn(UnstableApi::class)
    private val artworkLoader by lazy {
        object : androidx.media3.common.util.BitmapLoader {
            private val delegate = DataSourceBitmapLoader.Builder(this@PlaybackService).build()
            // Current, next and previous in both directions of a skip; about 1.6 MB each at 640x640.
            private val remote = android.util.LruCache<String, android.graphics.Bitmap>(6)
            private val inFlight = java.util.concurrent.ConcurrentHashMap<String, ListenableFuture<android.graphics.Bitmap>>()

            override fun supportsMimeType(mimeType: String) = delegate.supportsMimeType(mimeType)
            override fun decodeBitmap(data: ByteArray) = delegate.decodeBitmap(data)
            override fun loadBitmap(uri: android.net.Uri): ListenableFuture<android.graphics.Bitmap> {
                if (uri.scheme == "file") {
                    android.graphics.BitmapFactory.decodeFile(uri.path)?.let { return Futures.immediateFuture(it) }
                    return delegate.loadBitmap(uri)
                }
                val key = uri.toString()
                remote.get(key)?.let { return Futures.immediateFuture(it) }
                // One fetch per image: the timeline changes often while a stream plays.
                inFlight[key]?.let { return it }
                Log.d(tag, "Fetching remote artwork ${uri.lastPathSegment}")
                val loading = delegate.loadBitmap(uri)
                inFlight[key] = loading
                Futures.addCallback(loading, object : com.google.common.util.concurrent.FutureCallback<android.graphics.Bitmap> {
                    override fun onSuccess(result: android.graphics.Bitmap) { remote.put(key, result); inFlight.remove(key) }
                    override fun onFailure(t: Throwable) { inFlight.remove(key) }
                }, MoreExecutors.directExecutor())
                return loading
            }
        }
    }

    /** Fetch the remote artwork of the songs a skip can land on, so it is in memory when they start. */
    private fun preloadArtwork() {
        if (!::player.isInitialized) return
        for (index in listOf(player.nextMediaItemIndex, player.previousMediaItemIndex)) {
            if (index == C.INDEX_UNSET) continue
            val uri = player.getMediaItemAt(index).mediaMetadata.artworkUri ?: continue
            if (uri.scheme?.startsWith("http", ignoreCase = true) == true) artworkLoader.loadBitmap(uri)
        }
    }

    private var listenLookup: Job? = null
    /** The queue ended and its listen was closed; replaying the same item brings no media item transition. */
    private var listenEnded = false
    private val playLog = PlayLog(
        sink = { event ->
            val generation = Account.listeningGeneration(event.owner)
            val consent = AnalyticsManager.consentEpoch()
            serviceScope.launch {
                runCatching {
                    Account.recordListen(database.playEventDao(), event, generation) {
                        AnalyticsManager.isEnabled(applicationContext) && AnalyticsManager.consentEpoch() == consent
                    }
                }.onFailure { Log.w(tag, "Could not save listen", it) }
            }
        },
        owner = ::listeningOwner,
        enabled = { AnalyticsManager.isEnabled(applicationContext) },
        epoch = AnalyticsManager::consentEpoch,
        ownerGeneration = Account::listeningGeneration
    )

    private fun listeningOwner(): String =
        Account.email.value?.trim()?.lowercase()
            ?: AnalyticsManager.getInstance(applicationContext).installId()

    private fun startListen(mediaItem: MediaItem) {
        if (!AnalyticsManager.isEnabled(applicationContext)) return
        val trackId = mediaItem.mediaId
        val index = player.currentMediaItemIndex
        val from = com.example.juke.viewmodels.PlayContext.latest
        val pickedOn = com.example.juke.viewmodels.PlayContext.pickedOn
        val consent = AnalyticsManager.consentEpoch()
        val owner = listeningOwner()
        val generation = Account.listeningGeneration(owner)

        fun start(track: Track) {
            if (consent != AnalyticsManager.consentEpoch() ||
                owner != listeningOwner() || generation != Account.listeningGeneration(owner) ||
                player.playbackState == Player.STATE_ENDED
            ) return
            val source = com.example.juke.viewmodels.PlayContext.sourceOf(
                from = from, track = track, radio = queueManager.isRadioSong(track),
                jam = JamSession.state.value.active, pickedOn = pickedOn
            )
            playLog.start(track, playingNow = player.isPlaying, source = source)
            AnalyticsManager.getInstance(applicationContext).trackSongPlayed(
                songId = "${track.title} - ${track.artist}",
                songTitle = track.title,
                songArtist = track.artist,
                songDuration = track.durationSec * 1000L,
                positionInQueue = index,
                isStream = track.isStream,
                trackUuid = track.uuid,
                spotifyId = track.spotifyId,
                ytVideoId = track.ytVideoId,
                source = source
            )
        }

        val queued = queueManager.currentQueue.value.find { it.uuid == trackId }
        if (queued != null) {
            start(queued)
        } else {
            listenLookup = serviceScope.launch {
                try {
                    database.trackDao().getTrackByUuid(trackId)?.toTrack()?.let(::start)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(tag, "Could not start listening analytics", e)
                }
            }
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) = preloadArtwork()

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            audioEffectController.shuffleEnabled = shuffleModeEnabled
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_ENDED -> {
                    listenLookup?.cancel()
                    listenEnded = true
                    playLog.end(completed = true)?.let {
                        AnalyticsManager.getIfInitialized()?.songTransition(true, it)
                    }
                    // No next track will flush the processor: keep the last track's loudness measurement.
                    audioEffectController.boostProcessor.finishTrack()
                    Log.d(tag, "Playback ended")
                }
                Player.STATE_READY -> Log.d(tag, "Player ready")
                Player.STATE_BUFFERING -> Log.d(tag, "Buffering...")
                Player.STATE_IDLE -> Log.d(tag, "Player idle")
            }
        }

        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            Log.e(tag, "Player error: ${error.message}", error)
            if (offloadedTrack) abandonOffload("player error ${error.errorCodeName}")
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            listenLookup?.cancel()
            listenEnded = false
            val ranToEnd = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
            val listened = playLog.end(completed = ranToEnd)
            if (ranToEnd || reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK) {
                AnalyticsManager.getIfInitialized()?.songTransition(ranToEnd, listened)
            }
            mediaItem?.let(::startListen)

            preloadArtwork()
            // Prevent infinite loops from metadata updates
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) {
                // Clear the set of counted tracks when queue changes to ensure fresh counting
                tracksPlayCountedThisSession.clear()
                return
            }

            mediaItem?.let {
                val trackId = it.mediaId
                currentPlayingTrackId = trackId
                Log.d(tag, "Media item transition: $trackId, reason: $reason")

                // The next songs stream from the backend: make sure the server still has them (its cache
                // evicts) so a transition doesn't hit a "pending" file. Free when they are cached.
                var upcoming = player.currentMediaItemIndex
                repeat(2) { n ->
                    if (upcoming == C.INDEX_UNSET || player.currentTimeline.isEmpty) return@repeat
                    upcoming = player.currentTimeline.getNextWindowIndex(upcoming, player.repeatMode, player.shuffleModeEnabled)
                    if (upcoming == C.INDEX_UNSET) return@repeat
                    player.getMediaItemAt(upcoming).localConfiguration?.uri?.toString()
                        ?.let(com.example.juke.network.JukesApi::videoIdOf)
                        ?.let { id -> com.example.juke.network.JukesApi.warmupVideo(id, source = "queue", resolveOnly = n > 0) }
                }
                // Note: Play count is now incremented only when track reaches 50% via checkPlayCountThreshold()

                // Update custom layout (Notification Button)
                serviceScope.launch {
                    try {
                        val track = database.trackDao().getTrackByUuid(trackId)?.toTrack()
                        if (track != null) {
                            updateCustomLayout(track.isFavourite, track.isStream)
                        }
                    } catch (e: Exception) {
                        Log.e(tag, "Error updating custom layout: ${e.message}")
                    }
                }

                // Delayed metadata re-push to fix notification artwork lag.
                // Media3's DefaultMediaNotificationProvider fetches artwork asynchronously
                // from the MediaItem's artworkUri at the moment of transition. If the
                // thumbnail file isn't ready yet (e.g., stream track with HTTP thumb,
                // or thumb was still downloading), the notification shows blank/stale art.
                // Re-pushing the same metadata 3 seconds later forces a redraw with the
                // correct thumbnail once it's available.
                serviceScope.launch {
                    try {
                        delay(3_000L.milliseconds)
                        // Only refresh if this track is still playing (user hasn't skipped)
                        if (currentPlayingTrackId != trackId) return@launch
                        val track = database.trackDao().getTrackByUuid(trackId)?.toTrack()
                            ?: return@launch
                        val index = (0 until player.mediaItemCount).firstOrNull { i ->
                            player.getMediaItemAt(i).mediaId == trackId
                        } ?: return@launch
                        val newItem = createValidatedMediaItem(track) ?: return@launch
                        // Keep the item's current source: if a stream→download swap just landed in
                        // the DB, adopting its URI here would restart the song from 0:00. Only the
                        // metadata (artwork/title) is refreshed, and the position is restored since
                        // replacing the current item resets it.
                        val existing = player.getMediaItemAt(index)
                        val old = existing.mediaMetadata
                        val fresh = newItem.mediaMetadata
                        // Nothing new to show: touching the playing item would stall the audio.
                        if (old.artworkUri == fresh.artworkUri &&
                            old.title == fresh.title && old.artist == fresh.artist &&
                            old.albumTitle == fresh.albumTitle &&
                            old.artworkData.contentEquals(fresh.artworkData)
                        ) return@launch
                        val refreshedItem = existing.buildUpon()
                            .setMediaMetadata(fresh)
                            .build()
                        val isCurrent = player.currentMediaItemIndex == index
                        val resumeMs = player.currentPosition
                        // replaceMediaItem triggers onTimelineChanged → notification redraw
                        player.replaceMediaItem(index, refreshedItem)
                        // Only restore the position if the replace actually reset it; a seek on a
                        // source that kept playing flushes the buffer and is heard as a stutter.
                        if (isCurrent && resumeMs > 1_000L && player.currentPosition < resumeMs - 1_000L) {
                            player.seekTo(index, resumeMs)
                        }
                        Log.d(tag, "Refreshed notification metadata for: ${track.title}")
                    } catch (e: Exception) {
                        Log.w(tag, "Delayed metadata refresh failed: ${e.message}")
                    }
                }

                // Cleanup previous track if it was a stream
                val oldTrackId = previousTrackId
                previousTrackId = trackId

                if (oldTrackId != null && reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                    serviceScope.launch {
                        try {
                            // Try QueueManager's in-memory queue first (works for streams not in DB)
                            val oldTrack =
                                queueManager.currentQueue.value.find { t -> t.uuid == oldTrackId }
                                    ?: database.trackDao().getTrackByUuid(oldTrackId)?.toTrack()

                            if (oldTrack != null && oldTrack.isStream) {
                                // Wait 3 seconds before cleaning up the finished stream file.
                                // ExoPlayer's CacheDataSource may still be draining its read
                                // handle on the old file (closing buffers) at transition time.
                                delay(3_000L.milliseconds)

                                // Clear ExoPlayer's overlay cache entry for this URI
                                StreamCacheManager.removeTrackCache(oldTrack.localUri)
                                Log.d(
                                    tag,
                                    "Cleared ExoPlayer cache for finished stream: ${oldTrack.title}"
                                )
                                // Note: Stream file deletion is handled by LRU eviction in MusicService
                            }
                        } catch (e: Exception) {
                            Log.e(tag, "Error cleaning up stream track: ${e.message}")
                        }
                    }
                }
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying && listenEnded) {
                // Previous or a backward seek replayed the item that just ended, with no transition to start a listen.
                listenEnded = false
                player.currentMediaItem?.let(::startListen)
            }
            playLog.setPlaying(isPlaying)
            Log.d(tag, "Is playing: $isPlaying")
            armOffloadWatchdog()
            if (isPlaying) {
                progressHandler.post(progressRunnable)
            } else {
                progressHandler.removeCallbacks(progressRunnable)
            }
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) {
            armOffloadWatchdog() // a seek moves the position; measure progress from the new one
            // Early skip (user jumped forward to another song in the first 30s, before it counted
            // as a play): a "don't want this now" signal that lowers its chance of coming back.
            if (reason == Player.DISCONTINUITY_REASON_SEEK &&
                newPosition.mediaItemIndex > oldPosition.mediaItemIndex &&
                oldPosition.positionMs < EARLY_SKIP_MS
            ) {
                oldPosition.mediaItem?.mediaId
                    ?.takeIf { it !in tracksPlayCountedThisSession }
                    ?.let { queueManager.recordSkip(it) }
            }
            // Seek or track change: the sleeping progress check was timed for the old position.
            if (player.isPlaying) {
                progressHandler.removeCallbacks(progressRunnable)
                progressHandler.post(progressRunnable)
            }
        }
    }

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()

        // Create notification channel for Android 8+
        // IMPORTANT: Must be created before Media3 initializes to avoid notification conflicts
        val channel = NotificationChannel(
            "media_playback",
            "Media Playback",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Media playback controls"
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(channel)


        // Configure Media3 to use the same Notification ID and Channel
        // This prevents notification conflicts on Samsung and other devices
        val notificationProvider = DefaultMediaNotificationProvider.Builder(applicationContext)
            .setNotificationId(1) // IMPORTANT: Must match the ID in onStartCommand
            .setChannelId("media_playback")
            .build()
        setMediaNotificationProvider(notificationProvider)
        // Media3 (1.11) catches a refused foreground start and reports it here; tell the user how to get
        // playback going again. Up to 1.5 its artwork callback still called startForeground() and crashed.
        setListener(object : Listener {
            override fun onForegroundServiceStartNotAllowedException() = showResumeHint()
        })

        database = MusicDatabase.getDatabase(applicationContext)
        // A headset or media key can start this service before the UI loads the session.
        Account.load(applicationContext)
        audioManager = getSystemService(AUDIO_SERVICE) as AudioManager

        val renderersFactory = object : AudioOnlyRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ) = DefaultAudioSink.Builder(context)
                .setEnableFloatOutput(false) // boost processor works on 16-bit PCM
                .setEnableAudioOutputPlaybackParameters(enableAudioTrackPlaybackParams)
                .setAudioOutputProvider(
                    androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider.Builder(context)
                        .setAudioOffloadSupportProvider(offloadSupportProvider)
                        .build()
                )
                .setAudioProcessorChain(
                    JukeAudioChain(audioEffectController.edgeSilence, audioEffectController.boostProcessor, com.example.juke.ambient.LevelMeterProcessor())
                )
                .build()
        }
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF)
            .setEnableDecoderFallback(true)

        // Build a CacheDataSource.Factory for HTTP streams only.
        // IMPORTANT: Local file URIs (stream files already on disk) must NOT be routed
        // through ExoPlayer's cache layer — doing so causes stale cache hits after the
        // stream file is rewritten on a 403 refresh, which manifests as playback pausing
        // or reading corrupted/old data. FLAG_IGNORE_CACHE_FOR_UNRECOGNIZED_CONTENT_TYPE
        // combined with FLAG_IGNORE_CACHE_ON_ERROR ensures we fall-through cleanly.
        // OkHttp on the app's shared connection pool: a backend stream reuses the connection the
        // prepare/poll calls just warmed (no new TCP + TLS handshake before the first byte).
        // Same User-Agent as before (the system one), so other providers see no change.
        val httpDataSourceFactory = androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(
            com.example.juke.network.ApiClient.okHttp.newBuilder()
                .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
                .build()
        ).setUserAgent(System.getProperty("http.agent"))
        httpDataSourceFactory.setTransferListener(object : androidx.media3.datasource.TransferListener {
            private val starts = java.util.concurrent.ConcurrentHashMap<androidx.media3.datasource.DataSource, Long>()
            override fun onTransferInitializing(source: androidx.media3.datasource.DataSource, spec: androidx.media3.datasource.DataSpec, network: Boolean) {
                starts[source] = android.os.SystemClock.elapsedRealtime()
            }
            override fun onTransferStart(source: androidx.media3.datasource.DataSource, spec: androidx.media3.datasource.DataSpec, network: Boolean) {
                val start = starts[source] ?: return
                Log.d(tag, "Stream HTTP connected in ${android.os.SystemClock.elapsedRealtime() - start}ms (${spec.uri.host})")
            }
            override fun onBytesTransferred(source: androidx.media3.datasource.DataSource, spec: androidx.media3.datasource.DataSpec, network: Boolean, bytes: Int) {
                val start = starts.remove(source) ?: return
                Log.d(tag, "Stream first bytes in ${android.os.SystemClock.elapsedRealtime() - start}ms")
            }
            override fun onTransferEnd(source: androidx.media3.datasource.DataSource, spec: androidx.media3.datasource.DataSpec, network: Boolean) {
                starts.remove(source)
            }
        })
        val upstreamDataSourceFactory =
            DefaultDataSource.Factory(applicationContext, httpDataSourceFactory)
        val cacheDataSourceFactory = CacheDataSource.Factory()
            .setCache(StreamCacheManager.getCache(applicationContext))
            .setUpstreamDataSourceFactory(upstreamDataSourceFactory)
            // Cache errors are non-fatal — fall through to the network.
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        // Progressive HLS playlists bypass the cache (they grow); segments and files are cached.
        val mediaSourceFactory = DefaultMediaSourceFactory(
            PlaylistBypassDataSource.Factory(cacheDataSourceFactory, upstreamDataSourceFactory)
        )

        // Balanced LoadControl: 30s min buffer / 120s max buffer. Playback starts as soon as
        // 250 ms of audio is decoded-ready (the first network bytes of a stream); after a mid-song
        // stall it waits for 2 s so a slow link doesn't stutter on and off.
        // The previous 600s max was causing ExoPlayer to stall — it attempted to buffer
        // 10 minutes ahead but couldn't fill it from a local file fast enough, causing
        // the player to enter STATE_BUFFERING and appear to "pause" with no content.
        // For local file playback 30–120s is more than sufficient and stays responsive.
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                30_000,  // minBufferMs
                120_000, // maxBufferMs (2 minutes ahead — enough without stalling)
                250,     // bufferForPlaybackMs
                2_000    // bufferForPlaybackAfterRebufferMs
            )
            .setBackBuffer(
                30_000, // backBufferDurationMs: 30s back-buffer for smooth seeking
                true    // retainBackBufferFromKeyframe
            )
            .build()

        player = ExoPlayer.Builder(this, renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .setAudioAttributes(audioAttributes, true) // ExoPlayer handles focus: pauses for calls, resumes after
            .setHandleAudioBecomingNoisy(true)
            // Hold CPU + Wi-Fi locks only while playing, so streams keep loading with the screen off.
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setLoadControl(loadControl) // <-- Apply the LoadControl here
            .build()

        // Initialize Skip Silence from Preferences
        val prefs = getSharedPreferences("audio_effects_prefs", MODE_PRIVATE)
        audioEffectController.edgeSilence.enabled = prefs.getBoolean("skip_silence_enabled", false)
        prefs.registerOnSharedPreferenceChangeListener(audioSettingsListener)
        applyOffloadPreference(prefs)

        player.addListener(callGuard)

        // Keep the notification's Next/Previous in step with the room having a queue to move through
        serviceScope.launch {
            JamSession.state.map { it.active && it.status == JamSession.Status.CONNECTED && it.queue.size > 1 }
                .distinctUntilChanged()
                .collect { jamAwarePlayer.commandsMayHaveChanged() }
        }

        // Listen for audio session ID changes to attach audio effects
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onAudioSessionIdChanged(
                eventTime: AnalyticsListener.EventTime,
                audioSessionId: Int
            ) {
                Log.d(tag, "Audio session ID changed: $audioSessionId")
                audioEffectController.attachToAudioSession(audioSessionId)
            }

            override fun onAudioTrackInitialized(
                eventTime: AnalyticsListener.EventTime,
                audioTrackConfig: androidx.media3.exoplayer.audio.AudioSink.AudioTrackConfig
            ) {
                offloadedTrack = audioTrackConfig.offload
                armOffloadWatchdog()
            }
        })
        // The session id event can fire before this listener exists (or never again), which left
        // every effect unattached; attach to the current session right away.
        if (player.audioSessionId != 0) {
            audioEffectController.attachToAudioSession(player.audioSessionId)
        }

        player.addListener(playerListener)
        audioEffectController.shuffleEnabled = player.shuffleModeEnabled

        val sessionActivityPendingIntent = packageManager
            ?.getLaunchIntentForPackage(packageName)
            ?.let { sessionIntent ->
                // FIX: Add these flags to prevent the app from restarting
                sessionIntent.flags =
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                sessionIntent.putExtra("open_player", true)
                PendingIntent.getActivity(
                    this,
                    0,
                    sessionIntent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            }

        val bitmapLoader = artworkLoader

        mediaSession = MediaLibrarySession.Builder(this, jamAwarePlayer, MediaLibrarySessionCallback())
            .apply {
                sessionActivityPendingIntent?.let { setSessionActivity(it) }
            }
            .setBitmapLoader(bitmapLoader)
            .setShowPlayButtonIfPlaybackIsSuppressed(true)
            .build()

        Log.d(tag, "PlaybackService created")

        // Collect favourite changes from the shared bus and update the notification icon.
        // This fires whether the toggle came from the notification itself OR from the player UI.
        serviceScope.launch {
            PlaybackManager.getInstance(applicationContext).favouriteChangedFlow.collect { (_, isFavourite) ->
                withContext(Dispatchers.Main) {
                    updateCustomLayout(isFavourite, isStream = false)
                }
            }
        }

        // Collect track promotions (stream → download) triggered from the in-app player UI.
        // Updates the notification layout to hide the Download button for the current track.
        serviceScope.launch {
            PlaybackManager.getInstance(applicationContext).trackPromotedFlow.collect { uuid ->
                val currentId = player.currentMediaItem?.mediaId
                if (currentId == uuid) {
                    val track = withContext(Dispatchers.IO) {
                        database.trackDao().getTrackByUuid(uuid)?.toTrack()
                    }
                    if (track != null) {
                        withContext(Dispatchers.Main) {
                            updateCustomLayout(isFavorite = track.isFavourite, isStream = false)
                        }
                    }
                }
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? {
        return mediaSession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        Log.d(tag, "App removed from recents, stopping service and playback")
        player.pause()
        player.stop()
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    /**
     * Whether the service is, or can now become, a foreground service. Media3 calls startForeground from
     * its own async callback, where a refusal (Android 12+, "mAllowStartForeground false", seen when
     * resuming from the notification after a long pause) crashes the app. Trying it here, inside our
     * try/catch, lets us tell Media3 not to attempt it. The placeholder shares Media3's notification id (1)
     * and is replaced by the real notification right after.
     */
    private fun canGoForeground(): Boolean {
        val nm = getSystemService(NotificationManager::class.java)
        val posted = nm.activeNotifications.firstOrNull { it.id == 1 }
        // The app on screen can always start it. In the background only trying tells: the FOREGROUND_SERVICE flag stays
        // on the posted notification after the service stopped being foreground, so it must not be trusted (issue #23:
        // it made this return true and Media3's own startForeground then crashed).
        if (runCatching { androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) }.getOrDefault(false)) return true
        val notification = posted?.notification
            ?: NotificationCompat.Builder(this, "media_playback")
                .setSmallIcon(androidx.media3.session.R.drawable.media3_notification_small_icon)
                .setContentTitle(getString(R.string.app_name))
                .setSilent(true)
                .build()
        return try {
            ServiceCompat.startForeground(this, 1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            true
        } catch (e: Exception) {
            Log.w(tag, "System refused foreground (${e.javaClass.simpleName}); updating the notification in the background")
            com.example.juke.report.Breadcrumbs.add("fgs_start_refused")
            showResumeHint()
            false
        }
    }

    @OptIn(UnstableApi::class)
    override fun onUpdateNotification(session: MediaSession, startInForegroundRequired: Boolean) {
        // Never skip the update when the app is in the background: while a song plays,
        // startInForegroundRequired is true on every update, so skipping froze the title and
        // artwork of the notification and lock screen on background track changes (they only
        // refreshed once playback paused). The service is already foreground then, so Media3
        // does not start it again; if the system still refuses (Android 12+), the exception
        // is caught below and the next update retries.
        try {
            super.onUpdateNotification(session, startInForegroundRequired && canGoForeground())
        } catch (e: Exception) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                e is android.app.ForegroundServiceStartNotAllowedException
            ) {
                Log.w(
                    tag,
                    "Caught ForegroundServiceStartNotAllowedException in onUpdateNotification — suppressing"
                )
            } else {
                Log.w(tag, "Failed to update notification: ${e.message}")
            }
        }
    }

    override fun onDestroy() {
        listenLookup?.cancel()
        playLog.end(completed = false)
        // Clean up pending resume operations
        mainHandler.removeCallbacks(resumeAfterCall)
        mainHandler.removeCallbacks(foregroundGuard)

        mediaSession?.run {
            player.release()
            release()
            mediaSession = null
        }
        audioEffectController.release()


        // Release the stream cache
        StreamCacheManager.release()

        super.onDestroy()
        Log.d(tag, "PlaybackService destroyed")
    }

    override fun startForegroundService(service: Intent?): ComponentName? {
        return try {
            super.startForegroundService(service)
        } catch (e: Exception) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                e is android.app.ForegroundServiceStartNotAllowedException
            ) {
                Log.e(
                    tag,
                    "Caught ForegroundServiceStartNotAllowedException in startForegroundService",
                    e
                )
                null
            } else {
                throw e
            }
        }
    }

    override fun startService(service: Intent?): ComponentName? {
        return try {
            super.startService(service)
        } catch (e: Exception) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                e is android.app.ForegroundServiceStartNotAllowedException
            ) {
                Log.e(tag, "Caught ForegroundServiceStartNotAllowedException in startService", e)
                null
            } else if (e is IllegalStateException) {
                Log.e(tag, "Caught IllegalStateException in startService (background app)", e)
                null
            } else {
                throw e
            }
        }
    }

    /**
     * Helper to update custom layout (Favorite or Download button)
     */
    private fun updateCustomLayout(isFavorite: Boolean, isStream: Boolean) {
        val button = if (isStream) {
            CommandButton.Builder(CommandButton.ICON_UNDEFINED) // Media3 has no download icon
                .setDisplayName("Download")
                .setCustomIconResId(R.drawable.baseline_download_24)
                .setSessionCommand(
                    SessionCommand(
                        CUSTOM_COMMAND_DOWNLOAD_TRACK_ACTION_ID,
                        Bundle.EMPTY
                    )
                )
                .build()
        } else {
            val iconResId =
                if (isFavorite) R.drawable.baseline_favorite_24 else R.drawable.baseline_favorite_border_24
            CommandButton.Builder(if (isFavorite) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED)
                .setDisplayName("Favorite")
                .setCustomIconResId(iconResId)
                .setSessionCommand(
                    SessionCommand(
                        CUSTOM_COMMAND_TOGGLE_FAVORITE_ACTION_ID,
                        Bundle.EMPTY
                    )
                )
                .build()
        }

        mediaSession?.setCustomLayout(listOf(button))
    }

    /**
     * Check if the current track has reached 50% of its duration and increment play count if so.
     * Each track is only counted once per playback session.
     */
    private fun checkPlayCountThreshold() {
        val trackId = currentPlayingTrackId ?: return
        // Skip if already counted in this session
        if (trackId in tracksPlayCountedThisSession) return

        val duration = player.duration
        val position = player.currentPosition

        // Check if duration is known and position exceeds 50%
        if (duration > 0 && position > 0 && position >= duration / 2) {
            tracksPlayCountedThisSession.add(trackId)
            serviceScope.launch {
                try {
                    val now = SimpleDateFormat(
                        "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
                        Locale.US
                    ).format(Date())
                    database.trackDao().incrementPlayCount(trackId, now)
                    queueManager.recordQualifiedPlay(trackId)
                    Log.d(tag, "Play count incremented at 50% threshold for track: $trackId")
                } catch (e: Exception) {
                    Log.e(tag, "Error incrementing play count at 50% threshold: ${e.message}", e)
                }
            }
        }
    }

    /**
     * MediaLibrarySession callback for Android Auto browsing support
     */
    private inner class MediaLibrarySessionCallback : MediaLibrarySession.Callback {

        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): MediaSession.ConnectionResult {
            val sessionCommands =
                MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                    .add(
                        SessionCommand(
                            CUSTOM_COMMAND_TOGGLE_FAVORITE_ACTION_ID,
                            Bundle.EMPTY
                        )
                    )
                    .add(
                        SessionCommand(
                            CUSTOM_COMMAND_DOWNLOAD_TRACK_ACTION_ID,
                            Bundle.EMPTY
                        )
                    )
                    .build()
            // Empty builder: both command sets are set explicitly below.
            return MediaSession.ConnectionResult.AcceptedResultBuilder()
                .setAvailableSessionCommands(sessionCommands)
                .setAvailablePlayerCommands(
                    MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS
                )
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle
        ): ListenableFuture<SessionResult> {
            if (customCommand.customAction == CUSTOM_COMMAND_TOGGLE_FAVORITE_ACTION_ID) {
                val currentTrackId = player.currentMediaItem?.mediaId
                if (currentTrackId != null) {
                    serviceScope.launch {
                        try {
                            val track =
                                database.trackDao().getTrackByUuid(currentTrackId)?.toTrack()
                            if (track != null) {
                                val newStatus = !track.isFavourite
                                database.trackDao().updateTrackFavourite(track.uuid, newStatus)
                                // Emit to the shared bus so both the notification icon AND
                                // MusicViewModel UI state are updated in real time.
                                PlaybackManager.getInstance(applicationContext)
                                    .emitFavouriteChanged(track.uuid, newStatus)
                                Log.d(tag, "Toggled favorite via notification: $newStatus")
                            }
                        } catch (e: Exception) {
                            Log.e(tag, "Error processing favorite command: ${e.message}")
                        }
                    }
                }
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            } else if (customCommand.customAction == CUSTOM_COMMAND_DOWNLOAD_TRACK_ACTION_ID) {
                val currentTrackId = player.currentMediaItem?.mediaId
                if (currentTrackId != null) {
                    serviceScope.launch {
                        try {
                            val track =
                                database.trackDao().getTrackByUuid(currentTrackId)?.toTrack()
                            if (track != null && track.isStream) {
                                val promotedTrack = withContext(Dispatchers.IO) {
                                    musicService.promoteStreamToDownload(track)
                                }
                                // Update ExoPlayer queue and QueueManager — same as promoteTrackToDownload in MusicViewModel
                                PlaybackManager.getInstance(applicationContext)
                                    .replaceTrackInQueue(track.uuid, promotedTrack, seamlessIfPlaying = true)
                                queueManager.replaceTrackInQueue(track.uuid, promotedTrack)
                                updateCustomLayout(isFavorite = promotedTrack.isFavourite, isStream = false)
                                // Signal MusicViewModel so it re-fetches from DB and updates _uiState
                                PlaybackManager.getInstance(applicationContext)
                                    .emitTrackPromoted(track.uuid)
                                Log.d(tag, "Promoted stream to download from notification: ${promotedTrack.title}")
                            }
                        } catch (e: Exception) {
                            Log.e(tag, "Error promoting track from notification: ${e.message}")
                        }
                    }
                }
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            return super.onCustomCommand(session, controller, customCommand, args)
        }

        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override fun onPlayerCommandRequest(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            @Player.Command playerCommand: Int
        ): Int {
            // In a Jam, controls that come from outside the app (notification, lock screen, headset, car) drive the room.
            // The app's own controller is routed by PlaybackManager, so its commands pass through untouched.
            if (JamSession.state.value.active &&
                (session.isMediaNotificationController(controller) || controller.packageName != packageName)
            ) {
                val taken = when (playerCommand) {
                    Player.COMMAND_PLAY_PAUSE -> JamControls.togglePlayPause()
                    Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> JamControls.next()
                    Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> JamControls.previous()
                    else -> false
                }
                if (taken) return SessionResult.RESULT_INFO_SKIPPED
            }
            rememberManualTrackChangeRequest(playerCommand)
            return super.onPlayerCommandRequest(session, controller, playerCommand)
        }

        override fun onMediaButtonEvent(
            session: MediaSession,
            controllerInfo: MediaSession.ControllerInfo,
            intent: Intent
        ): Boolean {
            val keyEvent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT)
            }

            if (keyEvent?.action == KeyEvent.ACTION_DOWN) {
                when (keyEvent.keyCode) {
                    KeyEvent.KEYCODE_MEDIA_NEXT -> {
                        rememberManualTrackChangeRequest(Player.COMMAND_SEEK_TO_NEXT)
                    }

                    KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                        rememberManualTrackChangeRequest(Player.COMMAND_SEEK_TO_PREVIOUS)
                    }
                }
            }

            return super.onMediaButtonEvent(session, controllerInfo, intent)
        }

        override fun onPlayerInteractionFinished(
            session: MediaSession,
            controllerInfo: MediaSession.ControllerInfo,
            playerCommands: Player.Commands
        ) {
            maybeStartPlaybackAfterManualTrackChange()
            super.onPlayerInteractionFinished(session, controllerInfo, playerCommands)
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<MediaItem>> {
            // Ask Auto for list rows (1) rather than grid tiles, and say we support the hints.
            val extras = Bundle().apply {
                putBoolean("android.media.browse.CONTENT_STYLE_SUPPORTED", true)
                putInt("android.media.browse.CONTENT_STYLE_BROWSABLE_HINT", 1)
                putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", 1)
            }
            // A "recent" root is how Android resumes the last session on reconnecting to a car.
            val rootId = if (params?.isRecent == true) AutoLibrary.RECENT else AutoLibrary.ROOT
            return Futures.immediateFuture(
                LibraryResult.ofItem(
                    AutoLibrary.folder(rootId, "JUKE"),
                    LibraryParams.Builder().setExtras(extras).build()
                )
            )
        }

        @OptIn(UnstableApi::class)
        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val dao = database.trackDao()
            val list: (suspend () -> List<com.example.juke.database.TrackEntity>)? = when (parentId) {
                AutoLibrary.ROOT -> null
                AutoLibrary.RECENT -> { { dao.getRecentlyPlayedLight(AutoLibrary.MAX_ITEMS) } }
                AutoLibrary.FAVORITES -> { { dao.getFavouritesLight(AutoLibrary.MAX_ITEMS) } }
                AutoLibrary.DOWNLOADS -> { { dao.getDownloadedTracksLight(AutoLibrary.MAX_ITEMS) } }
                else -> return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE))
            }
            if (list == null) {
                val folders = ImmutableList.of(
                    AutoLibrary.folder(AutoLibrary.RECENT, "Recently Played"),
                    AutoLibrary.folder(AutoLibrary.FAVORITES, "Favorites"),
                    AutoLibrary.folder(AutoLibrary.DOWNLOADS, "Downloaded")
                )
                return Futures.immediateFuture(LibraryResult.ofItemList(folders, params))
            }
            return serviceScope.async {
                try {
                    val items = AutoLibrary.pageOf(list(), page, pageSize)
                        .map { AutoLibrary.browseItem(packageName, it.toTrack()) }
                    LibraryResult.ofItemList(ImmutableList.copyOf(items), params)
                } catch (e: Exception) {
                    Log.e(tag, "Error loading $parentId: ${e.message}")
                    LibraryResult.ofError(SessionError.ERROR_UNKNOWN)
                }
            }.asListenableFuture()
        }

        @OptIn(UnstableApi::class)
        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String
        ): ListenableFuture<LibraryResult<MediaItem>> {
            return serviceScope.async {
                try {
                    val track = database.trackDao().getTrackByUuid(mediaId)?.toTrack()
                    if (track != null) {
                        LibraryResult.ofItem(AutoLibrary.browseItem(packageName, track), null)
                    } else {
                        LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
                    }
                } catch (e: Exception) {
                    Log.e(tag, "Error getting item: ${e.message}")
                    LibraryResult.ofError(SessionError.ERROR_UNKNOWN)
                }
            }.asListenableFuture()
        }

        // -- Playing from the car --------------------------------------------------------------

        /**
         * Auto (and voice) send items that carry only a media id or a search query. Turn those
         * into playable items, then start the radio from them like tapping a song in the app.
         * Items that already have a URI are the app's own queue operations: pass them through.
         */
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>
        ): ListenableFuture<MutableList<MediaItem>> {
            if (mediaItems.all { it.localConfiguration != null }) return Futures.immediateFuture(mediaItems)
            return serviceScope.async {
                val tracks = ArrayList<Track>()
                val items = mediaItems.flatMap { item ->
                    if (item.localConfiguration != null) return@flatMap listOf(item)
                    val resolved = resolveRequested(item)
                    tracks += resolved
                    resolved.mapNotNull { AutoLibrary.playbackItem(packageName, filesDir, it) }
                }
                if (items.isEmpty()) error("Nothing playable for ${mediaItems.map { it.mediaId }}")
                startRadioFor(tracks)
                items.toMutableList()
            }.asListenableFuture()
        }

        /** The car reconnected and pressed play with an empty player: pick up the last song. */
        @OptIn(UnstableApi::class)
        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = serviceScope.async {
            val prefs = getSharedPreferences("playback_state_prefs", MODE_PRIVATE)
            val ids = prefs.getString("queue_track_ids", "").orEmpty()
                .split(',').filter { it.isNotBlank() }
            val savedIndex = prefs.getInt("queue_start_index", 0).coerceIn(0, (ids.size - 1).coerceAtLeast(0))
            val savedPosition = prefs.getLong("playback_position", 0L).coerceAtLeast(0L)
            val saved = withContext(Dispatchers.IO) {
                ids.mapIndexedNotNull { index, id ->
                    val track = database.trackDao().getTrackByUuid(id)?.toTrack() ?: return@mapIndexedNotNull null
                    val item = AutoLibrary.playbackItem(packageName, filesDir, track) ?: return@mapIndexedNotNull null
                    Triple(index, track, item)
                }
            }
            val current = saved.indexOfFirst { it.first == savedIndex }
            if (current >= 0) {
                val tracks = saved.map { it.second }
                queueManager.updateHistory(tracks.take(current))
                queueManager.initializeQueue(tracks.drop(current), preserveHistory = true)
                MediaSession.MediaItemsWithStartPosition(saved.map { it.third }, current, savedPosition)
            } else {
                val track = withContext(Dispatchers.IO) { database.trackDao().getRecentlyPlayedLight(1).firstOrNull()?.toTrack() }
                    ?: error("No song to resume")
                val item = AutoLibrary.playbackItem(packageName, filesDir, track) ?: error("Can't resume ${track.title}")
                queueManager.initializeQueue(listOf(track))
                MediaSession.MediaItemsWithStartPosition(listOf(item), 0, 0L)
            }
        }.asListenableFuture()

        private suspend fun resolveRequested(item: MediaItem): List<Track> {
            val dao = database.trackDao()
            val query = item.requestMetadata.searchQuery?.takeIf { it.isNotBlank() }
            if (query == null) return listOfNotNull(dao.getTrackByUuid(item.mediaId)?.toTrack())
            dao.searchTracksLight(query, 1).firstOrNull()?.let { return listOf(it.toTrack()) }
            // Not in the library: find it online and stream it, as playing from search does.
            return try {
                val hit = SpotifyApi.search(query, listOf("track")).tracks?.items?.firstOrNull()
                    ?: return emptyList()
                val track = withContext(Dispatchers.IO) {
                    musicService.streamTrack(SpotifyApi.spotifyTrackToSong(hit))
                }
                dao.insertTrack(track.toEntity())
                listOf(track)
            } catch (e: Exception) {
                Log.w(tag, "Voice search '$query' found nothing online: ${e.message}")
                emptyList()
            }
        }

        private suspend fun startRadioFor(tracks: List<Track>) {
            if (tracks.isEmpty()) return
            withContext(Dispatchers.Main) {
                // The queue manager adds the radio through the app's controller, so it must be up.
                PlaybackManager.getInstance(applicationContext).initialize()
                queueManager.initializeQueue(tracks)
            }
        }

        // -- Search (voice or the search box in Auto) --------------------------------------------

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<Void>> = serviceScope.async {
            val count = database.trackDao().searchTracksLight(query, AutoLibrary.MAX_ITEMS).size
            session.notifySearchResultChanged(browser, query, count, params)
            LibraryResult.ofVoid()
        }.asListenableFuture()

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = serviceScope.async {
            val tracks = database.trackDao().searchTracksLight(query, AutoLibrary.MAX_ITEMS)
            val items = AutoLibrary.pageOf(tracks, page, pageSize).map { AutoLibrary.browseItem(packageName, it.toTrack()) }
            LibraryResult.ofItemList(ImmutableList.copyOf(items), params)
        }.asListenableFuture()

        /**
         * Bridges coroutine-based library queries to the Media3 callback API.
         *
         * MediaLibrarySession callbacks are expected to return `ListenableFuture`, while the
         * implementation uses coroutines internally.
         */
        @kotlin.OptIn(ExperimentalCoroutinesApi::class)
        private fun <T> kotlinx.coroutines.Deferred<T>.asListenableFuture(): ListenableFuture<T> {
            val deferred = this
            return com.google.common.util.concurrent.SettableFuture.create<T>().apply {
                deferred.invokeOnCompletion { exception ->
                    if (exception != null) {
                        setException(exception)
                    } else {
                        set(deferred.getCompleted())
                    }
                }
            }
        }
    }
}

/**
 * Playback Manager for controlling media playback.
 * This connects to PlaybackService via MediaController to enable notification controls.
 */
@OptIn(UnstableApi::class)
class PlaybackManager private constructor(private val context: Context) {

    companion object {
        @SuppressLint("StaticFieldLeak")
        @field:Volatile
        private var INSTANCE: PlaybackManager? = null

        fun getInstance(context: Context): PlaybackManager {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: PlaybackManager(context.applicationContext).also { INSTANCE = it }
            }
        }
    }

    private val streamSeekHandoff = StreamSeekHandoff()
    private val tag = "PlaybackManager"
    private val prefs = context.getSharedPreferences("playback_state_prefs", Context.MODE_PRIVATE)
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var playerListener: Player.Listener? = null
    private val _isPlaying = MutableStateFlow(false)
    val isPlayingFlow: StateFlow<Boolean> = _isPlaying.asStateFlow()
    private val database: MusicDatabase = MusicDatabase.getDatabase(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // Serial background dispatcher for queue mutations: keeps disk work off the main thread while
    // preserving the order in which setQueue/addToQueue calls were made.
    @OptIn(ExperimentalCoroutinesApi::class)
    private val queueScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val musicService: MusicService by lazy { MusicService(context) }

    // Flow to emit current track UUID changes
    private val _currentTrackId = MutableStateFlow<String?>(null)
    val currentTrackIdFlow: StateFlow<String?> = _currentTrackId.asStateFlow()

    // Flow to indicate if restored state is available
    private val _hasRestoredState = MutableStateFlow(false)
    val hasRestoredState: StateFlow<Boolean> = _hasRestoredState.asStateFlow()

    // Flow to emit current queue index
    private val _currentQueueIndex = MutableStateFlow(0)
    val currentQueueIndexFlow: StateFlow<Int> = _currentQueueIndex.asStateFlow()

    // Flow to emit current queue structure (list of Media IDs/UUIDs)
    private val _queueFlow = MutableStateFlow<List<String>>(emptyList())
    val queueFlow: StateFlow<List<String>> = _queueFlow.asStateFlow()

    // Sleep timer state
    private var sleepTimerJob: kotlinx.coroutines.Job? = null
    private val _sleepTimerRemaining = MutableStateFlow<Long?>(null)
    val sleepTimerRemaining: StateFlow<Long?> = _sleepTimerRemaining.asStateFlow()

    // Audio effect controller
    val audioEffectController: AudioEffectController by lazy { AudioEffectController.get(context) }

    // Shuffle state
    private val _isShuffleEnabled = MutableStateFlow(false)
    val isShuffleEnabledFlow: StateFlow<Boolean> = _isShuffleEnabled.asStateFlow()

    // Repeat state
    private val _repeatMode = MutableStateFlow(Player.REPEAT_MODE_OFF)
    val repeatModeFlow: StateFlow<Int> = _repeatMode.asStateFlow()

    // Shared bus for favourite toggle events (uuid to newIsFavourite).
    // Both PlaybackService (notification) and MusicViewModel (player UI) emit here,
    // and both collect here, so they stay in sync without polling the DB.
    private val _favouriteChanged =
        MutableSharedFlow<Pair<String, Boolean>>(extraBufferCapacity = 8)
    val favouriteChangedFlow: SharedFlow<Pair<String, Boolean>> = _favouriteChanged.asSharedFlow()

    fun emitFavouriteChanged(uuid: String, isFavourite: Boolean) {
        _favouriteChanged.tryEmit(uuid to isFavourite)
    }

    // Shared bus for stream-to-download promotions (emits promoted track UUID).
    // Notification handler emits here so MusicViewModel can update _uiState.
    // MusicViewModel emits here so PlaybackService can update the notification layout.
    private val _trackPromoted = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val trackPromotedFlow: SharedFlow<String> = _trackPromoted.asSharedFlow()

    fun emitTrackPromoted(uuid: String) {
        _trackPromoted.tryEmit(uuid)
    }

    // Queue manager for recommendations
    private val queueManager: QueueManager by lazy { QueueManager.getInstance(context) }
    private val streamRecoveryAttempts = mutableMapOf<String, Int>()
    private val maxStreamRecoveryAttempts = 2

    // UUIDs whose audio file is currently being re-downloaded (dedupes prefetch vs. error recovery)
    private val audioBeingRecovered = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val upcomingValidationWindow = 3

    /**
     * True when the track's audio is no longer on disk, whatever removed it: LRU eviction,
     * stale-stream purge, a system "Clear cache/storage", or the OS reclaiming space.
     */
    private fun isLocalAudioMissing(track: Track): Boolean = LocalAudio.isMissing(track.localUri)

    /**
     * Re-fetches a track whose audio file is missing and persists the new localUri. Streams are
     * re-streamed (with [pinnedUuids], the queue, protected from LRU eviction meanwhile);
     * downloads are re-downloaded into the same record so they stay in the library.
     * If a recovery for the same track is already running, waits for it and reuses its result.
     * Returns null if it can't be recovered (offline, no Spotify id, all sources failed).
     * [startNow]: the listener is waiting for this song, so a stream starts from the network like
     * any tapped song and its file is saved behind it.
     */
    private suspend fun recoverMissingAudio(track: Track, pinnedUuids: Set<String>, startNow: Boolean = false): Track? {
        val spotifyId = track.spotifyId ?: return null
        val timeoutMs = if (track.isStream) 30_000L else 120_000L
        if (!audioBeingRecovered.add(track.uuid)) {
            kotlinx.coroutines.withTimeoutOrNull(timeoutMs.milliseconds) {
                while (track.uuid in audioBeingRecovered) delay(250.milliseconds)
            }
            return withContext(Dispatchers.IO) {
                database.trackDao().getTrackByUuid(track.uuid)?.toTrack()
            }?.takeIf { !isLocalAudioMissing(it) }
        }
        return try {
            withContext(Dispatchers.IO) {
                kotlinx.coroutines.withTimeout(timeoutMs.milliseconds) {
                    val song = SpotifyApi.spotifyTrackToSong(SpotifyApi.getTrack(spotifyId))
                    val refreshed = if (track.isStream && startNow) {
                        streamNow(song, track.uuid, pinnedUuids + track.uuid)
                    } else if (track.isStream) {
                        // Lyrics load when the song starts playing.
                        musicService.streamTrack(
                            song,
                            preferredUuid = track.uuid,
                            pinnedUuids = pinnedUuids + track.uuid,
                            fetchLyricsSynchronously = false,
                            fetchYtVideoIdSynchronously = track.ytVideoId.isNullOrBlank()
                        ).also { database.trackDao().insertTrack(it.toEntity()) }
                    } else {
                        // smartDownloadAndIndex re-downloads into the existing record when its file is gone
                        musicService.smartDownloadAndIndex(song)
                    }
                    if (isLocalAudioMissing(refreshed)) throw java.io.IOException("Re-fetched audio still missing")
                    Log.d(tag, "Re-fetched missing audio for '${track.title}' (stream=${track.isStream})")
                    refreshed
                }
            }
        } catch (e: Exception) {
            Log.w(tag, "Failed to re-fetch audio for '${track.title}': ${e.message}")
            null
        } finally {
            audioBeingRecovered.remove(track.uuid)
        }
    }

    private suspend fun streamNow(song: SpotdownSong, uuid: String, pinnedUuids: Set<String>): Track =
        musicService.streamTrackInstant(
            requested = song,
            pinnedUuids = pinnedUuids,
            preferredUuid = uuid,
            // The player gets the connection first.
            awaitCacheStart = { id ->
                combine(currentTrackIdFlow, isPlayingFlow) { current, playing -> current == id && playing }.first { it }
            },
            onLocalFileReady = { completed ->
                val local = withContext(Dispatchers.IO) {
                    database.withTransaction {
                        val latest = database.trackDao().getTrackByUuid(completed.uuid)?.toTrack() ?: completed
                        mergeCompletedStream(completed, latest).also { database.trackDao().insertTrack(it.toEntity()) }
                    }
                }
                replaceTrackInQueue(local.uuid, local, seamlessIfPlaying = true)
                queueManager.replaceTrackInQueue(local.uuid, local)
            }
        ).also { database.trackDao().insertTrack(it.toEntity()) }

    /**
     * The current item's audio file is gone (ENOENT, or a generic I/O error after a cache clear):
     * re-fetch it and resume in place; skip only if that fails. Must be called on the main thread.
     */
    private fun recoverMissingCurrentAudio() {
        val missingId = controller?.currentMediaItem?.mediaId
        val queueUuids = controller?.let { ctrl ->
            (0 until ctrl.mediaItemCount).map { ctrl.getMediaItemAt(it).mediaId }.toSet()
        } ?: emptySet()
        Log.w(tag, "Track file not found for $missingId, trying re-download")

        scope.launch {
            // Audio file evicted/deleted/cleared: re-download it and resume in place
            val track = missingId?.let {
                try {
                    database.trackDao().getTrackByUuid(it)?.toTrack()
                } catch (_: Exception) {
                    null
                }
            }
            val refreshed = if (track != null) {
                recoverMissingAudio(track, queueUuids, startNow = true)
            } else null

            withContext(Dispatchers.Main) {
                val ctrl = controller ?: return@withContext
                if (refreshed != null && missingId != null && ctrl.currentMediaItem?.mediaId == missingId &&
                    replaceTrackInQueue(missingId, refreshed)
                ) {
                    ctrl.prepare()
                    ctrl.play()
                    return@withContext
                }
                Log.w(tag, "Could not recover $missingId, skipping to next track")
                if (ctrl.currentMediaItem?.mediaId != missingId) return@withContext
                if (ctrl.hasNextMediaItem()) {
                    ctrl.seekToNext()
                    ctrl.prepare()
                    ctrl.play()
                } else {
                    // No next track, stop playback
                    ctrl.stop()
                    Log.d(tag, "No next track available, stopping playback")
                }
            }
        }
    }

    /**
     * Look-ahead check: for the current + next few queue items, re-download any song whose audio
     * file was deleted (evicted, purged or cleared by the user/OS) so it's ready before the song
     * arrives instead of failing with ENOENT.
     * Must be called on the main thread (reads the controller).
     */
    private fun validateUpcomingStreams() {
        val ctrl = controller ?: return
        val count = ctrl.mediaItemCount
        if (count == 0) return
        val start = ctrl.currentMediaItemIndex.coerceAtLeast(0)
        val queueUuids = (0 until count).map { ctrl.getMediaItemAt(it).mediaId }.toSet()
        val upcoming = (start until minOf(count, start + 1 + upcomingValidationWindow))
            .map { ctrl.getMediaItemAt(it).mediaId }
        scope.launch {
            for (uuid in upcoming) {
                val track = try {
                    database.trackDao().getTrackByUuid(uuid)?.toTrack()
                } catch (_: Exception) {
                    null
                } ?: continue
                if (!isLocalAudioMissing(track)) continue
                Log.d(tag, "Upcoming audio file missing for '${track.title}', re-downloading ahead of playback")
                // Asked now, not above: a new queue gets here just before it is told to play.
                val waiting = withContext(Dispatchers.Main) {
                    controller?.let { it.playWhenReady && it.currentMediaItem?.mediaId == uuid } == true
                }
                val refreshed = recoverMissingAudio(track, queueUuids, startNow = waiting) ?: continue
                withContext(Dispatchers.Main) { replaceTrackInQueue(uuid, refreshed) }
            }
        }
    }

    /**
     * Helper function to create validated MediaItem with artwork checking
     */
    @OptIn(UnstableApi::class)
    private fun createValidatedMediaItem(t: Track): MediaItem? {
        val track = t.withStreamPath(context.filesDir)
        if (track.localUri == null) return null

        val metadataBuilder = MediaMetadata.Builder()
            .setTitle(track.title)
            .setArtist(track.artist)
            // Lets normalization treat an album played in order as one (album gain).
            .setExtras(track.albumSpotifyId?.let { android.os.Bundle().apply { putString(BoostAudioProcessor.EXTRA_ALBUM_KEY, it) } })

        PlaybackService.applyArtwork(metadataBuilder, track.thumbnailUri)

        return MediaItem.Builder()
            .setMediaId(track.uuid)
            .setUri(track.localUri)
            .setMediaMetadata(metadataBuilder.build())
            .let { PlaybackService.applyStreamHints(it, track.localUri) }
            .build()
    }

    @OptIn(UnstableApi::class)
    fun initialize() {
        if (controllerFuture == null) {
            val sessionToken =
                SessionToken(context, ComponentName(context, PlaybackService::class.java))
            controllerFuture = MediaController.Builder(context, sessionToken).buildAsync()
            controllerFuture?.addListener(
                {
                    controller = controllerFuture?.get()
                    Log.d(tag, "MediaController connected to PlaybackService")

                    // Immediately sync UI with current background state
                    controller?.let { ctrl ->
                        _isPlaying.value = ctrl.isPlaying
                        val count = ctrl.mediaItemCount
                        val currentQueue =
                            (0 until count).map { i -> ctrl.getMediaItemAt(i).mediaId }
                        _queueFlow.value = currentQueue
                        _currentQueueIndex.value = ctrl.currentMediaItemIndex
                        _currentTrackId.value = ctrl.currentMediaItem?.mediaId
                    }

                    // Add a Player.Listener on the controller's underlying player
                    playerListener = object : Player.Listener {
                        override fun onTimelineChanged(
                            timeline: androidx.media3.common.Timeline,
                            reason: Int
                        ) {
                            super.onTimelineChanged(timeline, reason)
                            // Update queue flow when timeline changes (add/remove/move)
                            controller?.let { ctrl ->
                                val count = ctrl.mediaItemCount
                                val newScan = (0 until count).map { i ->
                                    ctrl.getMediaItemAt(i).mediaId
                                }
                                _queueFlow.value = newScan

                                // Also update queue index as it might have shifted
                                val currentIndex = ctrl.currentMediaItemIndex
                                if (currentIndex != _currentQueueIndex.value) {
                                    _currentQueueIndex.value = currentIndex
                                }

                                Log.d(
                                    tag,
                                    "Timeline changed (reason=$reason), updated queue flow with ${newScan.size} items"
                                )
                            }
                        }

                        override fun onIsPlayingChanged(isPlaying: Boolean) {
                            _isPlaying.value = isPlaying
                            Log.d(tag, "PlayerListener onIsPlayingChanged: $isPlaying")
                        }

                        override fun onPlaybackStateChanged(playbackState: Int) {
                            Log.d(tag, "PlayerListener playbackStateChanged: $playbackState")
                            if (playbackState == Player.STATE_READY || playbackState == Player.STATE_ENDED) {
                                savePlaybackState()
                            }
                        }

                        override fun onPlayerErrorChanged(error: androidx.media3.common.PlaybackException?) {
                            if (error != null) {
                                Log.e(tag, "Player error: ${error.message}", error)

                                // Check if it's a file not found error (deleted track)
                                val errorMessage = error.message ?: ""
                                val causeMessage = error.cause?.message ?: ""

                                if (error.errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ||
                                    errorMessage.contains("ENOENT") ||
                                    errorMessage.contains("FileNotFoundException") ||
                                    errorMessage.contains("No such file or directory") ||
                                    causeMessage.contains("ENOENT") ||
                                    causeMessage.contains("FileNotFoundException")
                                ) {

                                    recoverMissingCurrentAudio()

                                } else if (
                                    error.errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS &&
                                    (causeMessage.contains("429") || errorMessage.contains("429"))
                                ) {
                                    // Rate limited (the backend or a fallback source): wait a moment and retry
                                    // once per song instead of looping; the response's Retry-After isn't visible here.
                                    val trackId = controller?.currentMediaItem?.mediaId ?: return
                                    if (retriedAfter429.add(trackId)) {
                                        Log.w(tag, "HTTP 429 for track $trackId, retrying once in 5 s")
                                        scope.launch {
                                            delay(5_000.milliseconds)
                                            withContext(Dispatchers.Main) {
                                                controller?.takeIf { it.currentMediaItem?.mediaId == trackId }?.prepare()
                                            }
                                        }
                                    }
                                } else if (
                                    error.errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS &&
                                    (causeMessage.contains("403") || errorMessage.contains("403") ||
                                        // A failed progressive stream answers 404 and is never restarted: prepare again.
                                        ((causeMessage.contains("404") || errorMessage.contains("404")) &&
                                            com.example.juke.network.JukesApi.isStreamPlaylist(
                                                controller?.currentMediaItem?.localConfiguration?.uri?.toString())))
                                ) {
                                    val trackId = controller?.currentMediaItem?.mediaId ?: return
                                    Log.w(
                                        tag,
                                        "Stream URL expired (403) or stream failed (404) for track $trackId, refreshing..."
                                    )

                                    scope.launch {
                                        try {
                                            val trackEntity =
                                                database.trackDao().getTrackByUuid(trackId)
                                            val track = trackEntity?.toTrack()

                                            if (track == null) {
                                                Log.w(
                                                    tag,
                                                    "Cannot handle 403: track $trackId not found in DB — skipping"
                                                )
                                                withContext(Dispatchers.Main) {
                                                    controller?.let { ctrl ->
                                                        if (ctrl.hasNextMediaItem()) {
                                                            ctrl.seekToNext()
                                                            ctrl.prepare()
                                                            ctrl.play()
                                                        } else ctrl.stop()
                                                    }
                                                }
                                                return@launch
                                            }

                                            if (!track.isStream) {
                                                // ──────────────────────────────────────────────────────────
                                                // NON-STREAM track: the file was supposed to be local/
                                                // downloaded but it 403'd (file missing or remote URL
                                                // expired). Re-fetch from Spotify if online, else skip.
                                                // ──────────────────────────────────────────────────────────
                                                Log.w(
                                                    tag,
                                                    "Non-stream track '${track.title}' got 403 (file missing?). " +
                                                            "spotifyId=${track.spotifyId}"
                                                )

                                                val isOffline = run {
                                                    val cm =
                                                        context.getSystemService(Context.CONNECTIVITY_SERVICE)
                                                                as android.net.ConnectivityManager
                                                    val network = cm.activeNetwork
                                                    val caps =
                                                        if (network != null) cm.getNetworkCapabilities(
                                                            network
                                                        ) else null
                                                    caps == null || !caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
                                                }
                                                if (isOffline) {
                                                    // Offline — can't re-download, skip gracefully
                                                    Log.w(
                                                        tag,
                                                        "Device offline — skipping '${track.title}'"
                                                    )
                                                    withContext(Dispatchers.Main) {
                                                        controller?.let { ctrl ->
                                                            if (ctrl.hasNextMediaItem()) {
                                                                ctrl.seekToNext()
                                                                ctrl.prepare()
                                                                ctrl.play()
                                                            } else ctrl.stop()
                                                        }
                                                    }
                                                    return@launch
                                                }

                                                if (track.spotifyId == null) {
                                                    Log.w(
                                                        tag,
                                                        "No spotifyId for '${track.title}' — skipping"
                                                    )
                                                    withContext(Dispatchers.Main) {
                                                        controller?.let { ctrl ->
                                                            if (ctrl.hasNextMediaItem()) {
                                                                ctrl.seekToNext()
                                                                ctrl.prepare()
                                                                ctrl.play()
                                                            } else ctrl.stop()
                                                        }
                                                    }
                                                    return@launch
                                                }

                                                try {
                                                    Log.d(
                                                        tag,
                                                        "Re-downloading '${track.title}' (spotifyId=${track.spotifyId})"
                                                    )
                                                    val song = SpotifyApi.spotifyTrackToSong(
                                                        SpotifyApi.getTrack(track.spotifyId)
                                                    )
                                                    val redownloadedTrack =
                                                        musicService.smartDownloadAndIndex(song)
                                                    Log.d(
                                                        tag,
                                                        "Re-downloaded '${track.title}' successfully"
                                                    )

                                                    withContext(Dispatchers.Main) {
                                                        replaceTrackInQueue(
                                                            track.uuid,
                                                            redownloadedTrack
                                                        )
                                                        controller?.prepare()
                                                        controller?.play()
                                                    }
                                                } catch (downloadEx: Exception) {
                                                    Log.e(
                                                        tag,
                                                        "Re-download failed for '${track.title}': ${downloadEx.message}"
                                                    )
                                                    withContext(Dispatchers.Main) {
                                                        controller?.let { ctrl ->
                                                            if (ctrl.hasNextMediaItem()) {
                                                                ctrl.seekToNext()
                                                                ctrl.prepare()
                                                                ctrl.play()
                                                            } else ctrl.stop()
                                                        }
                                                    }
                                                }
                                                return@launch
                                            }

                                            // ──────────────────────────────────────────────────────────
                                            // STREAM track: refresh the expired URL, then optionally
                                            // promote to a local download if it belongs to a playlist.
                                            // ──────────────────────────────────────────────────────────
                                            if (track.spotifyId == null) {
                                                Log.w(
                                                    tag,
                                                    "Cannot refresh stream: missing spotifyId for '${track.title}' — skipping"
                                                )
                                                withContext(Dispatchers.Main) {
                                                    controller?.let { ctrl ->
                                                        if (ctrl.hasNextMediaItem()) {
                                                            ctrl.seekToNext()
                                                            ctrl.prepare()
                                                            ctrl.play()
                                                        } else ctrl.stop()
                                                    }
                                                }
                                                return@launch
                                            }

                                            val refreshedSong = SpotifyApi.spotifyTrackToSong(
                                                SpotifyApi.getTrack(track.spotifyId)
                                            )
                                            val refreshedTrack = musicService.streamTrack(
                                                refreshedSong,
                                                preferredUuid = track.uuid,
                                                fetchLyricsSynchronously = false,
                                                fetchYtVideoIdSynchronously = track.ytVideoId.isNullOrBlank()
                                            )
                                            Log.d(
                                                tag,
                                                "Rebuilt Spotmate stream file for ${track.title}"
                                            )

                                            // Swap the media item in the queue and resume (must be on main thread)
                                            withContext(Dispatchers.Main) {
                                                replaceTrackInQueue(track.uuid, refreshedTrack)
                                                controller?.prepare()
                                                controller?.play()
                                            }

                                            // If this track belongs to a playlist, promote it to a
                                            // local download in the background so it's offline-ready
                                            val playlists = database.playlistDao()
                                                .getPlaylistsForTrack(track.uuid)
                                            if (playlists.isNotEmpty()) {
                                                Log.d(
                                                    tag,
                                                    "Track is in ${playlists.size} playlist(s) — scheduling background download"
                                                )
                                                scope.launch {
                                                    try {
                                                        val downloadedTrack =
                                                            musicService.promoteStreamToDownload(
                                                                refreshedTrack
                                                            )
                                                        withContext(Dispatchers.Main) {
                                                            replaceTrackInQueue(
                                                                track.uuid,
                                                                downloadedTrack
                                                            )
                                                        }
                                                        Log.d(
                                                            tag,
                                                            "Promoted stream to download: ${downloadedTrack.title}"
                                                        )
                                                    } catch (e: Exception) {
                                                        Log.e(
                                                            tag,
                                                            "Background download after stream refresh failed: ${e.message}"
                                                        )
                                                    }
                                                }
                                            }
                                        } catch (e: Exception) {
                                            Log.e(
                                                tag,
                                                "Failed to handle 403 for track $trackId: ${e.message}",
                                                e
                                            )
                                            // Fall back to skipping to the next track
                                            withContext(Dispatchers.Main) {
                                                controller?.let { ctrl ->
                                                    if (ctrl.hasNextMediaItem()) {
                                                        ctrl.seekToNext()
                                                        ctrl.prepare()
                                                        ctrl.play()
                                                    } else {
                                                        ctrl.stop()
                                                    }
                                                }
                                            }
                                        }
                                    }
                                } else {
                                    val trackId = controller?.currentMediaItem?.mediaId ?: return

                                    scope.launch {
                                        try {
                                            val trackEntity =
                                                database.trackDao().getTrackByUuid(trackId)
                                            val track = trackEntity?.toTrack() ?: return@launch

                                            // Some cache/storage clears surface as generic I/O errors
                                            // rather than ENOENT; recover any track whose file is gone.
                                            if (isLocalAudioMissing(track)) {
                                                Log.w(tag, "Source error with missing audio file for '${track.title}', recovering")
                                                withContext(Dispatchers.Main) { recoverMissingCurrentAudio() }
                                                return@launch
                                            }

                                            if (!track.isStream || track.spotifyId == null) {
                                                return@launch
                                            }

                                            val attempts =
                                                (streamRecoveryAttempts[trackId] ?: 0) + 1
                                            if (attempts > maxStreamRecoveryAttempts) {
                                                Log.w(
                                                    tag,
                                                    "Stream recovery exceeded for ${track.title}, skipping to next"
                                                )
                                                withContext(Dispatchers.Main) {
                                                    controller?.let { ctrl ->
                                                        if (ctrl.hasNextMediaItem()) {
                                                            ctrl.seekToNext()
                                                            ctrl.prepare()
                                                            ctrl.play()
                                                        } else {
                                                            ctrl.stop()
                                                        }
                                                    }
                                                }
                                                return@launch
                                            }

                                            streamRecoveryAttempts[trackId] = attempts
                                            AnalyticsManager.log(EventType.STREAM_RECOVERY, mapOf(EventProperty.ATTEMPT to attempts))
                                            Log.w(
                                                tag,
                                                "Recovering stream after source error for ${track.title} (attempt $attempts/$maxStreamRecoveryAttempts)"
                                            )

                                            val refreshedSong = SpotifyApi.spotifyTrackToSong(
                                                SpotifyApi.getTrack(track.spotifyId)
                                            )
                                            val refreshedTrack = musicService.streamTrack(
                                                refreshedSong,
                                                preferredUuid = track.uuid,
                                                fetchLyricsSynchronously = false,
                                                fetchYtVideoIdSynchronously = track.ytVideoId.isNullOrBlank()
                                            )

                                            withContext(Dispatchers.Main) {
                                                replaceTrackInQueue(track.uuid, refreshedTrack)
                                                controller?.prepare()
                                                controller?.play()
                                            }
                                        } catch (recoveryEx: Exception) {
                                            Log.e(
                                                tag,
                                                "Generic stream recovery failed: ${recoveryEx.message}",
                                                recoveryEx
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                            streamSeekHandoff.trackChanged(mediaItem?.mediaId)
                            mediaItem?.let { item ->
                                val trackId = item.mediaId
                                _currentTrackId.value = trackId
                                streamRecoveryAttempts.remove(trackId)

                                // Update the queue index immediately
                                val currentIndex = controller?.currentMediaItemIndex ?: 0
                                _currentQueueIndex.value = currentIndex

                                Log.d(tag, "Media item transition: $trackId at index $currentIndex")
                                savePlaybackState()

                                // Save queue structure to persist auto-added songs
                                scope.launch {
                                    saveQueueStructure()
                                }

                                // Re-download evicted stream files for the next few songs ahead of time
                                validateUpcomingStreams()
                            }
                        }

                        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                            // ExoPlayer's native shuffle is never intentionally enabled.
                            // Shuffle is handled by pre-shuffling the track list before setQueue.
                            Log.d(tag, "Shuffle mode changed (internal): $shuffleModeEnabled")
                        }

                        override fun onRepeatModeChanged(repeatMode: Int) {
                            _repeatMode.value = repeatMode
                            Log.d(tag, "Repeat mode changed: $repeatMode")
                        }
                    }
                    try {
                        controller?.addListener(playerListener!!)
                    } catch (e: Exception) {
                        Log.w(tag, "Failed to add player listener: ${e.message}")
                    }

                    // Start a small polling loop as a fallback to ensure external changes
                    scope.launch {
                        var last = _isPlaying.value
                        while (controller != null) {
                            try {
                                val playing = withContext(Dispatchers.Main) {
                                    controller?.isPlaying == true
                                }

                                if (playing != last) {
                                    _isPlaying.value = playing
                                    Log.d(tag, "Polled controller isPlaying: $playing")
                                    last = playing
                                }

                                // Also poll index to ensure sync
                                val currentIndex = withContext(Dispatchers.Main) {
                                    controller?.currentMediaItemIndex ?: 0
                                }
                                if (currentIndex != _currentQueueIndex.value) {
                                    _currentQueueIndex.value = currentIndex
                                    Log.d(tag, "Polled controller index updated: $currentIndex")
                                }

                                // Save position every 5 seconds when playing
                                if (playing) {
                                    withContext(Dispatchers.Main) {
                                        savePlaybackState()
                                    }
                                }
                                delay(5000.milliseconds)
                            } catch (e: Exception) {
                                Log.w(tag, "Polling loop error: ${e.message}")
                                break
                            }
                        }
                    }

                    // Restore saved playback state if exists
                    scope.launch {
                        restorePlaybackState()
                    }
                },
                MoreExecutors.directExecutor()
            )

            Log.d(tag, "PlaybackManager initialized")
        }
    }

    fun playTrack(track: Track) {
        com.example.juke.viewmodels.PlayContext.pickedOn = com.example.juke.viewmodels.PlayContext.screen
        val mediaItem = createValidatedMediaItem(track)
        if (mediaItem == null) {
            Log.e(tag, "Cannot play track without local URI")
            return
        }

        initialize()
        _isShuffleEnabled.value = false

        controller?.apply {
            setMediaItem(mediaItem)
            prepare()
            play()
        }

        // Emit the current track ID
        _currentTrackId.value = track.uuid
        _currentQueueIndex.value = 0

        Log.d(tag, "Playing track: ${track.title}")
    }

    @OptIn(UnstableApi::class)
    fun setQueue(
        tracks: List<Track>,
        startIndex: Int = 0,
        startPositionMs: Long = C.TIME_UNSET,
        keepShuffleMode: Boolean = false
    ) {
        com.example.juke.viewmodels.PlayContext.pickedOn = com.example.juke.viewmodels.PlayContext.screen
        initialize()

        if (!keepShuffleMode) {
            _isShuffleEnabled.value = false
        }

        // Emit the initial track ID right away so the UI reacts instantly.
        tracks.getOrNull(startIndex)?.let { startTrack ->
            _currentTrackId.value = startTrack.uuid
            _currentQueueIndex.value = startIndex
        }

        // Cache eviction and per-track file validation hit the disk, so they run off the main
        // thread; only the controller calls hop back. The queue dispatcher is serial, so
        // back-to-back queue operations still apply in the order they were requested.
        queueScope.launch {
            // Clear all disk cache when a brand-new queue/song is played
            PlaybackService.StreamCacheManager.clearAllCache()

            val mediaItems = tracks.mapNotNull { track -> createValidatedMediaItem(track) }

            withContext(Dispatchers.Main) {
                controller?.apply {
                    // When starting a fresh queue the caller is responsible for ordering the tracks
                    // (pre-shuffling in Kotlin when shuffle is on). Disabling ExoPlayer's own shuffle
                    // prevents double-shuffling where ExoPlayer would override the intended playback
                    // order with its own random permutation, causing auto-advance to skip to the
                    // wrong track when a song ends naturally.
                    if (!keepShuffleMode) {
                        shuffleModeEnabled = false
                    }
                    setMediaItems(mediaItems, startIndex, startPositionMs)
                    prepare()
                    play()
                }
            }

            Log.d(
                tag,
                "Queue set with ${mediaItems.size} tracks, starting at index $startIndex pos $startPositionMs"
            )

            // Save queue to preferences
            saveQueueStructure()
        }
    }

    /**
     * Add tracks to the end of the current queue without interrupting playback.
     *
     * @param tracks Tracks to add
     */
    fun addToQueue(tracks: List<Track>, allowDuplicates: Boolean = false) {
        initialize()

        queueScope.launch {
            val mediaItems = tracks.mapNotNull { track -> createValidatedMediaItem(track) }
            if (mediaItems.isEmpty()) return@launch

            val added = withContext(Dispatchers.Main) {
                val ctrl = controller ?: return@withContext 0
                // Never queue a song the player already holds (a late or repeated add), unless the
                // listener asked for a second copy.
                val queued = (0 until ctrl.mediaItemCount).mapTo(HashSet()) { ctrl.getMediaItemAt(it).mediaId }
                val fresh = if (allowDuplicates) mediaItems else mediaItems.filter { queued.add(it.mediaId) }
                if (fresh.isNotEmpty()) ctrl.addMediaItems(fresh)
                fresh.size
            }
            Log.d(tag, "Added $added of ${mediaItems.size} tracks to queue")

            // Save updated queue structure
            saveQueueStructure()
        }
    }

    /**
     * Put [track] right after the playing song. A song already in the queue gets a second entry
     * (the listener's "play next" copy); the original keeps its place.
     */
    suspend fun insertNext(track: Track): Boolean {
        initialize()
        val item = withContext(Dispatchers.IO) { createValidatedMediaItem(track) } ?: return false
        val ctrl = controller ?: return false
        val at = (ctrl.currentMediaItemIndex + 1).coerceIn(0, ctrl.mediaItemCount)
        ctrl.addMediaItem(at, item)
        Log.d(tag, "Play next: ${track.title} at index $at")
        scope.launch { saveQueueStructure() }
        return true
    }

    /** Moves or inserts library songs using the timeline API without clearing cache or resuming pause. */
    suspend fun placeLibraryTracks(tracks: List<Track>, next: Boolean): Boolean {
        val currentId = controller?.currentMediaItem?.mediaId
        val incoming = tracks.distinctBy { it.uuid }.filterNot { it.uuid == currentId }
        // File validation per track runs off the main thread; only timeline edits happen on it.
        val items = withContext(Dispatchers.IO) {
            incoming.map { createValidatedMediaItem(it) ?: return@withContext null }
        } ?: return false
        if (items.isEmpty()) return false
        val ctrl = controller ?: return false
        incoming.zip(items).forEachIndexed { placed, (track, item) ->
            val matches = (0 until ctrl.mediaItemCount).filter { ctrl.getMediaItemAt(it).mediaId == track.uuid }
            // Clean up duplicates left by earlier queue insertions without touching the current item.
            matches.drop(1).asReversed().forEach { ctrl.removeMediaItem(it) }
            val existing = (0 until ctrl.mediaItemCount).firstOrNull { ctrl.getMediaItemAt(it).mediaId == track.uuid }
            val target = if (next) (ctrl.currentMediaItemIndex + 1 + placed).coerceIn(0, ctrl.mediaItemCount)
                else ctrl.mediaItemCount
            if (existing == null) ctrl.addMediaItem(target, item)
            else {
                val destination = (if (existing < target) target - 1 else target)
                    .coerceIn(0, ctrl.mediaItemCount - 1)
                if (existing != destination) ctrl.moveMediaItem(existing, destination)
            }
        }
        scope.launch { saveQueueStructure() }
        return true
    }

    fun setPlaybackSpeed(speed: Float) {
        controller?.setPlaybackSpeed(speed)
    }

    /** Set by the Jam while it drives this player, so its own commands aren't re-routed back to the room. */
    @Volatile var jamApplying = false

    fun togglePlayPause() {
        if (!jamApplying && JamControls.togglePlayPause()) return // in a Jam the room plays/pauses
        controller?.let {
            if (it.isPlaying) {
                it.pause()
                Log.d(tag, "Paused")
            } else {
                it.play()
                Log.d(tag, "Playing")
            }
        }
    }

    private fun runTrackChangePreservingPlayState(action: (Player) -> Unit) {
        controller?.let { ctrl ->
            val shouldPlayWhenReady = ctrl.playWhenReady
            action(ctrl)
            ctrl.playWhenReady = shouldPlayWhenReady
        }
    }

    private fun runTrackChangeStartingPlaybackIfTrackChanged(action: (Player) -> Unit) {
        controller?.let { ctrl ->
            val startingIndex = ctrl.currentMediaItemIndex
            action(ctrl)
            if (ctrl.currentMediaItemIndex != startingIndex) {
                ctrl.play()
            }
        }
    }

    fun shouldResumeAfterTrackChange(): Boolean {
        return controller?.playWhenReady ?: _isPlaying.value
    }

    fun skipToNext() {
        if (!jamApplying && JamControls.next()) return
        runTrackChangeStartingPlaybackIfTrackChanged { it.seekToNext() }
        Log.d(tag, "Skip to next")
    }

    fun skipToPrevious() {
        if (!jamApplying && JamControls.previous()) return
        runTrackChangeStartingPlaybackIfTrackChanged {
            if (it.currentPosition > 3000) {
                it.seekTo(0)
            } else {
                it.seekToPrevious()
            }
        }
        Log.d(tag, "Skip to previous")
    }

    fun toggleShuffle() {
        val isNowEnabled = !_isShuffleEnabled.value
        _isShuffleEnabled.value = isNowEnabled

        if (!isNowEnabled) {
            Log.d(tag, "Shuffle disabled")
            return
        }

        var reordered = false
        controller?.let { ctrl ->
            val totalItems = ctrl.mediaItemCount
            val firstShuffleIndex = ctrl.currentMediaItemIndex + 1

            if (firstShuffleIndex in 1 until totalItems) {
                val shuffledIds = (firstShuffleIndex until totalItems)
                    .map { ctrl.getMediaItemAt(it).mediaId }
                    .shuffled()

                shuffledIds.forEachIndexed { offset, mediaId ->
                    val targetIndex = firstShuffleIndex + offset
                    var sourceIndex = targetIndex

                    while (
                        sourceIndex < ctrl.mediaItemCount &&
                        ctrl.getMediaItemAt(sourceIndex).mediaId != mediaId
                    ) {
                        sourceIndex++
                    }

                    if (sourceIndex < ctrl.mediaItemCount && sourceIndex != targetIndex) {
                        ctrl.moveMediaItem(sourceIndex, targetIndex)
                        reordered = true
                    }
                }
            }
        }

        if (reordered) {
            scope.launch {
                saveQueueStructure()
            }
        }

        Log.d(tag, if (reordered) "Shuffle enabled" else "Shuffle enabled (nothing to reorder)")
    }

    fun toggleRepeatMode() {
        controller?.let {
            val nextMode = when (it.repeatMode) {
                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ONE
                Player.REPEAT_MODE_ONE -> Player.REPEAT_MODE_ALL
                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_OFF
                else -> Player.REPEAT_MODE_OFF
            }
            it.repeatMode = nextMode
            _repeatMode.value = nextMode
            Log.d(tag, "Repeat mode toggled to: $nextMode")
        }
    }

    fun seekTo(positionMs: Long) {
        if (!jamApplying && JamControls.seekTo(positionMs)) return
        val ctrl = controller ?: return
        val item = ctrl.currentMediaItem ?: return
        val target = positionMs.coerceAtLeast(0)
        val remote = item.localConfiguration?.uri?.scheme in listOf("http", "https")
        if (remote) {
            val local = streamSeekHandoff.fileFor(item.mediaId)
            if (local != null && seekUsingLocalFile(ctrl, local, target)) return
            if (!ctrl.isCurrentMediaItemSeekable) {
                streamSeekHandoff.defer(item.mediaId, target)
                Log.d(tag, "Waiting for local stream file to seek to $target ms")
                return
            }
        }
        ctrl.seekTo(target)
        Log.d(tag, "Seeked to $target ms")
    }

    private fun seekUsingLocalFile(ctrl: MediaController, track: Track, positionMs: Long): Boolean {
        val path = track.localUri ?: return false
        if (path.startsWith("http") || !java.io.File(path).isFile) return false
        val replacement = createValidatedMediaItem(track) ?: return false
        val index = ctrl.currentMediaItemIndex
        if (index !in 0 until ctrl.mediaItemCount) return false
        val items = (0 until ctrl.mediaItemCount).map { i ->
            if (i == index) replacement else ctrl.getMediaItemAt(i)
        }
        val shouldPlay = ctrl.playWhenReady
        // Setting the initial position works even when the old HTTP item disallowed seek.
        ctrl.setMediaItems(items, index, positionMs)
        ctrl.prepare()
        ctrl.playWhenReady = shouldPlay
        Log.d(tag, "Switched stream to local file for seek to $positionMs ms")
        return true
    }

    fun seekToIndex(index: Int) {
        runTrackChangePreservingPlayState { it.seekTo(index, 0L) }
        Log.d(tag, "Seeked to index $index")
    }

    fun cachedAudioFile(url: String): java.io.File? = null // Media3 caches spans, not complete files

    fun bufferedAheadMs(): Long = controller?.totalBufferedDuration ?: 0L

    fun getCurrentPosition(): Long {
        return controller?.currentPosition ?: 0L
    }

    fun getDuration(): Long {
        return controller?.duration ?: 0L
    }

    /**
     * Shrinks the queue to only the currently playing item without stopping playback.
     *
     * Stream cache entries for removed items are explicitly evicted so a manual queue clear
     * (for example when switching modes) does not leave stale media on disk.
     */
    @OptIn(UnstableApi::class)
    fun keepOnlyCurrentTrack() {
        controller?.let { ctrl ->
            val currentIndex = ctrl.currentMediaItemIndex
            val totalItems = ctrl.mediaItemCount

            if (totalItems <= 1 || currentIndex < 0) return

            // Remove items after current track
            for (i in totalItems - 1 downTo currentIndex + 1) {
                // Clear disk cache for explicit queue clear (e.g. Radio mode)
                PlaybackService.StreamCacheManager.removeTrackCache(ctrl.getMediaItemAt(i).localConfiguration?.uri?.toString())
                ctrl.removeMediaItem(i)
            }

            // Remove items before current track
            for (i in currentIndex - 1 downTo 0) {
                // Clear disk cache for explicit queue clear
                PlaybackService.StreamCacheManager.removeTrackCache(ctrl.getMediaItemAt(i).localConfiguration?.uri?.toString())
                ctrl.removeMediaItem(i)
            }

            Log.d(tag, "Kept only current track at original index $currentIndex")

            // Update local state flows to reflect the new state immediately
            if (_currentQueueIndex.value != 0) {
                _currentQueueIndex.value = 0
            }

            scope.launch {
                saveQueueStructure()
            }
        }
    }

    /**
     * Remove a track from the queue by its media ID.
     *
     * @param mediaId The media ID of the track to remove
     * @return true if the track was removed, false otherwise
     */
    /**
     * Remove the entry at [index] (a song can be queued twice). Falls back to the first entry
     * with [mediaId] when the index is stale. The cached audio is kept while another copy remains.
     */
    @OptIn(UnstableApi::class)
    fun removeFromQueueAt(index: Int, mediaId: String): Boolean {
        val ctrl = controller ?: return false
        if (index !in 0 until ctrl.mediaItemCount || ctrl.getMediaItemAt(index).mediaId != mediaId) {
            return removeFromQueue(mediaId)
        }
        val copies = (0 until ctrl.mediaItemCount).count { ctrl.getMediaItemAt(it).mediaId == mediaId }
        if (copies <= 1) {
            PlaybackService.StreamCacheManager.removeTrackCache(ctrl.getMediaItemAt(index).localConfiguration?.uri?.toString())
        }
        ctrl.removeMediaItem(index)
        Log.d(tag, "Removed track $mediaId from queue at index $index")
        scope.launch { saveQueueStructure() }
        return true
    }

    @OptIn(UnstableApi::class)
    fun removeFromQueue(mediaId: String): Boolean {
        controller?.let { ctrl ->
            val index = (0 until ctrl.mediaItemCount).firstOrNull { i ->
                ctrl.getMediaItemAt(i).mediaId == mediaId
            } ?: return false

            // Clear cache when song is explicitly swiped/removed from queue
            PlaybackService.StreamCacheManager.removeTrackCache(ctrl.getMediaItemAt(index).localConfiguration?.uri?.toString())

            // Use playlist API to avoid full re-prepare and reduce playback hiccup
            ctrl.removeMediaItem(index)
            Log.d(tag, "Removed track $mediaId from queue at index $index")

            // Save updated queue structure
            scope.launch {
                saveQueueStructure()
            }
            return true
        }
        return false
    }

    /**
     * Replace a track in the queue with a new track (e.g., replacing streaming with downloaded version).
     * Useful for seamlessly transitioning from streaming to offline playback.
     *
     * @param oldMediaId The media ID of the track to replace
     * @param newTrack The new track to replace it with
     * @return true if the track was replaced, false otherwise
     */
    fun replaceTrackInQueue(
        oldMediaId: String,
        newTrack: Track,
        seamlessIfPlaying: Boolean = false,
        restartFromStart: Boolean = false
    ): Boolean {
        controller?.let { ctrl ->
            val index = (0 until ctrl.mediaItemCount).firstOrNull { i ->
                ctrl.getMediaItemAt(i).mediaId == oldMediaId
            } ?: return false

            val built = createValidatedMediaItem(newTrack)
            if (built == null) {
                Log.w(tag, "Cannot replace track without valid media item: ${newTrack.title}")
                return false
            }
            // A refetch writes the new audio to the same file, so the item would equal the old
            // one and Media3 would keep playing what it had open. A fresh cache key makes it a new
            // source the player actually reloads.
            val newMediaItem = if (restartFromStart) {
                built.buildUpon().setCustomCacheKey("${newTrack.uuid}#${System.currentTimeMillis()}").build()
            } else built

            val isCurrentTrack = ctrl.currentMediaItemIndex == index
            val currentPosition = if (isCurrentTrack && !restartFromStart) ctrl.currentPosition else 0L

            if (isCurrentTrack && seamlessIfPlaying && !restartFromStart) {
                // Keep seamless audio until a seek explicitly needs the completed local file.
                val pendingPosition = streamSeekHandoff.completed(newTrack)
                if (pendingPosition != null) {
                    seekUsingLocalFile(ctrl, newTrack, pendingPosition)
                } else {
                    Log.d(tag, "Deferred local stream handoff until user seeks: $oldMediaId")
                }
            } else {
                // Atomic replacement prevents the timeline "blip" that causes queue duplication
                ctrl.replaceMediaItem(index, newMediaItem)
                if (isCurrentTrack) {
                    ctrl.seekTo(index, currentPosition)
                    _currentTrackId.value = newTrack.uuid
                    _currentQueueIndex.value = index
                }
            }

            // A "play next" copy of the same song gets the new source too.
            (0 until ctrl.mediaItemCount)
                .filter { it != index && it != ctrl.currentMediaItemIndex && ctrl.getMediaItemAt(it).mediaId == oldMediaId }
                .forEach { ctrl.replaceMediaItem(it, newMediaItem) }

            Log.d(tag, "Replaced track $oldMediaId with ${newTrack.uuid} at index $index")

            // Save updated queue structure
            scope.launch {
                saveQueueStructure()
            }
            return true
        }
        return false
    }

    /**
     * Remove a deleted track from the queue to prevent playback errors.
     * Should be called when a track is deleted from the library.
     *
     * @param trackUuid UUID of the deleted track
     */
    @OptIn(UnstableApi::class)
    fun removeDeletedTrackFromQueue(trackUuid: String) {
        controller?.let { ctrl ->
            // Find all instances of this track in the queue
            val indicesToRemove = mutableListOf<Int>()
            for (i in 0 until ctrl.mediaItemCount) {
                if (ctrl.getMediaItemAt(i).mediaId == trackUuid) {
                    indicesToRemove.add(i)
                }
            }

            if (indicesToRemove.isEmpty()) {
                return
            }

            val currentIndex = ctrl.currentMediaItemIndex
            val isCurrentTrack = indicesToRemove.contains(currentIndex)

            // Remove from queue (remove in reverse order to maintain indices)
            indicesToRemove.sortedDescending().forEach { index ->
                PlaybackService.StreamCacheManager.removeTrackCache(ctrl.getMediaItemAt(index).localConfiguration?.uri?.toString())
                ctrl.removeMediaItem(index)
                Log.d(tag, "Removed deleted track from queue at index $index")
            }

            // If the deleted track was playing, skip to next
            if (isCurrentTrack) {
                Log.w(tag, "Deleted track was currently playing, skipping to next")
                if (ctrl.hasNextMediaItem()) {
                    ctrl.prepare()
                    ctrl.play()
                } else {
                    ctrl.stop()
                    _currentTrackId.value = null
                    Log.d(tag, "No next track available after deletion, stopping playback")
                }
            }

            // Save updated queue
            scope.launch {
                saveQueueStructure()
            }
        }
    }

    /**
     * Move a track to a new position in the queue.
     *
     * @param fromIndex Current index of the track
     * @param toIndex New index for the track
     * @return true if the move was successful, false otherwise
     */
    fun moveInQueue(fromIndex: Int, toIndex: Int): Boolean {
        controller?.let { ctrl ->
            if (fromIndex < 0 || fromIndex >= ctrl.mediaItemCount ||
                toIndex < 0 || toIndex >= ctrl.mediaItemCount
            ) {
                return false
            }

            // Use playlist move to minimize playback interruption
            ctrl.moveMediaItem(fromIndex, toIndex)
            Log.d(tag, "Moved track from index $fromIndex to $toIndex via playlist API")

            // Save updated queue structure
            scope.launch {
                saveQueueStructure()
            }
            return true
        }
        return false
    }

    /**
     * Start sleep timer that will pause playback after specified minutes.
     * @param minutes Duration in minutes
     */
    fun startSleepTimer(minutes: Int) {
        cancelSleepTimer()

        val durationMs = minutes * 60 * 1000L
        sleepTimerJob = scope.launch {
            var remaining = durationMs
            while (remaining > 0) {
                _sleepTimerRemaining.value = remaining
                delay(1000.milliseconds)
                remaining -= 1000
            }

            // Timer finished - pause playback
            _sleepTimerRemaining.value = null
            // MediaController must be called on its application (main) thread; scope runs on IO.
            withContext(Dispatchers.Main) { controller?.pause() }
            Log.d(tag, "Sleep timer finished - paused playback")
        }

        Log.d(tag, "Sleep timer started for $minutes minutes")
    }

    /**
     * Cancel active sleep timer.
     */
    fun cancelSleepTimer() {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        _sleepTimerRemaining.value = null
        Log.d(tag, "Sleep timer cancelled")
    }

    fun release() {
        cancelSleepTimer()
        savePlaybackState() // Save state before releasing
        MediaController.releaseFuture(controllerFuture ?: return)
        // remove player listener if attached
        try {
            playerListener?.let { controller?.removeListener(it) }
        } catch (_: Exception) {
        }
        playerListener = null
        controller = null
        controllerFuture = null
        Log.d(tag, "PlaybackManager released")
    }

    private fun savePlaybackState() {
        try {
            val position = controller?.currentPosition ?: 0L
            val currentIndex = controller?.currentMediaItemIndex ?: -1

            prefs.edit {
                putLong("playback_position", position)
                putInt("queue_start_index", currentIndex)
            }
            Log.d(tag, "Saved playback state: position=$position, index=$currentIndex")
        } catch (e: Exception) {
            Log.e(tag, "Failed to save playback state: ${e.message}")
        }
    }

    private suspend fun saveQueueStructure() {
        try {
            val trackIds = withContext(Dispatchers.Main) {
                val ctrl = controller ?: return@withContext emptyList()
                val count = ctrl.mediaItemCount
                (0 until count).map { i ->
                    ctrl.getMediaItemAt(i).mediaId
                }
            }

            if (trackIds.isEmpty()) return

            val idsString = trackIds.joinToString(",")
            val currentIndex =
                withContext(Dispatchers.Main) { controller?.currentMediaItemIndex ?: 0 }
            val currentPosition =
                withContext(Dispatchers.Main) { controller?.currentPosition ?: 0L }

            prefs.edit {
                putString("queue_track_ids", idsString)
                putInt("queue_start_index", currentIndex)
                putLong("playback_position", currentPosition)
                putBoolean("has_saved_state", true)
            }
            Log.d(tag, "Saved queue structure: ${trackIds.size} tracks")
        } catch (e: Exception) {
            Log.e(tag, "Failed to save queue structure: ${e.message}")
        }
    }

    private suspend fun restorePlaybackState() {
        try {
            if (!prefs.getBoolean("has_saved_state", false)) {
                Log.d(tag, "No saved playback state found")
                return
            }

            val trackIds = prefs.getString("queue_track_ids", "") ?: ""
            if (trackIds.isEmpty()) {
                Log.d(tag, "No saved queue found")
                return
            }

            val ids = trackIds.split(",")
            val savedIndex = prefs.getInt("queue_start_index", 0)
            val savedPosition = prefs.getLong("playback_position", 0L)

            // Phase 1: DB only, no network. Restoring must not wait on Spotify/stream lookups,
            // otherwise the last-playing track shows up minutes late (or clobbers new playback).
            val allTracks = withContext(Dispatchers.IO) {
                ids.mapNotNull { id ->
                    try {
                        database.trackDao().getTrackByUuid(id)?.toTrack()
                    } catch (e: Exception) {
                        Log.e(tag, "Failed to load track $id: ${e.message}")
                        null
                    }
                }
            }
            if (allTracks.isEmpty()) {
                Log.d(tag, "No tracks found in database for saved queue")
                return
            }

            val startIdx = savedIndex.coerceIn(0, allTracks.size - 1)
            var startPosition = savedPosition

            // Re-download ONLY the current track if its stream file was evicted (bounded wait).
            // Later songs are re-downloaded ahead of time by validateUpcomingStreams().
            val queueUuids = allTracks.map { it.uuid }.toSet()
            val current = allTracks[startIdx]
            val resolvedCurrent = if (isLocalAudioMissing(current)) {
                kotlinx.coroutines.withTimeoutOrNull(15_000L.milliseconds) {
                    recoverMissingAudio(current, queueUuids)
                }
            } else null

            // Missing-file tracks with a spotifyId stay in the queue (pointing at their expected
            // file path) so they're re-downloaded before they play; anything else unplayable is
            // dropped. Restore starts at the first on-disk track >= the saved index.
            val playable = ArrayList<Pair<Track, MediaItem>>()
            var restoredIdx = -1
            allTracks.forEachIndexed { i, t ->
                var track = if (i == startIdx && resolvedCurrent != null) resolvedCurrent else t
                val missing = isLocalAudioMissing(track)
                if (missing) {
                    if (track.spotifyId == null) return@forEachIndexed
                    if (track.localUri == null) {
                        // Point at where the re-fetch will write it; ENOENT there triggers recovery
                        val expected = if (track.isStream) "stream_files/${track.uuid}_stream.mp3"
                        else "music/${track.uuid}.mp3"
                        track = track.copy(localUri = java.io.File(context.filesDir, expected).absolutePath)
                    }
                }
                val item = createValidatedMediaItem(track) ?: return@forEachIndexed
                if (!missing && restoredIdx < 0 && i >= startIdx) {
                    restoredIdx = playable.size
                    if (i != startIdx) startPosition = 0L
                }
                playable += track to item
            }

            if (playable.isEmpty() || restoredIdx < 0) {
                Log.d(tag, "No playable media items could be created from saved queue")
                return
            }
            val tracks = playable.map { it.first }
            val mediaItems = playable.map { it.second }

            Log.d(
                tag,
                "Restoring playback state: ${tracks.size} tracks, index=$restoredIdx, position=$startPosition"
            )

            // MediaController methods must be called on main thread
            withContext(Dispatchers.Main) {
                val ctrl = controller
                // The user started something new while we were loading: don't clobber it.
                if (ctrl == null || ctrl.mediaItemCount > 0 || ctrl.isPlaying) {
                    Log.d(tag, "Playback already started, skipping queue restore")
                    return@withContext
                }
                ctrl.setMediaItems(mediaItems, restoredIdx, startPosition)
                ctrl.prepare()
                // Don't auto-play, just prepare to paused state

                _currentTrackId.value = tracks[restoredIdx].uuid
                _currentQueueIndex.value = restoredIdx

                // QueueManager treats index 0 as "current track"; earlier songs were already played.
                queueManager.updateHistory(tracks.take(restoredIdx))
                queueManager.initializeQueue(tracks.drop(restoredIdx), preserveHistory = true)

                _hasRestoredState.value = true
                Log.d(tag, "Playback state restored successfully")
                validateUpcomingStreams()
            }

        } catch (e: Exception) {
            Log.e(tag, "Failed to restore playback state: ${e.message}", e)
        }
    }
}

/**
 * A stream song whose file was evicted has no localUri. Point it at where the re-fetch writes it (by Spotify id)
 * instead of dropping it from the queue; the player's missing-file recovery fetches it when it gets there.
 */
private fun Track.withStreamPath(filesDir: java.io.File): Track =
    if (localUri == null && isStream && spotifyId != null) copy(localUri = java.io.File(filesDir, "stream_files/${uuid}_stream.mp3").absolutePath) else this
