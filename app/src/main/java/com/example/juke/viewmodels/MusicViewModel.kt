package com.example.juke.viewmodels

import com.example.juke.utils.FollowedArtists
import com.example.juke.services.Variety
import com.example.juke.cleanup.buildCleanupSongs
import com.example.juke.cleanup.CleanupSong
import com.example.juke.network.userMessage

import android.app.Application
import android.util.Log
import android.widget.Toast
import androidx.compose.ui.graphics.Color
import androidx.core.content.edit
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.palette.graphics.Palette
import androidx.room.withTransaction
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.example.juke.database.MusicDatabase
import com.example.juke.database.PlaylistEntity
import com.example.juke.database.toEntity
import com.example.juke.database.toTrack
import com.example.juke.jam.JamControls
import com.example.juke.jam.toJamPick
import com.example.juke.models.SpotdownSong
import com.example.juke.models.SpotifyAlbum
import com.example.juke.models.SpotifySimplifiedTrack
import com.example.juke.models.SpotifyTrack
import com.example.juke.models.Track
import com.example.juke.models.collectAlbumTracks
import com.example.juke.models.fetchLyricsWithRetry
import com.example.juke.models.findOfflineTrack
import com.example.juke.models.mergeCompletedStream
import com.example.juke.models.withUpdatedLyrics
import com.example.juke.network.JukesApi
import com.example.juke.network.RecommenderApi
import com.example.juke.network.SpotifyApi
import com.example.juke.services.LibraryQueueOrder
import com.example.juke.services.MusicService
import com.example.juke.services.PlaybackManager
import com.example.juke.services.PlaylistImportManager
import com.example.juke.services.QueueManager
import com.example.juke.ui.theme.ExtractedColors
import com.example.juke.utils.ArtistUtils
import com.example.juke.utils.DatabaseMigrationHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.UUID
import kotlin.time.Duration.Companion.milliseconds


enum class DownloadStatus {
    QUEUED,
    DOWNLOADING,
    COMPLETED,
    FAILED
}

data class DownloadItem(
    val id: String = UUID.randomUUID().toString(),
    val song: SpotdownSong,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val error: String? = null,
    val shouldPlayAfterDownload: Boolean = false
)

data class MusicUiState(
    val currentTrack: Track? = null,
    val queue: List<Track> = emptyList(),
    val queueIndex: Int = -1,
    val isPlaying: Boolean = false,
    val duration: Long = 0,
    val isLoading: Boolean = false,
    val error: String? = null,
    val downloadQueue: List<DownloadItem> = emptyList(),
    val currentDownload: DownloadItem? = null,
    val isQueueOperationInProgress: Boolean = false,
    val isShuffleEnabled: Boolean = false,
    val repeatMode: Int = androidx.media3.common.Player.REPEAT_MODE_OFF,
    val extractedColors: ExtractedColors? = null
)

private const val LIST_QUEUE_BATCH = 3
private const val FIRST_SONG_WAIT_MS = 30_000L

class MusicViewModel(application: Application) : AndroidViewModel(application) {

    private val database = MusicDatabase.getDatabase(application)
    private val trackDao = database.trackDao()
    private val musicService by lazy { MusicService(application) }
    val playbackManager = PlaybackManager.getInstance(application)
    private val queueManager = QueueManager.getInstance(application)
    val recStatus = queueManager.recStatus

    /** Up Next songs picked from the radio but not fetched yet. */
    val pendingSongs = queueManager.pending
    private val fetchingPending = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /** Tap on a waiting Up Next song: fetch it now, then play it like any queued song. */
    fun playPendingSong(id: String) {
        val current = _uiState.value.currentTrack ?: return
        if (!fetchingPending.add(id)) return
        viewModelScope.launch {
            try {
                val track = queueManager.fetchPendingNow(id, current)
                if (track == null) {
                    Toast.makeText(getApplication(), "Couldn't load that song", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                // The player gets the song through the recommendation sync; play it once it's there.
                val queued = withTimeoutOrNull(15_000.milliseconds) {
                    playbackManager.queueFlow.first { track.uuid in it }
                    _uiState.first { state -> state.queue.any { it.uuid == track.uuid } }
                }
                if (queued != null) playTrackFromQueue(track)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("MusicViewModel", "Could not play waiting song: ${e.message}", e)
            } finally {
                fetchingPending.remove(id)
            }
        }
    }

    /** Swipe-away of a waiting Up Next song. */
    fun removePendingSong(id: String) = queueManager.dropPending(id)

    /** "Play next" copies of waiting songs, greyed right after the playing song until loaded. */
    val heldNextSongs = queueManager.heldNext

    /** Swipe right on a ready queued song: a copy plays next, the original keeps its place. */
    fun playNextCopy(track: Track) {
        viewModelScope.launch {
            if (!playbackManager.insertNext(track)) {
                Toast.makeText(getApplication(), "Couldn't queue that song", Toast.LENGTH_SHORT).show()
            }
        }
    }

    /**
     * Swipe right on a waiting song: fetch a copy now and play it next once it is ready. Until
     * then playback carries on with the ready songs.
     */
    fun playNextPending(id: String) {
        val current = _uiState.value.currentTrack ?: return
        queueManager.copyPendingNext(id, current) { resolveInstantStream(it, playNext = true) }
    }

    private val speeds = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)
    private val _playbackSpeed = MutableStateFlow(1f)
    val playbackSpeed: StateFlow<Float> = _playbackSpeed
    fun cyclePlaybackSpeed() {
        val next = speeds[(speeds.indexOf(_playbackSpeed.value) + 1) % speeds.size]
        _playbackSpeed.value = next
        playbackManager.setPlaybackSpeed(next)
    }

    private val audioPrefs = application.getSharedPreferences(
        "audio_effects_prefs",
        android.content.Context.MODE_PRIVATE
    )

    // Skip Silence State
    private val _isSkipSilenceEnabled =
        MutableStateFlow(audioPrefs.getBoolean("skip_silence_enabled", false))
    val isSkipSilenceEnabled: StateFlow<Boolean> = _isSkipSilenceEnabled.asStateFlow()

    fun toggleSkipSilence(enabled: Boolean) {
        _isSkipSilenceEnabled.value = enabled
        audioPrefs.edit { putBoolean("skip_silence_enabled", enabled) }
    }

    // Stream Mode State
    private val _isStreamMode = MutableStateFlow(queueManager.isStreamMode)
    val isStreamMode: StateFlow<Boolean> = _isStreamMode.asStateFlow()

    // Guard: tracks Spotify IDs (or "title-artist" keys) for which a stream is already in progress.
    // Prevents double-tapping from launching duplicate stream downloads.
    private val activeStreamRequests = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    fun toggleStreamMode(enabled: Boolean) {
        queueManager.isStreamMode = enabled
        _isStreamMode.value = enabled
    }


    private val _uiState = MutableStateFlow(MusicUiState())
    val uiState: StateFlow<MusicUiState> = _uiState.asStateFlow()

    private val _position = MutableStateFlow(0L)
    /**
     * Where playback is, polled every 300 ms while playing. Kept out of [uiState] so a tick redraws only
     * what shows the time (progress bar, lyrics), not every screen that reads the state.
     */
    val position: StateFlow<Long> = _position.asStateFlow()

    // Saved like the queue, so "Playing from" is still there after a restart.
    private val playContextPrefs = application.getSharedPreferences("play_context", android.content.Context.MODE_PRIVATE)
    private val playContext = MutableStateFlow(PlayContext.decode(playContextPrefs.getString("current", null)))

    init { PlayContext.latest = playContext.value }

    private fun setPlayContext(from: PlayContext?) {
        playContext.value = from
        PlayContext.latest = from
        viewModelScope.launch(Dispatchers.IO) {
            playContextPrefs.edit {
                if (from == null) remove("current") else putString(
                    "current",
                    from.encode()
                )
            }
        }
    }

    /** The list the playing song was started from, or null once something else plays. */
    val playingFrom: StateFlow<PlayContext?> = combine(playContext, _uiState) { c, s -> c?.takeIf { it.owns(s.currentTrack) } }
        .distinctUntilChanged()
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, null)

    private var isProcessingQueue = false
    private var hasStartedDeferredStartupWork = false
    private val pendingQueueOperations =
        java.util.Collections.synchronizedSet(mutableSetOf<String>())

    fun saveLyricsOffset(track: Track, offsetMs: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            trackDao.updateLyricsOffset(track.uuid, offsetMs)

            _uiState.update { state ->
                val updatedCurrentTrack = if (state.currentTrack?.uuid == track.uuid) {
                    state.currentTrack.copy(lyricsOffsetMs = offsetMs)
                } else {
                    state.currentTrack
                }

                val updatedQueue = state.queue.map { queuedTrack ->
                    if (queuedTrack.uuid == track.uuid) {
                        queuedTrack.copy(lyricsOffsetMs = offsetMs)
                    } else {
                        queuedTrack
                    }
                }

                state.copy(
                    currentTrack = updatedCurrentTrack,
                    queue = updatedQueue
                )
            }
        }
    }

    private fun updateTrackInUiState(updatedTrack: Track) {
        _uiState.update { state ->
            val updatedQueue = state.queue.map { queuedTrack ->
                if (queuedTrack.uuid == updatedTrack.uuid) updatedTrack else queuedTrack
            }

            state.copy(
                currentTrack = if (state.currentTrack?.uuid == updatedTrack.uuid) {
                    updatedTrack
                } else {
                    state.currentTrack
                },
                queue = updatedQueue
            )
        }
    }

    fun persistRomanizedLyrics(
        track: Track,
        romanizedSyncedLyrics: String?,
        romanizedPlainLyrics: String?
    ) {
        if (romanizedSyncedLyrics.isNullOrBlank() && romanizedPlainLyrics.isNullOrBlank()) {
            return
        }

        viewModelScope.launch {
            val updatedTrack = withContext(Dispatchers.IO) {
                val latest = trackDao.getTrackByUuid(track.uuid)?.toTrack() ?: track
                val mergedTrack = latest.copy(
                    romanizedSyncedLyrics = romanizedSyncedLyrics ?: latest.romanizedSyncedLyrics,
                    romanizedPlainLyrics = romanizedPlainLyrics ?: latest.romanizedPlainLyrics
                )

                if (mergedTrack.romanizedSyncedLyrics == latest.romanizedSyncedLyrics &&
                    mergedTrack.romanizedPlainLyrics == latest.romanizedPlainLyrics
                ) {
                    null
                } else {
                    trackDao.insertTrack(mergedTrack.toEntity())
                    mergedTrack
                }
            } ?: return@launch

            queueManager.replaceTrackInQueue(track.uuid, updatedTrack)
            updateTrackInUiState(updatedTrack)
        }
    }

    // Declared before init: its collectors can call refreshLyrics() at once.
    /** Songs whose lyrics lookup is running (including a wait for the server's upgrade): the UI shows "looking" only for these. */
    private val _lyricsSearching = MutableStateFlow<Set<String>>(emptySet())
    val lyricsSearching: StateFlow<Set<String>> = _lyricsSearching.asStateFlow()
    private val lyricsRefreshJobs = mutableMapOf<String, Job>()
    /** Tracks whose plain-only lyrics were re-checked this session. */
    private val plainRechecked: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    init {
        playbackManager.initialize()

        // Observe restored state and update UI with saved queue
        viewModelScope.launch {
            playbackManager.hasRestoredState.collect { hasState ->
                if (hasState) {
                    Log.d("MusicViewModel", "Playback state restored, updating UI")
                    // Load the restored queue from PlaybackManager
                    loadRestoredQueue()

                    // No need to call checkAndFetchRecommendations() here
                    // PlaybackService.restorePlaybackState() already initialized QueueManager
                    // and it will auto-fetch recommendations if queue size <= 2
                }
            }
        }

        // Observe playback state changes coming from the MediaController (notifications/external)
        viewModelScope.launch {
            playbackManager.isPlayingFlow.collect { playing ->
                com.example.juke.report.Breadcrumbs.playing(playing)
                _uiState.update { it.copy(isPlaying = playing) }
            }
        }

        // Observe shuffle state changes
        viewModelScope.launch {
            playbackManager.isShuffleEnabledFlow.collect { shuffleEnabled ->
                _uiState.update { it.copy(isShuffleEnabled = shuffleEnabled) }
            }
        }

        // Observe repeat mode changes
        viewModelScope.launch {
            playbackManager.repeatModeFlow.collect { mode ->
                _uiState.update { it.copy(repeatMode = mode) }
            }
        }

        // Observe favourite changes from PlaybackManager (e.g. from Notification or other UI parts)
        viewModelScope.launch {
            playbackManager.favouriteChangedFlow.collect { (uuid, isFavourite) ->
                // Update current track if it matches
                _uiState.update { state ->
                    val updatedCurrentTrack = if (state.currentTrack?.uuid == uuid) {
                        state.currentTrack.copy(isFavourite = isFavourite)
                    } else {
                        state.currentTrack
                    }

                    // Update the track in the queue list if present
                    val updatedQueue = state.queue.map { track ->
                        if (track.uuid == uuid) {
                            track.copy(isFavourite = isFavourite)
                        } else {
                            track
                        }
                    }

                    state.copy(
                        currentTrack = updatedCurrentTrack,
                        queue = updatedQueue
                    )
                }
            }
        }

        // Observe track promotions (stream → download) triggered from the notification.
        // Re-fetches the promoted track from DB so isStream is reflected in the UI.
        viewModelScope.launch {
            playbackManager.trackPromotedFlow.collect { uuid ->
                withContext(Dispatchers.IO) {
                    val updatedTrack = trackDao.getTrackByUuid(uuid)?.toTrack() ?: return@withContext
                    // Pre-warm the singleton Coil memory cache with the new local thumbnail
                    // so AsyncImage gets an instant cache hit when the state update triggers
                    // recomposition — this prevents the brief blank/flash during the transition.
                    val newThumbnailUri = updatedTrack.thumbnailUri
                    if (newThumbnailUri != null) {
                        val request = ImageRequest.Builder(getApplication())
                            .data(newThumbnailUri)
                            .build()
                        getApplication<Application>().imageLoader.execute(request)
                    }
                    _uiState.update { state ->
                        val newQueue = state.queue.map { if (it.uuid == uuid) updatedTrack else it }
                        state.copy(
                            currentTrack = if (state.currentTrack?.uuid == uuid) updatedTrack else state.currentTrack,
                            queue = newQueue
                        )
                    }
                    Log.d("MusicViewModel", "trackPromotedFlow: updated track ${updatedTrack.title} isStream=${updatedTrack.isStream}")
                }
            }
        }


        // Observe current track changes from PlaybackManager
        viewModelScope.launch {
            playbackManager.currentTrackIdFlow.collect { trackId ->
                trackId?.let { id ->
                    Log.d("MusicViewModel", "Current track ID changed to: $id")
                    // Note: Actual UI state update is now handled by currentQueueIndexFlow
                    // to support duplicate tracks correctly.
                }
            }
        }

        // Covers local/cached playback, restored queues and automatic next-track transitions.
        viewModelScope.launch {
            _uiState.map { it.currentTrack }
                .distinctUntilChanged { old, new -> old?.uuid == new?.uuid }
                .collect { queued ->
                    // Library lists load songs without lyrics. Read the saved row first: fetching them
                    // again can change the text, which discards the saved romanization.
                    var track = queued
                    if (queued != null && queued.syncedLyrics.isNullOrBlank() && queued.plainLyrics.isNullOrBlank()) {
                        val saved = withContext(Dispatchers.IO) { trackDao.getTrackByUuid(queued.uuid)?.toTrack() }
                        if (saved != null && (!saved.syncedLyrics.isNullOrBlank() || !saved.plainLyrics.isNullOrBlank())) {
                            updateTrackInUiState(saved)
                            track = saved
                        }
                    }
                    val badTiming = track?.syncedLyrics?.takeIf { it.isNotBlank() }?.let { hasUntrustedTiming(it, track.durationSec) } == true
                    // Plain-only lyrics: the server may have aligned timed ones since (its background
                    // upgrade can outlast the one retry), so ask again once per session.
                    val plainOnly = track != null && track.syncedLyrics.isNullOrBlank() && !track.plainLyrics.isNullOrBlank() &&
                        plainRechecked.add(track.uuid)
                    if (track != null && (badTiming || plainOnly || (track.syncedLyrics.isNullOrBlank() && track.plainLyrics.isNullOrBlank()))) {
                        refreshLyrics(track)
                    }
                    if (track != null) refreshArtwork(track)
                }
        }

        backfillArtwork()

        // Observe current track changes to extract colors
        viewModelScope.launch {
            _uiState.map { it.currentTrack?.thumbnailUri }
                .distinctUntilChanged()
                .collect { thumbnailUri ->
                    extractColors(thumbnailUri)
                }
        }


        // Synch UI queue with PlaybackManager source of truth
        viewModelScope.launch {
            playbackManager.queueFlow.collect { queueIds ->
                if (queueIds.isEmpty()) return@collect

                withContext(Dispatchers.IO) {
                    // Always resync queue items from DB when PlaybackManager timeline changes.
                    // Queue IDs can remain the same while metadata (e.g. thumbnail URI) changes.
                    val currentTrackMap = _uiState.value.queue.associateBy { it.uuid }
                    val existingQueue = _uiState.value.queue
                    val existingIds = existingQueue.map { it.uuid }
                    val idsChanged = existingIds != queueIds

                    val newQueue = queueIds.mapNotNull { id ->
                        try {
                            trackDao.getTrackByUuid(id)?.toTrack() ?: currentTrackMap[id]
                        } catch (_: Exception) {
                            currentTrackMap[id]
                        }
                    }

                    if (newQueue != existingQueue || idsChanged) {
                        _uiState.update { state ->
                            // The player's index is the source of truth. state.queueIndex can be
                            // stale (still 0) when the index arrived before this queue did, e.g.
                            // opening the app while a later song is already playing.
                            val currentIndex = playbackManager.currentQueueIndexFlow.value
                            val newCurrentTrack =
                                if (currentIndex >= 0 && currentIndex < newQueue.size) {
                                    newQueue[currentIndex]
                                } else {
                                    state.currentTrack
                                }

                            state.copy(
                                queue = newQueue,
                                currentTrack = newCurrentTrack,
                                queueIndex = if (currentIndex in newQueue.indices) currentIndex else state.queueIndex
                            )
                        }
                        Log.d(
                            "MusicViewModel",
                            "Synced UI queue with PlaybackManager: ${newQueue.size} tracks (idsChanged=$idsChanged)"
                        )
                    }
                }
            }
        }

        // Observe current queue index changes from PlaybackManager
        // This is the source of truth for "what is playing" to handle duplicate tracks
        viewModelScope.launch {
            playbackManager.currentQueueIndexFlow.collect { index ->
                val currentState = _uiState.value
                val currentQueue = currentState.queue

                if (index >= 0 && index < currentQueue.size) {
                    val queueTrack = currentQueue[index]
                    val track = withContext(Dispatchers.IO) {
                        trackDao.getTrackByUuid(queueTrack.uuid)?.toTrack() ?: queueTrack
                    }

                    // Only update if something changed
                    if (
                        currentState.queueIndex != index ||
                        currentState.currentTrack?.uuid != track.uuid ||
                        currentState.currentTrack != track
                    ) {
                        // Another song: show where the player is in it (its start). While paused
                        // nothing polls the position, so the last song's time would stay on screen.
                        val moved = currentState.queueIndex != index
                        if (moved) _position.value = playbackManager.getCurrentPosition()
                        _uiState.update {
                            it.copy(
                                currentTrack = track,
                                queueIndex = index
                            )
                        }
                        Log.d(
                            "MusicViewModel",
                            "Updated UI state - Index: $index, Track: ${track.title} (deduced from index)"
                        )

                        // Keep the user's lookahead of resolved songs topped up as each one starts.
                        // Songs before this one count as played, so a later radio can't bring them back.
                        queueManager.updateHistory(currentQueue.take(index))
                        val remainingTracks = currentQueue.size - index - 1
                        queueManager.onPlaybackAdvanced(track, remainingTracks)
                    }
                } else if (currentQueue.isNotEmpty()) {
                    Log.w(
                        "MusicViewModel",
                        "Queue index $index out of bounds (size: ${currentQueue.size})"
                    )
                }
            }
        }

        // Startup/restoration: with no UI queue and no player queue yet, show QueueManager's list.
        // (QueueManager's list starts at the current song, so its indices don't match the player's;
        // once the player has a queue, its own sync populates the UI.)
        viewModelScope.launch {
            queueManager.currentQueue.collect { recommendedTracks ->
                if (_uiState.value.queue.isEmpty() && recommendedTracks.isNotEmpty() &&
                    playbackManager.queueFlow.value.isEmpty()
                ) {
                    Log.d("MusicViewModel", "Syncing UI queue from QueueManager (Startup/Restoration)")
                    _uiState.update { it.copy(queue = recommendedTracks) }
                }
            }
        }

        // Append exactly what the recommendation engine just added. Diffing QueueManager's list
        // instead re-appended blocks of played songs (it keeps the whole session) and songs the
        // player had not taken yet (they were sent twice).
        viewModelScope.launch {
            queueManager.recommendationsAdded.collect { added ->
                val playerIds = playbackManager.queueFlow.value
                if (playerIds.isEmpty()) return@collect
                val present = playerIds.toHashSet().apply { _uiState.value.queue.mapTo(this) { it.uuid } }
                // A song the listener also queued as "play next" keeps its own place too.
                val fresh = added.tracks.distinctBy { it.uuid }
                    .filter { added.allowDuplicates || it.uuid !in present }
                if (fresh.isEmpty()) return@collect
                _uiState.update { it.copy(queue = it.queue + fresh) }
                playbackManager.addToQueue(fresh, allowDuplicates = added.allowDuplicates)
                Log.d("MusicViewModel", "Added ${fresh.size} recommended tracks: ${fresh.joinToString { it.title }}")
            }
        }

        // A waiting song the listener swiped to play next finished loading: put it after whatever
        // is playing now (playback kept going with ready songs while it loaded).
        viewModelScope.launch {
            queueManager.playNextReady.collect { track ->
                if (playbackManager.insertNext(track)) {
                    hydrateQueuedStream(track)
                } else {
                    Toast.makeText(getApplication(), "Couldn't queue \"${track.title}\"", Toast.LENGTH_SHORT).show()
                }
            }
        }
        viewModelScope.launch {
            queueManager.playNextFailed.collect { title ->
                Toast.makeText(getApplication(), "Couldn't load \"$title\"", Toast.LENGTH_SHORT).show()
            }
        }

        // Observe downloading tracks from recommendations
        viewModelScope.launch {
            queueManager.downloadingTracks.collect { downloading ->
                Log.d(
                    "MusicViewModel",
                    "Recommendation downloads in progress: ${downloading.size} tracks"
                )
            }
        }
    }

    fun startDeferredStartupWork() {
        if (hasStartedDeferredStartupWork) return
        hasStartedDeferredStartupWork = true

        val application = getApplication<Application>()

        viewModelScope.launch {
            DatabaseMigrationHelper.fixDownloadTimestamps(application)
        }

        viewModelScope.launch(Dispatchers.IO) {
            val prefs = application.getSharedPreferences(
                "playback_state_prefs",
                android.content.Context.MODE_PRIVATE
            )
            val savedIds = prefs.getString("queue_track_ids", "")
                ?.split(",")
                ?.filter { it.isNotBlank() }
                ?.toSet() ?: emptySet()
            musicService.purgeStaleStreamEntries(preserveUuids = savedIds)
            // Files may have been deleted outside the app (system cache/storage clear)
            musicService.reconcileMissingLocalFiles()
        }
    }

    private var paletteJob: Job? = null

    private fun extractColors(thumbnailUri: String?) {
        paletteJob?.cancel()
        if (thumbnailUri == null) {
            _uiState.update { it.copy(extractedColors = null) }
            return
        }

        paletteJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val loader = getApplication<Application>().imageLoader
                val request = ImageRequest.Builder(getApplication())
                    .data(thumbnailUri)
                    .size(128)
                    .allowHardware(false) // Palette needs software bitmap
                    .build()

                val result = (loader.execute(request) as? SuccessResult)?.drawable
                val bitmap = (result as? android.graphics.drawable.BitmapDrawable)?.bitmap

                if (bitmap != null) {
                    val palette = Palette.from(bitmap).generate()
                    ensureActive()
                    // Robust color extraction with fallbacks
                    val vibrant = palette.vibrantSwatch
                    val lightVibrant = palette.lightVibrantSwatch
                    val darkVibrant = palette.darkVibrantSwatch
                    val dominant = palette.dominantSwatch
                    val muted = palette.mutedSwatch

                    // Primary color priority: Vibrant -> Light Vibrant -> Dark Vibrant -> Dominant -> Muted -> Default Purple
                    val primaryInt = vibrant?.rgb
                        ?: lightVibrant?.rgb
                        ?: darkVibrant?.rgb
                        ?: dominant?.rgb
                        ?: muted?.rgb
                        ?: 0xFF6650a4.toInt()

                    // Ensure primary has enough luminance to be visible against a dark background
                    val finalPrimaryInt = if (ColorUtils.calculateLuminance(primaryInt) < 0.15) {
                        lightVibrant?.rgb
                            ?: vibrant?.rgb
                            ?: palette.lightMutedSwatch?.rgb
                            ?: 0xFF6650a4.toInt()
                    } else {
                        primaryInt
                    }
                    val finalOnPrimary = if (ColorUtils.calculateLuminance(finalPrimaryInt) > 0.35) {
                        android.graphics.Color.BLACK
                    } else {
                        vibrant?.bodyTextColor ?: android.graphics.Color.WHITE
                    }

                    // Secondary color priority: Dark Vibrant -> Muted -> Dark Muted -> Dominant -> Default
                    val secondaryInt = darkVibrant?.rgb
                        ?: muted?.rgb
                        ?: palette.darkMutedSwatch?.rgb
                        ?: dominant?.rgb
                        ?: 0xFF625b71.toInt()

                    // Tertiary color priority: Light Vibrant -> Light Muted -> Dominant -> Default
                    val tertiaryInt = lightVibrant?.rgb
                        ?: palette.lightMutedSwatch?.rgb
                        ?: dominant?.rgb
                        ?: 0xFF7D5260.toInt()

                    val extracted = ExtractedColors(
                        primary = Color(finalPrimaryInt),
                        secondary = Color(secondaryInt),
                        tertiary = Color(tertiaryInt),
                        background = Color.Black,
                        surface = Color.Black,
                        onPrimary = Color(finalOnPrimary),
                        onSecondary = Color.White,
                        onTertiary = Color.White,
                        onBackground = Color.White,
                        onSurface = Color.White
                    )
                    _uiState.update { it.copy(extractedColors = extracted) }
                } else {
                    _uiState.update { it.copy(extractedColors = null) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("MusicViewModel", "Failed to extract colors", e)
                _uiState.update { it.copy(extractedColors = null) }
            }
        }
    }


    /** In a Jam the room decides what plays: this goes to it, and this phone follows. */
    fun playTrack(track: Track) {
        if (JamControls.playNow(listOf(track.toJamPick()))) return
        playTrackLocal(track)
    }

    /** Plays on this phone only. The Jam's own follower and the internal download flows use this. */
    fun playTrackLocal(track: Track) {
        viewModelScope.launch {
            // Set up the queue with the current track
            _uiState.update {
                it.copy(
                    currentTrack = track,
                    queue = listOf(track), // Initialize queue with current track
                    queueIndex = 0, // Current track is at index 0
                    isPlaying = true,
                    duration = track.durationSec.toLong() * 1000
                )
            }

            // Set the queue in the playback manager (starts playing automatically)
            playbackManager.setQueue(listOf(track), 0)

            // Initialize recommendation queue for this track
            // This automatically cancels any pending recommendations from the previous song
            // and starts fetching fresh recommendations for the new track
            Log.d("MusicViewModel", "Playing track: ${track.title}, initializing recommendations")
            queueManager.initializeQueue(listOf(track))
        }
    }

    fun startRadio() {
        if (JamControls.mix()) return // in a Jam the room gets a fresh radio, built by the host
        val current = _uiState.value.currentTrack ?: return
        viewModelScope.launch {
            Log.d("MusicViewModel", "Starting radio for: ${current.title}")

            // 1. Remove all other tracks from playback queue to avoid interrupting current song
            playbackManager.keepOnlyCurrentTrack()

            // 2. Clear QueueManager and re-initialize with just this song
            // This triggers the recommendation fetch
            queueManager.initializeQueue(listOf(current))

            // 3. Update UI state immediately
            _uiState.update {
                it.copy(
                    queue = listOf(current),
                    queueIndex = 0
                )
            }
        }
    }

    /** The Mix tab's preview of the mix the playing song would start. */
    sealed interface MixPreviewState {
        val trackUuid: String?
        data object Idle : MixPreviewState { override val trackUuid: String? = null }
        data class Loading(override val trackUuid: String) : MixPreviewState
        data class Ready(override val trackUuid: String, val preview: QueueManager.MixPreview, val songs: List<com.example.juke.home.FeedSong>) : MixPreviewState
        data class Failed(override val trackUuid: String) : MixPreviewState
    }

    private val _mixPreview = MutableStateFlow<MixPreviewState>(MixPreviewState.Idle)
    val mixPreview: StateFlow<MixPreviewState> = _mixPreview.asStateFlow()
    private var mixPreviewJob: Job? = null

    /**
     * Build the mix for the playing song in the background while the Mix tab is open, and warm
     * its first two songs on the server so they're ready the moment the mix starts.
     */
    fun loadMixPreview() {
        val current = _uiState.value.currentTrack ?: return
        val state = _mixPreview.value
        if (state.trackUuid == current.uuid && state !is MixPreviewState.Failed) return
        mixPreviewJob?.cancel()
        _mixPreview.value = MixPreviewState.Loading(current.uuid)
        mixPreviewJob = viewModelScope.launch(Dispatchers.IO) {
            val preview = try {
                queueManager.previewMix(current)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("MusicViewModel", "Mix preview failed: ${e.message}")
                null
            }
            if (preview == null || preview.songs.isEmpty()) {
                _mixPreview.value = MixPreviewState.Failed(current.uuid)
                return@launch
            }
            preview.songs.take(QueueManager.MIX_FIRST).forEach { com.example.juke.network.JukesApi.warmupVideo(it.id, source = "mix") }
            _mixPreview.value = MixPreviewState.Ready(current.uuid, preview, preview.songs.map(com.example.juke.home.FeedSong::from))
        }
    }

    /**
     * Start mix: replace Up Next with the previewed mix, or a fresh radio when there's no preview.
     * [playId]: a previewed song the listener tapped, played as soon as the mix is in.
     */
    fun startMix(playId: String? = null) {
        if (JamControls.mix()) return // in a Jam the room gets a fresh radio, built by the host
        val current = _uiState.value.currentTrack ?: return
        val ready = (_mixPreview.value as? MixPreviewState.Ready)?.takeIf { it.trackUuid == current.uuid }
        if (ready == null) {
            startRadio()
            return
        }
        _mixPreview.value = MixPreviewState.Idle // used up: opening Mix again builds the next one
        viewModelScope.launch {
            playbackManager.keepOnlyCurrentTrack()
            queueManager.startMix(current, ready.preview)
            _uiState.update { it.copy(queue = listOf(current), queueIndex = 0) }
            playId?.let(::playPendingSong)
        }
    }

    private val _mixQueueing = MutableStateFlow(false)
    /** True while picked mix songs are being fetched for the queue; the Mix tab greys its queue actions. */
    val mixQueueing: StateFlow<Boolean> = _mixQueueing.asStateFlow()

    /**
     * Queues picked feed songs (the Mix tab's rows, or all of them) after the playing song ([next]) or at the
     * queue end, in order. Several songs skip the ones already queued; one explicit song is always added.
     */
    fun queueFeedSongs(songs: List<com.example.juke.home.FeedSong>, next: Boolean) {
        if (songs.isEmpty() || _mixQueueing.value) return
        val current = _uiState.value.currentTrack ?: return
        val app = getApplication<Application>()
        fun say(text: String) = Toast.makeText(app, text, Toast.LENGTH_SHORT).show()
        _mixQueueing.value = true
        viewModelScope.launch {
            try {
                if (songs.size > 1) say("Adding ${songs.size} songs…")
                val result = queueManager.resolveForQueue(songs.map { it.toRec() }, current, skipQueued = songs.size > 1)
                if (result.tracks.isEmpty()) {
                    say(if (result.alreadyQueued > 0 && result.failed == 0) "Those songs are already queued" else "Couldn't queue ${if (songs.size == 1) songs[0].title else "those songs"}")
                    return@launch
                }
                val what = if (result.tracks.size == 1) result.tracks[0].title else "${result.tracks.size} songs"
                val left = result.alreadyQueued + result.failed
                val note = if (left > 0) " ($left skipped)" else ""
                val onDone: (Boolean) -> Unit = { ok ->
                    say(if (!ok) "Couldn't queue $what" else if (next) "$what will play next$note" else "$what added to queue end$note")
                }
                if (next) addNext(result.tracks, onDone) else addToQueue(result.tracks, onDone)
            } finally {
                _mixQueueing.value = false
            }
        }
    }

    /** Play a queued song; [index] picks the entry when the song is queued twice. */
    fun playTrackFromQueue(track: Track, index: Int? = null) {
        if (JamControls.playItem(track.uuid)) return // an entry of the room's queue (its uuid is the room's item id)
        if (JamControls.playNow(listOf(track.toJamPick()))) return
        viewModelScope.launch {
            val currentState = _uiState.value
            val queue = currentState.queue
            val shouldResumePlayback = playbackManager.shouldResumeAfterTrackChange()

            // Find the track index in the current queue
            val trackIndex = index?.takeIf { queue.getOrNull(it)?.uuid == track.uuid }
                ?: queue.indexOfFirst { it.uuid == track.uuid }
            if (trackIndex == -1) {
                Log.w("MusicViewModel", "Track ${track.title} not found in current queue")
                return@launch
            }

            // Seek to the track in the playback manager
            playbackManager.seekToIndex(trackIndex)

            // a different song starts from its beginning, also while paused
            if (trackIndex != currentState.queueIndex) _position.value = 0L
            // Update UI state to reflect the new current track
            _uiState.update {
                it.copy(
                    currentTrack = track,
                    queueIndex = trackIndex,
                    isPlaying = shouldResumePlayback,
                    duration = track.durationSec.toLong() * 1000
                )
            }

            Log.d("MusicViewModel", "Playing track from queue: ${track.title} at index $trackIndex")

            // Sync QueueManager to the new position while preserving session history
            val remainingTracks = queue.drop(trackIndex)
            val historyTracks = queue.take(trackIndex)
            if (remainingTracks.isNotEmpty()) {
                queueManager.updateHistory(historyTracks)
                queueManager.initializeQueue(remainingTracks, isRadioMode = false, preserveHistory = true)
            }
        }
    }

    /**
     * [jamSingle]: the caller is a tap on one song inside a list. Normally the list follows it into the queue,
     * but in a Jam only that song goes into the room, not the rest of a long list.
     */
    fun setQueue(tracks: List<Track>, startIndex: Int = 0, jamSingle: Boolean = false, startPositionMs: Long? = null, from: PlayContext? = null) {
        setPlayContext(from)
        val forJam = if (jamSingle) listOfNotNull(tracks.getOrNull(startIndex)) else tracks.drop(startIndex)
        if (JamControls.playNow(forJam.map { it.toJamPick() })) return
        viewModelScope.launch {
            if (startPositionMs != null) playbackManager.setQueue(tracks, startIndex, startPositionMs) else playbackManager.setQueue(tracks, startIndex)
            _uiState.update {
                it.copy(
                    queue = tracks,
                    queueIndex = startIndex,
                    currentTrack = tracks.getOrNull(startIndex),
                    isPlaying = true
                )
            }

            // setQueue means starting a fresh listening session (user picked a song
            // from search / artist / album / playlist / library / home). Always
            // reinitialize QueueManager so the previous session's history,
            // first-played track, and recent artists do not poison the new queue's
            // recommendations. Without this, e.g. switching from Hindi to English
            // rap leaves Hindi seeds in the ensemble and pollutes the new radio.
            val remainingTracks = tracks.drop(startIndex)
            if (remainingTracks.isNotEmpty()) {
                Log.d(
                    "MusicViewModel",
                    "Resetting QueueManager for new session: ${remainingTracks.size} tracks, seed='${remainingTracks.first().title}'"
                )
                queueManager.initializeQueue(
                    remainingTracks,
                    isRadioMode = false,
                    preserveHistory = false
                )
            }
        }
    }

    /** A list's Play button: pauses and resumes while that list is playing, otherwise [start]s it. */
    fun playList(kind: PlayContext.Kind, id: String, start: () -> Unit) {
        if (playingFrom.value?.isList(kind, id) == true) togglePlayPause() else start()
    }

    fun togglePlayPause() {
        playbackManager.togglePlayPause()
        // rely on playbackManager.isPlayingFlow to update UI via collector
    }

    fun toggleShuffle() {
        playbackManager.toggleShuffle()
        // rely on playbackManager.isShuffleEnabledFlow to update UI via collector
    }

    fun toggleRepeat() {
        playbackManager.toggleRepeatMode()
    }


    /**
     * Insert a track so it plays immediately after the current track.
     */
    fun addNext(track: Track) {
        addNext(listOf(track)) { added -> if (added) hydrateQueuedStream(track) }
    }

    /** Insert selected songs after the current song, preserving pause, position and incoming order. */
    fun addNext(tracks: List<Track>, onComplete: ((Boolean) -> Unit)? = null) {
        if (JamControls.addNext(tracks.map { it.toJamPick() })) { onComplete?.invoke(true); return }
        placeLibraryTracks(tracks, next = true, onComplete = onComplete)
    }

    /** Album queue actions: [next] after the playing song, otherwise at the queue end, in album order. */
    fun addAlbumTracks(tracks: List<Track>, next: Boolean, onComplete: (Boolean) -> Unit) {
        if (next) addNext(tracks, onComplete) else addToQueue(tracks, onComplete)
    }

    /** Move selected songs to the queue end, keeping one entry per UUID. */
    fun addToQueue(tracks: List<Track>, onComplete: ((Boolean) -> Unit)? = null) {
        com.example.juke.analytics.AnalyticsManager.log(com.example.juke.analytics.EventType.QUEUE_ADDED, mapOf(com.example.juke.analytics.EventProperty.SONG_COUNT to tracks.size, com.example.juke.analytics.EventProperty.IN_JAM to com.example.juke.jam.JamSession.state.value.active))
        if (JamControls.addToEnd(tracks.map { it.toJamPick() })) { onComplete?.invoke(true); return }
        placeLibraryTracks(tracks, next = false, onComplete = onComplete)
    }

    private fun placeLibraryTracks(tracks: List<Track>, next: Boolean, onComplete: ((Boolean) -> Unit)?) {
        viewModelScope.launch {
            _uiState.update { it.copy(isQueueOperationInProgress = true) }
            val success = try {
                val state = _uiState.value
                val incoming = tracks.distinctBy { it.uuid }.filterNot { it.uuid == state.currentTrack?.uuid }
                incoming.isNotEmpty() && if (state.currentTrack == null || state.queue.isEmpty()) {
                    playbackManager.setQueue(incoming, 0)
                    _uiState.update { it.copy(queue = incoming, queueIndex = 0, currentTrack = incoming.first(), isPlaying = true) }
                    queueManager.initializeQueue(incoming)
                    true
                } else {
                    val updated = LibraryQueueOrder.arrange(
                        state.queue, state.currentTrack.uuid, incoming, next
                    )
                    playbackManager.placeLibraryTracks(incoming, next) && run {
                        val index = updated.indexOfFirst { it.uuid == state.currentTrack.uuid }
                        _uiState.update { it.copy(queue = updated, queueIndex = index) }
                        if (index >= 0) queueManager.initializeQueue(updated.drop(index), preserveHistory = true)
                        true
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("MusicViewModel", "Could not update library queue: ${e.message}", e)
                false
            } finally {
                _uiState.update { it.copy(isQueueOperationInProgress = false) }
            }
            onComplete?.invoke(success)
        }
    }

    // Called on IO. A queued stream can cache as soon as it is inserted, even if the current
    // song has minutes left. Play Now gives the player first use of the connection.
    private suspend fun resolveInstantStream(song: SpotdownSong, playNext: Boolean): Track =
        musicService.streamTrackInstant(
            requested = song,
            pinnedUuids = _uiState.value.queue.mapTo(HashSet()) { it.uuid },
            cachedAudioFile = playbackManager::cachedAudioFile,
            awaitCacheStart = { id ->
                if (playNext) {
                    playbackManager.queueFlow.first { id in it }
                } else {
                    combine(playbackManager.currentTrackIdFlow, playbackManager.isPlayingFlow) { current, playing ->
                        current == id && playing
                    }.first { it }
                }
            },
            onLocalFileReady = { completed ->
                val local = withContext(Dispatchers.IO) {
                    database.withTransaction {
                        val latest = trackDao.getTrackByUuid(completed.uuid)?.toTrack() ?: completed
                        mergeCompletedStream(completed, latest).also { trackDao.insertTrack(it.toEntity()) }
                    }
                }
                playbackManager.replaceTrackInQueue(local.uuid, local, seamlessIfPlaying = true)
                queueManager.replaceTrackInQueue(local.uuid, local)
                updateTrackInUiState(local)
            }
        ).also { trackDao.insertTrack(it.toEntity()) }

    private fun hydrateQueuedStream(track: Track) {
        if (!track.isStream) return
        if (track.syncedLyrics.isNullOrBlank() && track.plainLyrics.isNullOrBlank()) refreshLyrics(track)
        if (track.ytVideoId.isNullOrBlank()) refreshYtVideoId(track)
    }

    private suspend fun resolveQueueTrack(spotdownSong: SpotdownSong, useStreamMode: Boolean, next: Boolean = false): Track {
        if (next && useStreamMode) return resolveInstantStream(spotdownSong, playNext = true)
        return if (useStreamMode) {
            Log.d(
                "MusicViewModel",
                "Stream mode enabled, queueing stream track: ${spotdownSong.title}"
            )

            // Keep current queue entries pinned so stream cache eviction does not remove
            // files that are about to be played.
            val pinnedUuids = _uiState.value.queue.map { it.uuid }.toSet()
            musicService.streamTrack(
                song = spotdownSong,
                pinnedUuids = pinnedUuids
            ).also { streamedTrack ->
                trackDao.insertTrack(streamedTrack.toEntity())
            }
        } else {
            Log.d(
                "MusicViewModel",
                "Stream mode disabled, queueing permanent download: ${spotdownSong.title}"
            )
            musicService.smartDownloadAndIndex(spotdownSong)
        }
    }

    /**
     * Queue a Spotify track to play next.
     * Honors stream mode immediately at the time of request.
     *
     * Duplicate suppression key: `"title-artist"` (lower-level request coalescing while
     * operations are in-flight), plus active download-state checks.
     */
    fun queueSpotifyTrackNext(
        spotifyTrack: SpotifyTrack,
        useStreamMode: Boolean = queueManager.isStreamMode
    ) = queueSpotifyTrack(spotifyTrack, next = true, useStreamMode)

    /** Queue a Spotify track after the playing song ([next]) or at the end of the queue. */
    fun queueSpotifyTrack(
        spotifyTrack: SpotifyTrack,
        next: Boolean,
        useStreamMode: Boolean = queueManager.isStreamMode
    ) {
        val inJam = if (next) JamControls.addNext(listOf(spotifyTrack.toJamPick())) else JamControls.addToEnd(listOf(spotifyTrack.toJamPick()))
        if (inJam) return
        val spotdownSong = SpotifyApi.spotifyTrackToSong(spotifyTrack)
        val key = "${spotdownSong.title}-${spotdownSong.artist}"

        // Check pending operations
        if (pendingQueueOperations.contains(key)) {
            Log.d("MusicViewModel", "Ignoring duplicate queue request for: $key")
            return
        }

        // Check active download queue
        val currentState = _uiState.value
        val alreadyDownloading = currentState.downloadQueue.any {
            it.song.title == spotdownSong.title && it.song.artist == spotdownSong.artist
        } || (currentState.currentDownload?.let {
            it.song.title == spotdownSong.title && it.song.artist == spotdownSong.artist
        } == true)

        if (alreadyDownloading) {
            Log.d("MusicViewModel", "Song already downloading (queueSpotifyTrackNext): $key")
            return
        }

        viewModelScope.launch {
            pendingQueueOperations.add(key)
            _uiState.update { it.copy(isQueueOperationInProgress = true) }

            try {
                // notify QueueManager to prevent double download
                val trackToNotify = Track(
                    uuid = UUID.randomUUID().toString(),
                    title = spotdownSong.title,
                    artist = spotdownSong.artist,
                    localUri = null,
                    durationSec = 0
                )
                queueManager.notifyDownloadStarted(trackToNotify)

                val track = withContext(Dispatchers.IO) {
                    resolveQueueTrack(spotdownSong, useStreamMode, next)
                }
                if (next) addNext(track) else addToQueue(listOf(track))
            } catch (e: Exception) {
                Log.e("MusicViewModel", "Failed to queue Spotify track next: ${e.message}", e)
                _uiState.update { it.copy(isQueueOperationInProgress = false) }
            } finally {
                queueManager.removeDownloadTracking(spotdownSong.title, spotdownSong.artist)
                pendingQueueOperations.remove(key)
                _uiState.update { it.copy(isQueueOperationInProgress = false) }
            }
        }
    }

    /** Play an album (not necessarily saved) from the top, or shuffled, loading its full track list first. */
    fun playAlbum(album: SpotifyAlbum, shuffle: Boolean) {
        val id = album.id ?: return
        viewModelScope.launch {
            try {
                val tracks = collectAlbumTracks { offset -> SpotifyApi.getAlbumTracks(id, offset = offset) }
                val ordered = if (shuffle) tracks.shuffled() else tracks
                val locals = ordered.mapNotNull { it.findOfflineTrack(offlineTracks.value) }
                val from = PlayContext(PlayContext.Kind.ALBUM, id, album.name, ordered.mapNotNullTo(HashSet()) { it.id } + locals.map { it.uuid })
                if (ordered.isNotEmpty() && locals.size == ordered.size) setQueue(locals, from = from)
                else setQueueFromSimplifiedTracks(ordered, album, 0, from = from)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(getApplication(), e.userMessage("Couldn’t load the album."), Toast.LENGTH_SHORT).show()
            }
        }
    }

    /**
     * Instant playback for SpotdownSong (used by Search/Artist/Album screens via downloadAndPlay)
     */
    /** The feed song being matched for playback (its video id), for a spinner on its row. */
    private val _recLoading = MutableStateFlow<String?>(null)
    val recLoading: StateFlow<String?> = _recLoading.asStateFlow()

    /**
     * Plays a Home feed song: matched on Spotify only now, at tap time, then played like any search
     * result (radio carries on after it as usual). A second tap while one is matching is ignored.
     */
    fun playRec(song: com.example.juke.home.FeedSong) {
        if (_recLoading.value != null) return
        _recLoading.value = song.videoId
        viewModelScope.launch {
            try {
                val track = matchFeedSong(song)
                // The tapped video is known: the backend can skip its title search.
                if (track != null) playInstant(SpotifyApi.spotifyTrackToSong(track).copy(ytVideoId = song.videoIdFor(track.durationMs / 1000)))
                else Toast.makeText(getApplication(), "Couldn't find that song, so it's off Home now", Toast.LENGTH_SHORT).show()
            } finally {
                _recLoading.value = null
            }
        }
    }

    /** Feed songs already matched on Spotify, by video id, so a menu and a later tap match once. */
    private val feedMatches = java.util.concurrent.ConcurrentHashMap<String, SpotifyTrack>()

    /**
     * The Spotify track for a Home feed song, or null when there is no match (or the lookup failed).
     * Tried in order: the same song in the library (by YouTube upload, then title and artist), the
     * strict radio matcher, then a looser pick from Spotify's results ([com.example.juke.home.FeedMatch]).
     */
    suspend fun matchFeedSong(song: com.example.juke.home.FeedSong): SpotifyTrack? {
        feedMatches[song.videoId]?.let { return it }
        return withContext(Dispatchers.IO) {
            com.example.juke.home.resolveFeedSong(song) { rec ->
                val match = libraryFeedMatch(song)?.let { id -> runCatching { SpotifyApi.getTrack(id) }.getOrNull() }
                    ?: RecommenderApi.matchOnSpotify(rec)?.let { SpotifyApi.getTrack(it.spotifyUrl.substringAfterLast("/").substringBefore("?")) }
                    ?: looseSpotifyMatch(song)
                // No match at all (not a failed lookup: offline throws) hides the song from Home.
                if (match == null) com.example.juke.home.FeedMisses.add(song.videoId)
                match
            }
        }?.also { feedMatches[song.videoId] = it }
    }

    /** Spotify id of the same song already in the library, if any. */
    private suspend fun libraryFeedMatch(song: com.example.juke.home.FeedSong): String? {
        trackDao.findByVideoId(song.videoId)?.spotifyId?.let { return it }
        val rows = trackDao.searchTracksLight(com.example.juke.home.FeedMatch.libraryQuery(song), 50).filter { it.spotifyId != null }
        return com.example.juke.home.FeedMatch.pick(song, rows, { it.title }, { it.artist }, { it.durationSec })?.spotifyId
    }

    /** Spotify's results for the bare title and artist, then the title alone, judged by [com.example.juke.home.FeedMatch]. */
    private suspend fun looseSpotifyMatch(song: com.example.juke.home.FeedSong): SpotifyTrack? {
        val title = com.example.juke.home.FeedMatch.libraryQuery(song)
        for (query in listOf("$title ${song.artist}", title)) {
            val items = SpotifyApi.search(query, listOf("track")).tracks?.items.orEmpty().take(10)
            com.example.juke.home.FeedMatch.pick(song, items, { it.name }, { t -> t.artists.joinToString(", ") { it.name } }, { it.durationMs / 1000 })
                ?.let { return it }
        }
        return null
    }

    fun playInstant(song: SpotdownSong) {
        if (JamControls.playNow(listOf(song.toJamPick()))) return
        playInstantLocal(song)
    }

    /** Gives a song that was saved without artwork the one the room has, so the player and queue show it. */
    fun adoptArtwork(track: Track, url: String) {
        viewModelScope.launch {
            val updated = track.copy(thumbnailUri = url)
            withContext(Dispatchers.IO) { trackDao.insertTrack(updated.toEntity()) }
            playbackManager.replaceTrackInQueue(track.uuid, updated, seamlessIfPlaying = true)
            _uiState.update { state ->
                state.copy(
                    queue = state.queue.map { if (it.uuid == track.uuid) updated else it },
                    currentTrack = if (state.currentTrack?.uuid == track.uuid) updated else state.currentTrack
                )
            }
        }
    }

    /** Streams and plays on this phone only; the Jam's follower uses this to start the room's song. */
    fun playInstantLocal(song: SpotdownSong) {
        // De-duplicate: if a stream request is already live for this song, ignore the tap.
        val requestKey = song.spotifyId?.takeIf { it.isNotBlank() }
            ?: "${song.title.lowercase().trim()}-${song.artist.lowercase().trim()}"
        if (!activeStreamRequests.add(requestKey)) {
            Log.d("MusicViewModel", "playInstant ignored — already in progress for: ${song.title}")
            return
        }

        viewModelScope.launch {
            try {
                // 1. Check if already downloaded
                val durationSec = SpotifyApi.parseDuration(song.duration)
                val candidates = trackDao.findTracksByTitleAndDuration(song.title, durationSec)
                val existingTrack = candidates.find {
                    ArtistUtils.areArtistsEqual(it.artist, song.artist)
                }

                if (existingTrack?.localUri != null &&
                    !com.example.juke.services.LocalAudio.needsFreshStream(existingTrack.localUri, existingTrack.isStream)
                ) {
                    Log.d(
                        "MusicViewModel",
                        "Track exists locally, playing from storage: ${song.title}"
                    )
                    var local = existingTrack.toTrack()
                    // A record saved without artwork takes the one we were just given, and keeps it
                    if (local.thumbnailUri.isNullOrBlank() && song.thumbnail.isNotBlank()) {
                        local = local.copy(thumbnailUri = song.thumbnail)
                        trackDao.insertTrack(local.toEntity())
                    }
                    playTrackLocal(local)
                    return@launch
                }

                // 2. Not downloaded -> Stream instantly from direct HTTP URL.
                // ExoPlayer's CacheDataSource streams from the network URL immediately
                // while FastDownloader saves the full file to disk in the background.
                Log.d(
                    "MusicViewModel",
                    "Track not local, starting instant HTTP stream: ${song.title}"
                )
                _uiState.update { it.copy(isLoading = true) }

                try {
                    val httpTrack = withContext(Dispatchers.IO) {
                        resolveInstantStream(song, playNext = false)
                    }

                    // Play immediately from the HTTP URL
                    playTrackLocal(httpTrack)

                    // Hydrate lyrics and YT video ID off the critical path
                    if (httpTrack.ytVideoId.isNullOrBlank()) {
                        refreshYtVideoId(httpTrack)
                    }

                    _uiState.update { it.copy(isLoading = false) }
                    queueManager.notifyDownloadStarted(httpTrack, addToUi = false)

                    Log.d("MusicViewModel", "Instant HTTP stream playing: ${song.title}")

                } catch (e: Exception) {
                    Log.e("MusicViewModel", "Instant play failed (stream fetch): ${e.message}", e)
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            error = e.userMessage("Couldn't play this song. Try again.")
                        )
                    }

                    // Fallback: Queue normal download (will play if user waits or clicks again)
                    addToDownloadQueue(song, shouldPlayAfterDownload = true)
                }

            } catch (e: Exception) {
                Log.e("MusicViewModel", "Instant play failed: ${e.message}", e)
                _uiState.update { it.copy(isLoading = false) }
            } finally {
                // Always release the guard so the user can retry after a failure
                activeStreamRequests.remove(requestKey)
            }
        }
    }

    /**
     * Download a simplified Spotify track (album context) and queue it to play next.
     *
     * Duplicate suppression key: `"title-artist"` while the operation is pending, with
     * additional checks against active download state to avoid parallel duplicates.
     */
    fun queueSimplifiedTrackNext(track: SpotifySimplifiedTrack, album: SpotifyAlbum) {
        if (JamControls.addNext(listOf(SpotifyApi.simplifiedTrackToSong(track, album).toJamPick()))) return
        val spotdownSong = SpotifyApi.simplifiedTrackToSong(track, album)
        val key = "${spotdownSong.title}-${spotdownSong.artist}"

        if (pendingQueueOperations.contains(key)) {
            Log.d("MusicViewModel", "Ignoring duplicate queue request for: $key")
            return
        }

        // Check active download queue
        val currentState = _uiState.value
        val alreadyDownloading = currentState.downloadQueue.any {
            it.song.title == spotdownSong.title && it.song.artist == spotdownSong.artist
        } || (currentState.currentDownload?.let {
            it.song.title == spotdownSong.title && it.song.artist == spotdownSong.artist
        } == true)

        if (alreadyDownloading) {
            Log.d("MusicViewModel", "Song already downloading (queueSimplifiedTrackNext): $key")
            return
        }

        viewModelScope.launch {
            pendingQueueOperations.add(key)
            _uiState.update { it.copy(isQueueOperationInProgress = true) }

            try {
                // Skip download if already in library with a valid local file
                val existing = withContext(Dispatchers.IO) {
                    val durationSec = track.durationMs / 1000
                    trackDao.findTracksByTitleAndDuration(spotdownSong.title, durationSec)
                        .find {
                            val localPath = it.localUri
                            ArtistUtils.areArtistsEqual(
                                it.artist,
                                spotdownSong.artist
                            ) &&
                                    localPath != null &&
                                    !localPath.startsWith("http", ignoreCase = true) &&
                                    File(localPath).exists()
                        }
                        ?.toTrack()
                }

                if (existing != null) {
                    Log.d(
                        "MusicViewModel",
                        "Album track already downloaded, inserting without re-download: ${existing.title}"
                    )
                    addNext(existing)
                    return@launch
                }

                // spotdownSong created above
                val trackToQueue = withContext(Dispatchers.IO) {
                    // Notify QueueManager to prevent duplicate processing.
                    queueManager.notifyDownloadStarted(
                        Track(
                            uuid = UUID.randomUUID().toString(),
                            title = spotdownSong.title,
                            artist = spotdownSong.artist,
                            localUri = null,
                            durationSec = 0
                        )
                    )
                    resolveQueueTrack(
                        spotdownSong,
                        useStreamMode = queueManager.isStreamMode,
                        next = true
                    )
                }
                addNext(trackToQueue)
            } catch (e: Exception) {
                Log.e("MusicViewModel", "Failed to queue simplified track next: ${e.message}", e)
            } finally {
                queueManager.removeDownloadTracking(spotdownSong.title, spotdownSong.artist)
                pendingQueueOperations.remove(key)
                _uiState.update { it.copy(isQueueOperationInProgress = false) }
            }
        }
    }

    fun skipToNext() {
        playbackManager.skipToNext()
        // UI state will be updated automatically via currentTrackIdFlow
    }

    fun skipToPrevious() {
        playbackManager.skipToPrevious()
        // UI state will be updated automatically via currentTrackIdFlow
    }

    fun seekTo(positionMs: Long) {
        playbackManager.seekTo(positionMs)
        _position.value = positionMs
    }

    fun updateProgress() {
        val currentPos = playbackManager.getCurrentPosition()
        val durationMs = playbackManager.getDuration()
        _position.value = currentPos
        if (durationMs > 0 && durationMs != _uiState.value.duration) _uiState.update { it.copy(duration = durationMs) }
    }

    fun downloadAndPlay(song: SpotdownSong) {
        if (JamControls.playNow(listOf(song.toJamPick()))) return
        // Redirect to instant play logic
        playInstant(song)
    }

    val offlineAlbums = com.example.juke.repositories.OfflineAlbumStore.get(application)
    val offlineTracks = trackDao.getDownloadedTracksFlow().map { entities ->
        entities.map { it.toTrack() }.filter { track ->
            track.localUri?.let { File(it).isFile } == true
        }
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5000), emptyList())

    fun saveAlbumOffline(album: SpotifyAlbum, tracks: List<SpotifySimplifiedTrack>) {
        if (tracks.isEmpty()) return
        offlineAlbums.save(album, tracks)
        tracks.filter { it.findOfflineTrack(offlineTracks.value) == null }
            .forEach { addToDownloadQueue(SpotifyApi.simplifiedTrackToSong(it, album)) }
    }

    suspend fun downloadSong(song: SpotdownSong): Track {
        // Check if already exists
        val durationSec = SpotifyApi.parseDuration(song.duration)
        val candidates = trackDao.findTracksByTitleAndDuration(song.title, durationSec)
        val existingTrack = candidates.find {
            ArtistUtils.areArtistsEqual(it.artist, song.artist)
        }

        return if (existingTrack?.localUri != null) {
            // Already downloaded
            existingTrack.toTrack()
        } else {
            // Download directly
            musicService.smartDownloadAndIndex(song)
        }
    }

    /**
     * Schedules a song for download with de-duplication against active and pending work.
     *
     * Duplicate suppression key: `"title-artist"` for in-memory queue/download tracking.
     * The method intentionally re-checks queue/download state after DB lookup to reduce
     * race-condition duplicates between concurrent requests.
     * If the track already exists locally, download is skipped and optional immediate playback
     * is handled without queuing a redundant job.
     */
    fun addToDownloadQueue(song: SpotdownSong, shouldPlayAfterDownload: Boolean = false) {
        viewModelScope.launch {
            // Check if already in queue or downloading
            val currentState = _uiState.value
            val alreadyQueued = currentState.downloadQueue.any {
                it.song.title == song.title && it.song.artist == song.artist
            }
            val currentlyDownloading = currentState.currentDownload?.let {
                it.song.title == song.title && it.song.artist == song.artist
            } ?: false

            if (alreadyQueued || currentlyDownloading) {
                Log.d("MusicViewModel", "Song already in queue or downloading: ${song.title}")
                return@launch
            }

            // Check pending operations from other paths
            val key = "${song.title}-${song.artist}"
            if (pendingQueueOperations.contains(key)) {
                Log.d("MusicViewModel", "Song overlap with pending operation: ${song.title}")
                return@launch
            }

            // Check if already exists in database
            val durationSec = SpotifyApi.parseDuration(song.duration)
            val candidates = trackDao.findTracksByTitleAndDuration(song.title, durationSec)
            val existingTrack = candidates.find {
                ArtistUtils.areArtistsEqual(it.artist, song.artist)
            }
            if (existingTrack != null && !existingTrack.isStream &&
                existingTrack.localUri?.let { File(it).isFile } == true) {
                Log.d("MusicViewModel", "Song already downloaded: ${song.title}")
                if (shouldPlayAfterDownload) {
                    playTrackLocal(existingTrack.toTrack())
                }
                return@launch
            }

            // Re-check if already in queue or downloading (Race condition fix)
            val updatedState = _uiState.value
            val alreadyQueuedRecheck = updatedState.downloadQueue.any {
                it.song.title == song.title && it.song.artist == song.artist
            }
            val currentlyDownloadingRecheck = updatedState.currentDownload?.let {
                it.song.title == song.title && it.song.artist == song.artist
            } ?: false

            if (alreadyQueuedRecheck || currentlyDownloadingRecheck) {
                Log.d("MusicViewModel", "Song appeared in queue during DB check: ${song.title}")
                return@launch
            }

            // Re-check pending operations
            if (pendingQueueOperations.contains(key)) {
                Log.d(
                    "MusicViewModel",
                    "Song overlap with pending operation during DB check: ${song.title}"
                )
                return@launch
            }

            val downloadItem = DownloadItem(
                song = song,
                status = DownloadStatus.QUEUED,
                shouldPlayAfterDownload = shouldPlayAfterDownload
            )

            _uiState.update { state ->
                state.copy(
                    downloadQueue = state.downloadQueue + downloadItem
                )
            }

            Log.d(
                "MusicViewModel",
                "Added to queue: ${song.title} (Queue size: ${_uiState.value.downloadQueue.size})"
            )

            processDownloadQueue()
        }
    }

    private fun processDownloadQueue() {
        if (isProcessingQueue) {
            Log.d("MusicViewModel", "Already processing queue")
            return
        }

        isProcessingQueue = true
        viewModelScope.launch {
            while (_uiState.value.downloadQueue.isNotEmpty()) {
                val nextItem = _uiState.value.downloadQueue.first()

                // Move from queue to current download
                _uiState.update { state ->
                    state.copy(
                        downloadQueue = state.downloadQueue.drop(1),
                        currentDownload = nextItem.copy(status = DownloadStatus.DOWNLOADING)
                    )
                }

                // Add to QueueManager tracking
                queueManager.addDownloadTracking(
                    nextItem.song.title,
                    nextItem.song.artist,
                    "manual"
                )

                Log.d("MusicViewModel", "Starting download: ${nextItem.song.title}")

                try {
                    val track = musicService.smartDownloadAndIndex(nextItem.song)

                    // Remove from QueueManager tracking
                    queueManager.removeDownloadTracking(
                        nextItem.song.title,
                        nextItem.song.artist
                    )

                    // Download successful
                    _uiState.update { state ->
                        state.copy(
                            currentDownload = nextItem.copy(status = DownloadStatus.COMPLETED)
                        )
                    }

                    Log.d("MusicViewModel", "Download completed: ${nextItem.song.title}")
                    Toast.makeText(getApplication(), "Downloaded: ${nextItem.song.title}", Toast.LENGTH_SHORT).show()

                    // Check if this track is currently in the queue (streaming version)
                    // Since we preserve UUIDs, the track object already has the correct UUID
                    _uiState.value.currentTrack
                    val isInQueue = _uiState.value.queue.any { it.uuid == track.uuid }

                    if (isInQueue) {
                        Log.d(
                            "MusicViewModel",
                            "Downloaded track is in queue, updating UI and playback: ${track.title}"
                        )

                        // Update UI queue with downloaded version
                        val updatedQueue = _uiState.value.queue.map {
                            if (it.uuid == track.uuid) track else it
                        }
                        _uiState.update { state ->
                            state.copy(
                                queue = updatedQueue,
                                currentTrack = if (state.currentTrack?.uuid == track.uuid) track else state.currentTrack
                            )
                        }

                        // Update playback manager queue with new local file path
                        playbackManager.replaceTrackInQueue(track.uuid, track, seamlessIfPlaying = true)
                        // The notification hides its Download button on this signal, as after promoteTrackToDownload.
                        playbackManager.emitTrackPromoted(track.uuid)
                    }

                    // Play if requested
                    if (nextItem.shouldPlayAfterDownload) {
                        playTrackLocal(track)
                    }

                    clearDownloadLater(nextItem.id, 1000)

                } catch (e: Exception) {
                    Log.e(
                        "MusicViewModel",
                        "Download failed: ${nextItem.song.title} - ${e.message}"
                    )

                    // Remove from QueueManager tracking on error
                    queueManager.removeDownloadTracking(
                        nextItem.song.title,
                        nextItem.song.artist
                    )

                    // Mark as failed
                    _uiState.update { state ->
                        state.copy(
                            currentDownload = nextItem.copy(
                                status = DownloadStatus.FAILED,
                                error = e.userMessage("Download failed. Try again.")
                            )
                        )
                    }

                    clearDownloadLater(nextItem.id, 3000)
                }
            }

            isProcessingQueue = false
            Log.d("MusicViewModel", "Queue processing completed")
        }
    }

    /** Takes a finished download off the screen after a moment, without holding up the next one. */
    private fun clearDownloadLater(id: String, afterMs: Long) {
        viewModelScope.launch {
            delay(afterMs.milliseconds)
            _uiState.update { if (it.currentDownload?.id == id) it.copy(currentDownload = null) else it }
        }
    }

    fun cancelDownload(downloadId: String) {
        _uiState.update { state ->
            state.copy(
                downloadQueue = state.downloadQueue.filter { it.id != downloadId }
            )
        }
    }

    fun retryFailedDownload(downloadItem: DownloadItem) {
        viewModelScope.launch {
            // Reset the download item status and add back to queue
            val resetItem = downloadItem.copy(
                status = DownloadStatus.QUEUED,
                error = null
            )

            _uiState.update { state ->
                state.copy(
                    downloadQueue = listOf(resetItem) + state.downloadQueue
                )
            }

            Log.d("MusicViewModel", "Retrying failed download: ${downloadItem.song.title}")

            // Process the queue to start the retry
            processDownloadQueue()
        }
    }

    /** Remove a queued song; [index] picks the entry when the song is queued twice. */
    fun removeFromQueue(trackId: String, index: Int? = null) {
        com.example.juke.analytics.AnalyticsManager.log(com.example.juke.analytics.EventType.QUEUE_REMOVED, mapOf(com.example.juke.analytics.EventProperty.IN_JAM to com.example.juke.jam.JamSession.state.value.active))
        viewModelScope.launch {
            // Set loading state
            _uiState.update { it.copy(isQueueOperationInProgress = true) }

            val currentState = _uiState.value
            val currentQueue = currentState.queue
            val currentIndex = currentState.queueIndex

            // Find the track to remove
            val trackIndex = index?.takeIf { currentQueue.getOrNull(it)?.uuid == trackId }
                ?: currentQueue.indexOfFirst { it.uuid == trackId }
            if (trackIndex == -1) {
                _uiState.update { it.copy(isQueueOperationInProgress = false) }
                return@launch
            }

            // Remove from playback queue first
            val playbackResult = playbackManager.removeFromQueueAt(trackIndex, trackId)

            if (playbackResult) {
                // Keep recommendation queue in sync so deleted tracks don't reappear (unless a
                // "play next" copy of it is still queued).
                if (currentQueue.count { it.uuid == trackId } <= 1) queueManager.removeFromQueue(trackId)

                // Remove from UI queue
                val newQueue = currentQueue.toMutableList().apply { removeAt(trackIndex) }

                // Calculate new queue index
                val newQueueIndex = when {
                    trackIndex < currentIndex -> currentIndex - 1 // Track before current, shift index down
                    trackIndex == currentIndex -> currentIndex // Removing current track, keep same index (will be next track)
                    else -> currentIndex // Track after current, index unchanged
                }.coerceIn(0, newQueue.size - 1)

                // Update UI state
                _uiState.update {
                    it.copy(
                        queue = newQueue,
                        queueIndex = newQueueIndex,
                        currentTrack = newQueue.getOrNull(newQueueIndex),
                        isQueueOperationInProgress = false
                    )
                }

                Log.d("MusicViewModel", "Removed track $trackId from queue")
            } else {
                _uiState.update { it.copy(isQueueOperationInProgress = false) }
                Log.w("MusicViewModel", "Failed to remove track $trackId from playback queue")
            }
        }
    }

    fun moveInQueue(fromIndex: Int, toIndex: Int) {
        viewModelScope.launch {
            // Set loading state
            _uiState.update { it.copy(isQueueOperationInProgress = true) }

            val currentState = _uiState.value
            val currentQueue = currentState.queue
            val currentQueueIndex = currentState.queueIndex

            if (fromIndex < 0 || fromIndex >= currentQueue.size ||
                toIndex < 0 || toIndex >= currentQueue.size
            ) {
                _uiState.update { it.copy(isQueueOperationInProgress = false) }
                return@launch
            }

            // Move in playback queue first
            val playbackResult = playbackManager.moveInQueue(fromIndex, toIndex)

            if (playbackResult) {
                // Create new queue with item moved
                val newQueue = currentQueue.toMutableList().apply {
                    val item = removeAt(fromIndex)
                    add(toIndex, item)
                }

                // Calculate new queue index
                var newQueueIndex = currentQueueIndex
                if (fromIndex == currentQueueIndex) {
                    newQueueIndex = toIndex
                } else if (currentQueueIndex in (fromIndex + 1)..toIndex) {
                    newQueueIndex = currentQueueIndex - 1
                } else if (currentQueueIndex in toIndex..<fromIndex) {
                    newQueueIndex = currentQueueIndex + 1
                }

                // Update UI state
                _uiState.update {
                    it.copy(
                        queue = newQueue,
                        queueIndex = newQueueIndex,
                        currentTrack = newQueue.getOrNull(newQueueIndex),
                        isQueueOperationInProgress = false
                    )
                }

                // Sync with QueueManager
                // Pass only relevant future tracks to avoid desync
                // Reordering is the same session: keep what was already played and recommended.
                val queueManagerTracks = newQueue.drop(newQueueIndex)
                if (queueManagerTracks.isNotEmpty()) {
                    queueManager.updateHistory(newQueue.take(newQueueIndex))
                    queueManager.initializeQueue(queueManagerTracks, preserveHistory = true)
                }

                Log.d("MusicViewModel", "Moved track from index $fromIndex to $toIndex")
            } else {
                _uiState.update { it.copy(isQueueOperationInProgress = false) }
                Log.w("MusicViewModel", "Failed to move track in playback queue")
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        playbackManager.release()
        queueManager.cleanup()
    }

    fun toggleFavorite(track: Track) {
        viewModelScope.launch {
            val newStatus = !track.isFavourite
            com.example.juke.analytics.AnalyticsManager.log(com.example.juke.analytics.EventType.FAVORITE_TOGGLED, mapOf(com.example.juke.analytics.EventProperty.FAVORITE to newStatus))
            trackDao.updateTrackFavourite(track.uuid, newStatus)

            // Emit to PlaybackManager so everyone stays in sync (including ourselves via the flow above)
            playbackManager.emitFavouriteChanged(track.uuid, newStatus)

            // We don't need to manually update _uiState here anymore because
            // the collector above will handle it for both local and remote changes.
        }
    }

    // Sleep Timer
    val sleepTimerRemaining = playbackManager.sleepTimerRemaining

    fun startSleepTimer(minutes: Int) {
        com.example.juke.analytics.AnalyticsManager.log(com.example.juke.analytics.EventType.SLEEP_TIMER_STARTED, mapOf(com.example.juke.analytics.EventProperty.MINUTES to minutes))
        playbackManager.startSleepTimer(minutes)
    }

    fun cancelSleepTimer() {
        playbackManager.cancelSleepTimer()
    }



    private val artworkTried = HashSet<String>()

    /** Saved songs that never got a cover: look them all up on Spotify (50 per request) so the library shows them too. */
    private fun backfillArtwork() = viewModelScope.launch(Dispatchers.IO) {
        try {
            val missing = (trackDao.getAllTracks() + trackDao.getStreamTracks()).filter { it.thumbnailUri.isNullOrBlank() && !it.spotifyId.isNullOrBlank() }
            missing.chunked(50).forEach { chunk ->
                val byId = SpotifyApi.getTracks(chunk.map { it.spotifyId!! }).associateBy { it.id }
                chunk.forEach { t -> byId[t.spotifyId]?.album?.images?.firstOrNull()?.url?.let { trackDao.updateThumbnail(t.uuid, it) } }
            }
            if (missing.isNotEmpty()) Log.d("MusicViewModel", "Backfilled artwork for up to ${missing.size} songs")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("MusicViewModel", "Artwork backfill failed: ${e.message}")
        }
    }

    /** A song saved without a cover (or whose cover file is gone) gets it from Spotify by id, once per session. */
    private fun refreshArtwork(track: Track) {
        val art = track.thumbnailUri
        val missing = art.isNullOrBlank() || (!art.startsWith("http") && !File(art.removePrefix("file://")).exists())
        val spotifyId = track.spotifyId
        if (!missing || spotifyId.isNullOrBlank() || !artworkTried.add(track.uuid)) return
        viewModelScope.launch {
            try {
                val url = withContext(Dispatchers.IO) { SpotifyApi.getTrack(spotifyId).album.images.firstOrNull()?.url } ?: return@launch
                val updated = withContext(Dispatchers.IO) {
                    val latest = trackDao.getTrackByUuid(track.uuid)?.toTrack() ?: track
                    latest.copy(thumbnailUri = url).also { trackDao.insertTrack(it.toEntity()) }
                }
                queueManager.replaceTrackInQueue(track.uuid, updated)
                updateTrackInUiState(updated)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("MusicViewModel", "Couldn't refetch artwork for ${track.title}: ${e.message}")
            }
        }
    }

    /**
     * Finds lyrics (device LRCLib with the trust rules, then the JUKES server, then device YouTube
     * sources) and stores them. Also what the player menu's "Refresh lyrics" runs. When the server
     * says it is still aligning better lyrics, it is asked once more after the delay it gives.
     */
    fun refreshLyrics(track: Track) {
        if (lyricsRefreshJobs[track.uuid]?.isActive == true) return
        _lyricsSearching.update { it + track.uuid }
        lyricsRefreshJobs[track.uuid] = viewModelScope.launch {
            Log.d("MusicViewModel", "Refreshing lyrics for: ${track.title}")
            try {
                for (round in 0..1) {
                    var retryAfterMs: Long? = null
                    val result = withContext(Dispatchers.IO) {
                        fetchLyricsWithRetry {
                            val latest = trackDao.getTrackByUuid(track.uuid)?.toTrack() ?: track
                            SpotifyApi.searchLyrics(
                                title = latest.title,
                                artist = latest.artist,
                                duration = latest.durationSec,
                                ytVideoId = latest.ytVideoId,
                                onRetryAfter = { retryAfterMs = it }
                            )
                        }
                    }
                    if (result != null) storeLyrics(track, result) else Log.d("MusicViewModel", "No lyrics found for: ${track.title}")
                    val wait = retryAfterMs ?: break
                    // Only worth waiting while the song is still the one playing.
                    if (round == 1 || _uiState.value.currentTrack?.uuid != track.uuid) break
                    delay(wait.coerceIn(5_000L, 120_000L).milliseconds)
                    if (_uiState.value.currentTrack?.uuid != track.uuid) break
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("MusicViewModel", "Failed to refresh lyrics: ${e.message}", e)
            } finally {
                lyricsRefreshJobs.remove(track.uuid)
                _lyricsSearching.update { it - track.uuid }
            }
        }
    }

    private suspend fun storeLyrics(track: Track, result: com.example.juke.models.LRCLibResult) {
        Log.d("MusicViewModel", "New lyrics found for: ${track.title}")
        val updatedTrack = withContext(Dispatchers.IO) {
            database.withTransaction {
                val latest = trackDao.getTrackByUuid(track.uuid)?.toTrack() ?: track
                // Stored timing that fails the trust rules (saved before they existed) is replaced too.
                val keptSynced = latest.syncedLyrics?.takeIf { !hasUntrustedTiming(it, latest.durationSec) }
                val refreshedTrack = latest.withUpdatedLyrics(
                    syncedLyrics = result.syncedLyrics?.takeIf { it.isNotBlank() } ?: keptSynced,
                    plainLyrics = result.plainLyrics?.takeIf { it.isNotBlank() } ?: latest.plainLyrics
                )
                trackDao.insertTrack(refreshedTrack.toEntity())
                refreshedTrack
            }
        }
        queueManager.replaceTrackInQueue(track.uuid, updatedTrack)
        updateTrackInUiState(updatedTrack)
    }

    private fun hasUntrustedTiming(synced: String, durationSec: Int?): Boolean =
        !com.example.juke.models.LyricsTrust.hasRenderableLine(synced) || com.example.juke.models.LyricsTrust.timingProblem(
            com.example.juke.models.LyricsTrust.stampsMs(synced), durationSec?.let { it * 1000L }) != null

    fun refreshYtVideoId(track: Track) {
        if (!track.ytVideoId.isNullOrBlank()) return

        viewModelScope.launch {
            Log.d("MusicViewModel", "Async fetching YT video ID for: ${track.title}")
            try {
                val ytVideoId = withContext(Dispatchers.IO) {
                    JukesApi.matchVideoId(track.title, track.artist, track.durationSec)
                }

                if (ytVideoId.isNullOrBlank()) {
                    Log.d("MusicViewModel", "No YT video ID found for: ${track.title}")
                    return@launch
                }

                Log.d("MusicViewModel", "New YT video ID found for: ${track.title} -> $ytVideoId")

                // Persist with freshest DB snapshot to avoid overwriting newly hydrated metadata.
                val persistedTrack = withContext(Dispatchers.IO) {
                    database.withTransaction {
                        val latest = trackDao.getTrackByUuid(track.uuid)?.toTrack() ?: track
                        val updated = latest.copy(ytVideoId = ytVideoId)
                        trackDao.insertTrack(updated.toEntity())
                        updated
                    }
                }

                _uiState.update { state ->
                    val updatedQueue = state.queue.map { queuedTrack ->
                        if (queuedTrack.uuid == track.uuid) queuedTrack.copy(ytVideoId = ytVideoId)
                        else queuedTrack
                    }

                    val updatedCurrentTrack = if (state.currentTrack?.uuid == track.uuid) {
                        state.currentTrack.copy(ytVideoId = ytVideoId)
                    } else {
                        state.currentTrack
                    }

                    state.copy(
                        queue = updatedQueue,
                        currentTrack = updatedCurrentTrack
                    )
                }

                // Keep QueueManager in sync so recommendation seeding can use hydrated video IDs.
                queueManager.replaceTrackInQueue(track.uuid, persistedTrack)

            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("MusicViewModel", "Failed to async fetch YT video ID: ${e.message}", e)
            }
        }
    }

    // Volume Booster
    val boosterLevel = playbackManager.audioEffectController.boosterLevel
    val bassLevel = playbackManager.audioEffectController.bassLevel
    fun setBassLevel(level: Int) = playbackManager.audioEffectController.setBassLevel(level)
    val isBoosterEnabled = playbackManager.audioEffectController.isBoosterEnabled

    fun toggleVolumeBooster(enabled: Boolean) {
        playbackManager.audioEffectController.setBoosterEnabled(enabled)
    }

    fun setVolumeBoosterLevel(level: Int) {
        playbackManager.audioEffectController.setBoosterLevel(level)
    }

    // Volume Normalization
    val isNormalizationEnabled = playbackManager.audioEffectController.isNormalizationEnabled

    fun toggleVolumeNormalization(enabled: Boolean) {
        playbackManager.audioEffectController.setNormalizationEnabled(enabled)
    }

    val loudnessLevel = playbackManager.audioEffectController.loudnessLevel
    val allowLoudnessBoost = playbackManager.audioEffectController.allowLoudnessBoost
    val loudnessTargetLufs = playbackManager.audioEffectController.targetLufs
    val measuredTrackCount = playbackManager.audioEffectController.measuredTrackCount
    val isEvenOutEnabled = playbackManager.audioEffectController.isEvenOutEnabled

    fun setLoudnessLevel(level: com.example.juke.audio.LoudnessLevel) =
        playbackManager.audioEffectController.setLoudnessLevel(level)

    fun setAllowLoudnessBoost(allow: Boolean) =
        playbackManager.audioEffectController.setAllowLoudnessBoost(allow)

    fun toggleEvenOut(enabled: Boolean) =
        playbackManager.audioEffectController.setEvenOutEnabled(enabled)

    val loudnessMode = playbackManager.audioEffectController.loudnessMode

    fun setLoudnessMode(mode: com.example.juke.audio.LoudnessMode) =
        playbackManager.audioEffectController.setLoudnessMode(mode)

    fun songOffsetDb(mediaId: String): Float = playbackManager.audioEffectController.songOffsetDb(mediaId)

    fun setSongOffsetDb(mediaId: String, db: Float) =
        playbackManager.audioEffectController.setSongOffsetDb(mediaId, db)

    // Recommendation Settings
    private val settingsPrefs = getApplication<Application>().getSharedPreferences(
        "music_settings_prefs",
        android.content.Context.MODE_PRIVATE
    )

    // Add Romanized Lyrics persistent state here:
    private val _isRomanizedLyricsEnabled = MutableStateFlow(
        settingsPrefs.getBoolean("romanized_lyrics_enabled", false)
    )
    val isRomanizedLyricsEnabled: StateFlow<Boolean> = _isRomanizedLyricsEnabled.asStateFlow()

    private val _isMiniPlayerLyricsEnabled = MutableStateFlow(
        settingsPrefs.getBoolean("miniplayer_lyrics_enabled", true)
    )
    val isMiniPlayerLyricsEnabled: StateFlow<Boolean> = _isMiniPlayerLyricsEnabled.asStateFlow()

    fun toggleRomanizedLyrics() {
        val enabled = !_isRomanizedLyricsEnabled.value
        _isRomanizedLyricsEnabled.value = enabled
        settingsPrefs.edit { putBoolean("romanized_lyrics_enabled", enabled) }
    }

    fun toggleMiniPlayerLyrics(enabled: Boolean) {
        _isMiniPlayerLyricsEnabled.value = enabled
        settingsPrefs.edit { putBoolean("miniplayer_lyrics_enabled", enabled) }
        Log.d("MusicViewModel", "Mini-Player Lyrics set to $enabled")
    }

    private val _recommendationCount =
        MutableStateFlow(settingsPrefs.getInt("recommendation_count", 5))
    val recommendationCount: StateFlow<Int> = _recommendationCount.asStateFlow()

    fun setRecommendationCount(count: Int) {
        val clampedCount = count.coerceIn(3, 15)
        _recommendationCount.value = clampedCount
        settingsPrefs.edit { putInt("recommendation_count", clampedCount) }
        Log.d("MusicViewModel", "Recommendation count set to $clampedCount")
    }

    // Market Code Settings (ISO 3166-1 alpha-2)
    private val _marketCode = MutableStateFlow(
        settingsPrefs.getString("spotify_market_code", "IN") ?: "IN"
    )
    val marketCode: StateFlow<String> = _marketCode.asStateFlow()

    fun setMarketCode(code: String) {
        // Validate it's a 2-letter code
        val validCode = code.uppercase().take(2)
        _marketCode.value = validCode
        settingsPrefs.edit { putString("spotify_market_code", validCode) }
        Log.d("MusicViewModel", "Market code set to $validCode")
    }


    private suspend fun loadRestoredQueue() {
        try {
            // Get track IDs from SharedPreferences
            val prefs = getApplication<Application>().getSharedPreferences(
                "playback_state_prefs",
                android.content.Context.MODE_PRIVATE
            )
            val trackIds = prefs.getString("queue_track_ids", "") ?: ""
            val savedIndex = prefs.getInt("queue_start_index", 0)

            if (trackIds.isEmpty()) return

            val ids = trackIds.split(",")
            val tracks = withContext(Dispatchers.IO) {
                ids.mapNotNull { id ->
                    try {
                        trackDao.getTrackByUuid(id)?.toTrack()
                    } catch (_: Exception) {
                        null
                    }
                }
            }

            if (tracks.isNotEmpty()) {
                val currentTrack = tracks.getOrNull(savedIndex)
                _uiState.update {
                    it.copy(
                        queue = tracks,
                        queueIndex = savedIndex,
                        currentTrack = currentTrack,
                        duration = currentTrack?.durationSec?.toLong()?.times(1000) ?: 0L
                    )
                }

                // DO NOT call queueManager.initializeQueue() here!
                // PlaybackService.restorePlaybackState() already initialized QueueManager
                // Calling it again causes duplicate tracks

                Log.d(
                    "MusicViewModel",
                    "Restored queue with ${tracks.size} tracks, current index: $savedIndex"
                )
            }
        } catch (e: Exception) {
            Log.e("MusicViewModel", "Failed to load restored queue: ${e.message}", e)
        }
    }

    /**
     * Set queue from Spotify tracks (Artist and Playlist screens, a handoff from another device)
     * Plays the first track, then queues the remaining tracks in parallel batches
     */
    fun setQueueFromSpotifyTracks(spotifyTracks: List<SpotifyTrack>, startIndex: Int = 0, from: PlayContext? = null) {
        setPlayContext(from)
        if (JamControls.playNow(spotifyTracks.drop(startIndex).map { it.toJamPick() })) return
        if (spotifyTracks.isEmpty() || startIndex >= spotifyTracks.size) return
        loadListQueue(spotifyTracks.drop(startIndex).map { SpotifyApi.spotifyTrackToSong(it) })
    }

    /**
     * Set queue from Simplified tracks (for Album screen)
     * Downloads the first track and queues the remaining tracks in parallel batches
     */
    fun setQueueFromSimplifiedTracks(
        simplifiedTracks: List<SpotifySimplifiedTrack>,
        album: SpotifyAlbum,
        startIndex: Int = 0,
        from: PlayContext? = null
    ) {
        setPlayContext(from)
        if (JamControls.playNow(simplifiedTracks.drop(startIndex).map { SpotifyApi.simplifiedTrackToSong(it, album).toJamPick() })) return
        if (simplifiedTracks.isEmpty() || startIndex >= simplifiedTracks.size) return
        loadListQueue(simplifiedTracks.drop(startIndex).map { SpotifyApi.simplifiedTrackToSong(it, album) })
    }

    private var listQueueJob: Job? = null

    /**
     * Plays [songs] as the queue (a playlist, album, or a handoff from another device): the first song
     * alone first, so on a slow network nothing competes with it, then the rest [LIST_QUEUE_BATCH] at a
     * time in parallel, each batch placed in order after the songs already queued. A newer list (or a Jam)
     * stops an older one still loading.
     */
    private fun loadListQueue(songs: List<SpotdownSong>) {
        listQueueJob?.cancel()
        listQueueJob = viewModelScope.launch {
            try {
                val first = songs.first()
                playInstant(first)
                // Wait until the first song really plays (it may need a while on a slow network), not a fixed delay
                withTimeoutOrNull(FIRST_SONG_WAIT_MS.milliseconds) {
                    uiState.first { st -> st.isPlaying && st.currentTrack?.let { isSameSong(it, first) } == true }
                }
                val placed = mutableListOf<Track>()
                for (batch in songs.drop(1).chunked(LIST_QUEUE_BATCH)) {
                    if (com.example.juke.jam.JamSession.state.value.active) return@launch
                    val tracks = coroutineScope {
                        batch.map { song ->
                            async(Dispatchers.IO) {
                                try { resolveQueueTrack(song, queueManager.isStreamMode) }
                                catch (e: CancellationException) { throw e }
                                catch (e: Exception) { Log.w("MusicViewModel", "Skipped '${song.title}': ${e.message}"); null }
                            }
                        }.awaitAll().filterNotNull()
                    }
                    if (tracks.isEmpty()) continue
                    placed += tracks
                    // Re-place every queued song of this list that hasn't played yet plus the new batch, right
                    // after the current song: one "play next" per song would reverse their order.
                    val state = _uiState.value
                    val ahead = state.queue.drop(state.queueIndex + 1).mapTo(HashSet()) { it.uuid }
                    val upcoming = placed.filter { it.uuid in ahead } + tracks
                    while (_uiState.value.isQueueOperationInProgress) delay(50.milliseconds)
                    val done = kotlinx.coroutines.CompletableDeferred<Unit>()
                    placeLibraryTracks(upcoming.distinctBy { it.uuid }, next = true) { done.complete(Unit) }
                    done.await()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("MusicViewModel", "Error loading list queue: ${e.message}", e)
            }
        }
    }

    private fun isSameSong(track: Track, song: SpotdownSong): Boolean =
        (song.spotifyId != null && track.spotifyId == song.spotifyId) ||
            (track.title.equals(song.title, true) && ArtistUtils.areArtistsEqual(track.artist, song.artist))

    /**
     * Fetch a song to this phone's stream cache without playing it or saving it to the library, so it
     * plays from disk when its turn comes (a Jam's upcoming songs). Null if it couldn't be fetched.
     */
    suspend fun prefetchStream(song: SpotdownSong, pinned: Set<String> = emptySet()): Track? = withContext(Dispatchers.IO) {
        try {
            musicService.streamTrack(
                song = song,
                pinnedUuids = _uiState.value.queue.mapTo(HashSet()) { it.uuid } + pinned,
                fetchLyricsSynchronously = false,
                fetchYtVideoIdSynchronously = false
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("MusicViewModel", "Prefetch failed for '${song.title}': ${e.message}")
            null
        }
    }

    /** Play a song [prefetchStream] fetched earlier: saved now that it plays, like any streamed song. */
    fun playPrefetchedLocal(track: Track) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { trackDao.insertTrack(track.toEntity()) }
            playTrackLocal(track)
            if (track.ytVideoId.isNullOrBlank()) refreshYtVideoId(track)
        }
    }


    /** Every downloaded song with its artist, album, like, playlist and skip activity, for the Free up space filters. */
    suspend fun loadCleanupSongs(): List<CleanupSong> = withContext(Dispatchers.IO) {
        val suggested = getPurgeableTracks()
        // Suggestions first: they keep the built-in rule's own order.
        val songs = (suggested + trackDao.getDownloadedTracksLight(Int.MAX_VALUE).map { it.toTrack() }).distinctBy { it.uuid }
        val library = trackDao.getRecentlyPlayedLight(Int.MAX_VALUE).map { it.toTrack() }
        val keys = (library + songs).associate { it.uuid to RecommenderApi.songKey(it.title, it.artist) }
        val now = System.currentTimeMillis()
        // In batches: older Android versions allow 999 values per query.
        val exposures = keys.values.distinct().chunked(500).flatMap { database.songExposureDao().getAll(it) }
        // Play counts missed songs that were tapped to start a queue, so a start is evidence of its own.
        val zone = java.time.ZoneId.systemDefault()
        val startedOn = exposures.mapNotNull { e ->
            e.lastPlayAt?.let { e.songKey to java.time.Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
        }.toMap()
        val skippedKeys = exposures
            .map { Variety.decayed(it, now) }
            .filter { it.skipScore > it.playScore }
            .mapTo(HashSet()) { it.songKey }
        buildCleanupSongs(
            songs = songs,
            library = library,
            sizes = songs.associate { it.uuid to localFileSize(it.localUri) },
            playlistIds = database.playlistDao().getAllPlaylistTrackUuids().toSet(),
            followedIds = FollowedArtists.snapshot(getApplication()),
            skippedIds = keys.filterValues { it in skippedKeys }.keys,
            suggestedIds = suggested.mapTo(HashSet()) { it.uuid },
            startedOn = keys.mapNotNull { (id, key) -> startedOn[key]?.let { id to it } }.toMap()
        )
    }

    /** Downloads store a plain path; imported songs store a file: URI. */
    private fun localFileSize(uri: String?): Long = runCatching {
        when {
            uri == null -> 0L
            uri.startsWith("file:") -> java.io.File(java.net.URI(uri)).length()
            else -> java.io.File(uri).length()
        }
    }.getOrDefault(0L)

    private suspend fun getPurgeableTracks(): List<Track> {
        return withContext(Dispatchers.IO) {
            val calendar = java.util.Calendar.getInstance()

            // 14 days ago for last played
            calendar.add(java.util.Calendar.DAY_OF_YEAR, -14)
            val lastPlayedThresholdDate = calendar.time
            val lastPlayedThreshold = java.text.SimpleDateFormat(
                "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
                java.util.Locale.US
            ).format(lastPlayedThresholdDate)

            // Reset and go back 30 days for downloads
            calendar.time = java.util.Date()
            calendar.add(java.util.Calendar.DAY_OF_YEAR, -30)
            val downloadedThreshold = calendar.timeInMillis

            val candidates = trackDao.getPurgeableTracks(lastPlayedThreshold, downloadedThreshold)

            // Map to Track model
            // Note: Broken files (ghost tracks) are not explicitly searched for here to avoid
            // scanning the entire library file system, but they will be included if they match the SQL criteria.
            candidates.map { it.toTrack() }
        }
    }

    /** Songs waiting out their 5-second Undo on the Free up space screen. */
    data class PurgeState(
        val pending: PendingLibraryRemoval? = null,
        val committing: Boolean = false,
        val failed: Boolean = false
    )

    private val _purgeState = MutableStateFlow(PurgeState())
    val purgeState: StateFlow<PurgeState> = _purgeState.asStateFlow()

    // Lives here, not in the screen, so leaving the screen doesn't drop the deletion.
    private val purgeUndo = LibraryRemovalUndo(
        scope = viewModelScope,
        commit = { musicService.deleteTracksAndFiles(it.tracks, reportErrors = true) },
        onChanged = { pending, committing -> _purgeState.update { it.copy(pending = pending, committing = committing) } },
        onFailure = { _purgeState.update { it.copy(failed = true) } }
    )

    fun stagePurge(tracks: List<Track>) {
        dismissPurgeFailure()
        viewModelScope.launch { purgeUndo.stage(PendingLibraryRemoval(tracks)) }
    }

    fun undoPurge() {
        purgeUndo.undo()
    }

    fun dismissPurgeFailure() {
        _purgeState.update { it.copy(failed = false) }
    }

    enum class QueueTool { SHUFFLE_UPCOMING, SORT_UPCOMING, CLEAR_PLAYED }

    /** Power tools for the queue. The playing song and its position are untouched. */
    fun applyQueueTool(tool: QueueTool) {
        val state = _uiState.value
        val current = state.currentTrack ?: return
        val index = state.queueIndex
        val queue = state.queue
        if (index !in queue.indices) return
        val played = queue.take(index)
        val upcoming = queue.drop(index + 1)
        val newQueue = when (tool) {
            QueueTool.SHUFFLE_UPCOMING -> played + current + upcoming.shuffled()
            QueueTool.SORT_UPCOMING -> played + current + upcoming.sortedBy { it.title.lowercase() }
            QueueTool.CLEAR_PLAYED -> listOf(current) + upcoming
        }
        val newIndex = newQueue.indexOfFirst { it.uuid == current.uuid }
        _uiState.update { it.copy(queue = newQueue, queueIndex = newIndex) }
        playbackManager.setQueue(newQueue, newIndex, playbackManager.getCurrentPosition(), keepShuffleMode = false)
        Toast.makeText(
            getApplication(),
            when (tool) {
                QueueTool.SHUFFLE_UPCOMING -> "Shuffled ${upcoming.size} upcoming songs"
                QueueTool.SORT_UPCOMING -> "Upcoming songs sorted A–Z"
                QueueTool.CLEAR_PLAYED -> "Cleared ${played.size} played songs"
            },
            Toast.LENGTH_SHORT
        ).show()
    }

    /** Default name offered when saving the queue: after the song it grew from. */
    fun suggestedQueuePlaylistName(): String {
        val seed = _uiState.value.queue.firstOrNull()?.title ?: _uiState.value.currentTrack?.title
        return if (seed != null) "$seed Mix"
        else "Queue " + java.text.SimpleDateFormat("MMM d, HH:mm", java.util.Locale.getDefault()).format(java.util.Date())
    }

    /**
     * Save the queue (played, playing and ready songs, once each) as a playlist named [name]. With
     * [includeWaiting] the greyed Up Next songs are matched on Spotify and added after them; they
     * download in the background like a playlist import and survive the app closing.
     */
    fun saveQueueAsPlaylist(name: String, includeWaiting: Boolean) {
        val queue = _uiState.value.queue.distinctBy { it.uuid }
        val waitingIds = if (includeWaiting) pendingSongs.value.map { it.id } else emptyList()
        if (queue.isEmpty() && waitingIds.isEmpty()) return
        val title = name.trim().ifBlank { suggestedQueuePlaylistName() }
        viewModelScope.launch {
            val id = UUID.randomUUID().toString()
            withContext(Dispatchers.IO) {
                // Playlist rows reference tracks by uuid, so streamed tracks must exist in the library table first.
                queue.forEach { trackDao.insertTrack(it.toEntity()) }
                val playlistDao = database.playlistDao()
                playlistDao.insertPlaylist(
                    PlaylistEntity(
                        id = id, name = title, trackCount = queue.size, createdAt = System.currentTimeMillis()
                    )
                )
                queue.forEachIndexed { i, t ->
                    playlistDao.insertPlaylistTrackIfAbsent(id, t.uuid, i)
                }
            }
            Toast.makeText(
                getApplication(),
                if (waitingIds.isEmpty()) "Saved ${queue.size} songs as \"$title\""
                else "Saved \"$title\"; adding ${waitingIds.size} waiting songs in the background",
                Toast.LENGTH_SHORT
            ).show()
            if (waitingIds.isNotEmpty()) {
                val tracks = withContext(Dispatchers.IO) { queueManager.spotifyTracksForPending(waitingIds) }
                PlaylistImportManager.get(getApplication()).enqueueMore(id, tracks, startPosition = queue.size)
            }
        }
    }

    private val refetchingUuids = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /**
     * The audio of [track] is the wrong song: refetch it from a different source and swap it into the
     * queue in place (same position). The rejected source is remembered for later pulls of this song.
     */
    fun refetchTrack(track: Track) {
        if (!refetchingUuids.add(track.uuid)) return
        viewModelScope.launch {
            Toast.makeText(getApplication(), "Fetching \"${track.title}\" from another source…", Toast.LENGTH_SHORT).show()
            try {
                val updated = withContext(Dispatchers.IO) {
                    musicService.refetchTrack(track).also { fresh ->
                        // Streams are not persisted by the service; keep the queue entry restorable.
                        if (fresh.isStream) trackDao.insertTrack(fresh.toEntity())
                    }
                }
                // The song from the new source starts over from 0:00 (a playing one keeps playing).
                playbackManager.replaceTrackInQueue(track.uuid, updated, restartFromStart = true)
                queueManager.replaceTrackInQueue(track.uuid, updated)
                _uiState.update { state ->
                    state.copy(
                        currentTrack = if (state.currentTrack?.uuid == track.uuid) updated else state.currentTrack,
                        queue = state.queue.map { if (it.uuid == track.uuid) updated else it }
                    )
                }
                Toast.makeText(getApplication(), "Replaced with a new source", Toast.LENGTH_SHORT).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("MusicViewModel", "Refetch failed for ${track.title}: ${e.message}", e)
                Toast.makeText(getApplication(), e.userMessage("Couldn't refetch this song. Try again."), Toast.LENGTH_LONG).show()
            } finally {
                refetchingUuids.remove(track.uuid)
            }
        }
    }

    fun promoteTrackToDownload(track: Track) {
        if (!track.isStream) return

        viewModelScope.launch {
            try {
                _uiState.update { it.copy(isLoading = true) }
                val updatedTrack = withContext(Dispatchers.IO) {
                    musicService.promoteStreamToDownload(track)
                }

                // Replace in PlaybackManager's MediaController queue so ExoPlayer uses the new file
                playbackManager.replaceTrackInQueue(track.uuid, updatedTrack, seamlessIfPlaying = true)

                // Replace in QueueManager's internal queue so pre-fetch doesn't see stale paths
                queueManager.replaceTrackInQueue(track.uuid, updatedTrack)

                // Update UI with the new downloaded track
                _uiState.update { state ->
                    val newQueue = state.queue.map {
                        if (it.uuid == track.uuid) updatedTrack else it
                    }
                    state.copy(
                        currentTrack = if (state.currentTrack?.uuid == track.uuid) updatedTrack else state.currentTrack,
                        queue = newQueue,
                        isLoading = false
                    )
                }
                // Signal PlaybackService so it updates the notification layout (hides Download button)
                playbackManager.emitTrackPromoted(track.uuid)
                Log.d("MusicViewModel", "Promoted track to download: ${track.title}")
                Toast.makeText(getApplication(), "Downloaded: ${track.title}", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Log.e("MusicViewModel", "Failed to promote track: ${e.message}", e)
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        error = e.userMessage("Download failed. Try again.")
                    )
                }
            }
        }
    }
}
