package com.example.juke.services

import android.content.Context
import android.media.audiofx.Equalizer
import android.util.Log
import androidx.core.content.edit
import androidx.media3.common.util.UnstableApi
import com.example.juke.audio.GainPlanner
import com.example.juke.audio.LoudnessLevel
import com.example.juke.audio.LoudnessStore
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Controls audio effects (Equalizer and Volume Booster) for media playback.
 * Attaches to ExoPlayer via audio session ID.
 */
@androidx.annotation.OptIn(UnstableApi::class)
class AudioEffectController private constructor(context: Context) {

    companion object {
        @Volatile private var instance: AudioEffectController? = null
        private val VIDEO_ID = Regex("[A-Za-z0-9_-]{11}")
        private val UUID_HEX = Regex("[0-9a-f]{32}|[0-9a-f-]{36}")
        private const val SPEAKER_OFFSET_DB = 1f
        private const val SERVER_REFRESH_MS = 10 * 60_000L

        /** One controller per process: the service owns the audio session, the UI drives the same object. */
        fun get(context: Context): AudioEffectController =
            instance ?: synchronized(this) {
                instance ?: AudioEffectController(context.applicationContext).also { instance = it }
            }
    }


    private val tag = "AudioEffectController"
    private val prefs = context.getSharedPreferences("audio_effects_prefs", Context.MODE_PRIVATE)

    private var equalizer: Equalizer? = null
    /** Volume/bass boost runs in ExoPlayer's audio sink (see BoostAudioProcessor). */
    val boostProcessor = BoostAudioProcessor()
    val edgeSilence = EdgeSilenceProcessor()
    private var currentAudioSessionId: Int = 0

    // Equalizer state (10 bands)
    private val _equalizerBands = MutableStateFlow(loadEqualizerBands())

    private val _isEqualizerEnabled = MutableStateFlow(prefs.getBoolean("equalizer_enabled", false))

    // Volume booster state (0-100%)
    private val _boosterLevel = MutableStateFlow(prefs.getInt("booster_level", 0))
    val boosterLevel: StateFlow<Int> = _boosterLevel.asStateFlow()

    // Bass boost level (0-100%), independent of the volume boost
    private val _bassLevel = MutableStateFlow(prefs.getInt("bass_level", 0))
    val bassLevel: StateFlow<Int> = _bassLevel.asStateFlow()

    private val _isBoosterEnabled = MutableStateFlow(prefs.getBoolean("booster_enabled", false))
    val isBoosterEnabled: StateFlow<Boolean> = _isBoosterEnabled.asStateFlow()

    private val _isNormalizationEnabled =
        MutableStateFlow(prefs.getBoolean("normalization_enabled", false))
    val isNormalizationEnabled: StateFlow<Boolean> = _isNormalizationEnabled.asStateFlow()

    // Normalization settings: level offset from the adaptive target, and whether quiet songs may be raised.
    private val _loudnessLevel = MutableStateFlow(
        runCatching { LoudnessLevel.valueOf(prefs.getString("loudness_level", null) ?: "") }
            .getOrDefault(LoudnessLevel.BALANCED)
    )
    val loudnessLevel: StateFlow<LoudnessLevel> = _loudnessLevel.asStateFlow()

    private val _allowLoudnessBoost = MutableStateFlow(prefs.getBoolean("loudness_allow_boost", true))
    val allowLoudnessBoost: StateFlow<Boolean> = _allowLoudnessBoost.asStateFlow()

    /** The old stable-volume AGC, kept as an opt-in that flattens dynamics on purpose. */
    private val _isEvenOutEnabled = MutableStateFlow(prefs.getBoolean("even_out_enabled", false))
    val isEvenOutEnabled: StateFlow<Boolean> = _isEvenOutEnabled.asStateFlow()

    private val loudnessStore = LoudnessStore(context)

    /** Adaptive target (library median) plus the level offset, in LUFS. */
    private val _targetLufs = MutableStateFlow(GainPlanner.DEFAULT_TARGET_LUFS)
    val targetLufs: StateFlow<Float> = _targetLufs.asStateFlow()

    private val _measuredTrackCount = MutableStateFlow(0)
    val measuredTrackCount: StateFlow<Int> = _measuredTrackCount.asStateFlow()

    private fun currentTarget() = loudnessStore.libraryTargetLufs + _loudnessLevel.value.offsetDb

    /**
     * Measured on this device first; then the server's figure: its own measurement (with a peak, so
     * it may boost) or YouTube's (no peak: cut only).
     */
    // A streamed song's URI names its video id; once cached it points at a local file. So a figure
    // found through the video id is also kept under the media id, for the cached plays after it.
    // The video id's figure goes first: it is the newest, and may be a measurement replacing YouTube's.
    // A saved file is found through the video it was downloaded from (recorded at download time).
    private fun loudnessOf(ref: com.example.juke.audio.TrackRef) = loudnessStore[ref.mediaId]
        ?: videoOf(ref)?.let(loudnessStore::hint)
            ?.also { loudnessStore.recordHint(ref.mediaId, it.lufs, it.peakDb, ref.albumKey) }
        ?: loudnessStore.hint(ref.mediaId)

    /**
     * The album [ref] belongs to, when it is being played from the album's own page. A list from an
     * album page starts with its first song alone and fills in the rest once that one plays, so the
     * queue can't tell the first song is part of an album; the play context can. Every song of that
     * play gets the same album: the album's songs this phone knows, plus the queue's run around it.
     */
    private fun albumOf(ref: com.example.juke.audio.TrackRef): List<com.example.juke.audio.Loudness?>? {
        val key = ref.albumKey
        val ctx = com.example.juke.viewmodels.PlayContext.latest
        if (key == null || ctx == null || ctx.kind != com.example.juke.viewmodels.PlayContext.Kind.ALBUM || ctx.id != key) {
            return ref.albumRun?.map(::loudnessOf)
        }
        val known = HashMap(loudnessStore.albumSongs(key))
        (ref.albumRun ?: listOf(ref)).forEach { r -> loudnessOf(r)?.let { known[r.mediaId] = it } }
        // The context holds each song's Spotify id, plus a uuid for the downloaded ones.
        val size = ctx.keys.count { !UUID_HEX.matches(it) }
        return com.example.juke.audio.GainPlanner.albumList(known.values, size)
    }

    private val _loudnessMode = MutableStateFlow(
        runCatching { com.example.juke.audio.LoudnessMode.valueOf(prefs.getString("loudness_mode", null) ?: "") }
            .getOrDefault(com.example.juke.audio.LoudnessMode.AUTO)
    )
    val loudnessMode: StateFlow<com.example.juke.audio.LoudnessMode> = _loudnessMode.asStateFlow()

    /** Player shuffle state; Auto mode uses album gain only for albums played in order. */
    @Volatile var shuffleEnabled = false

    private fun useAlbumMode() = when (_loudnessMode.value) {
        com.example.juke.audio.LoudnessMode.ALBUM -> true
        com.example.juke.audio.LoudnessMode.TRACK -> false
        com.example.juke.audio.LoudnessMode.AUTO -> !shuffleEnabled
    }

    fun setLoudnessMode(mode: com.example.juke.audio.LoudnessMode) {
        _loudnessMode.value = mode
        prefs.edit { putString("loudness_mode", mode.name) }
        boostProcessor.refreshTrackGain()
    }

    /** The user's +/- dB for one song; applied right away (they asked for it). */
    fun songOffsetDb(mediaId: String): Float = loudnessStore.offset(mediaId)

    fun setSongOffsetDb(mediaId: String, db: Float) {
        loudnessStore.setOffset(mediaId, db)
        boostProcessor.refreshTrackGain()
    }

    /**
     * Phone speaker vs. anything plugged in or paired. Small speakers lose quiet detail first, so the
     * target sits 1 dB higher there. Read when a song starts, never applied mid-song.
     */
    @Volatile private var speakerOutput = false
    private val audioManager = context.getSystemService(android.media.AudioManager::class.java)
    private fun updateOutput() {
        val external = setOf(
            android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET, android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, android.media.AudioDeviceInfo.TYPE_USB_HEADSET,
            android.media.AudioDeviceInfo.TYPE_USB_DEVICE, android.media.AudioDeviceInfo.TYPE_BLE_HEADSET,
            android.media.AudioDeviceInfo.TYPE_BLE_SPEAKER, android.media.AudioDeviceInfo.TYPE_HEARING_AID,
            android.media.AudioDeviceInfo.TYPE_LINE_ANALOG, android.media.AudioDeviceInfo.TYPE_HDMI,
        )
        speakerOutput = audioManager?.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS)
            ?.none { it.type in external } ?: false
    }

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val pendingWrites = mutableListOf<android.content.SharedPreferences.Editor.() -> Unit>()
    private val flush = Runnable {
        val writes = pendingWrites.toList(); pendingWrites.clear()
        prefs.edit { writes.forEach { it() } }
    }

    /** Slider drags fire per pixel; write the latest values once the drag settles. */
    private fun persistLater(write: android.content.SharedPreferences.Editor.() -> Unit) {
        pendingWrites.add(write)
        handler.removeCallbacks(flush)
        handler.postDelayed(flush, 400)
    }

    /** 0-100% -> up to +14 dB gain and +9 dB low shelf. */
    private fun applyBoost() {
        val level = _boosterLevel.value
        val bass = _bassLevel.value
        boostProcessor.configure(
            _isBoosterEnabled.value, level * 0.14f, bass * 0.12f,
            normalize = _isNormalizationEnabled.value, evenOut = _isEvenOutEnabled.value
        )
    }

    private fun loadEqualizerBands(): List<Int> {
        return (0 until 10).map { index ->
            prefs.getInt("eq_band_$index", 0)
        }
    }

    /**
     * Attach audio effects to the given audio session ID.
     * Should be called when ExoPlayer's audio session ID changes.
     */
    fun attachToAudioSession(audioSessionId: Int) {
        if (audioSessionId == currentAudioSessionId && equalizer != null) {
            return
        }

        releaseEffects()
        currentAudioSessionId = audioSessionId

        try {
            // Initialize Equalizer (try to create and catch exceptions if not available)
            try {
                equalizer = Equalizer(0, audioSessionId).apply {
                    enabled = _isEqualizerEnabled.value

                    // Verify we have bands available
                    val numBands = numberOfBands.toInt()
                    val levelRange = bandLevelRange
                    val minLevel = levelRange[0]
                    val maxLevel = levelRange[1]
                    Log.d(tag, "Equalizer initialized: $numBands bands, Range: $minLevel to $maxLevel mB")

                    // Log frequencies for debugging
                    for (i in 0 until numBands) {
                        val centerFreq = getCenterFreq(i.toShort()) / 1000
                        Log.d(tag, "  Band $i: ${centerFreq}Hz")
                    }

                    // Apply saved band levels (up to available bands)
                    _equalizerBands.value.forEachIndexed { index, level ->
                        if (index < numBands) {
                            val safeLevel = level.coerceIn(minLevel.toInt(), maxLevel.toInt())
                            setBandLevel(index.toShort(), safeLevel.toShort())
                            Log.d(tag, "  Applied Band $index: $safeLevel mB")
                        }
                    }
                    
                    // Force enable update to ensure it takes effect
                    enabled = _isEqualizerEnabled.value
                }
            } catch (e: Exception) {
                Log.w(tag, "Equalizer not available on this device: ${e.message}")
            }

            Log.d(tag, "Audio effects attached to session $audioSessionId")
        } catch (e: Exception) {
            Log.e(tag, "Failed to initialize audio effects: ${e.message}", e)
        }
    }

    private fun saveEqualizerBandPref(bandIndex: Int, level: Int) {
        val currentBands = _equalizerBands.value.toMutableList()
        // Ensure list is large enough (should be 10)
        if (bandIndex < currentBands.size) {
            currentBands[bandIndex] = level
            _equalizerBands.value = currentBands
            prefs.edit { putInt("eq_band_$bandIndex", level) }
        }
    }

    /**
     * Set volume booster level.
     * @param percentage 0-100%
     */
    fun setBoosterLevel(percentage: Int) {
        _boosterLevel.value = percentage.coerceIn(0, 100)
        persistLater { putInt("booster_level", _boosterLevel.value) }
        applyBoost()
    }

    fun setBassLevel(percentage: Int) {
        _bassLevel.value = percentage.coerceIn(0, 100)
        persistLater { putInt("bass_level", _bassLevel.value) }
        applyBoost()
    }

    /**
     * Toggle volume + bass booster on/off.
     */
    fun setBoosterEnabled(enabled: Boolean) {
        _isBoosterEnabled.value = enabled
        prefs.edit { putBoolean("booster_enabled", enabled) }
        applyBoost()
    }

    /** Volume normalization: one static gain per track from its measured loudness. */
    fun setNormalizationEnabled(enabled: Boolean) {
        _isNormalizationEnabled.value = enabled
        prefs.edit { putBoolean("normalization_enabled", enabled) }
        applyBoost()
    }

    fun setLoudnessLevel(level: LoudnessLevel) {
        _loudnessLevel.value = level
        prefs.edit { putString("loudness_level", level.name) }
        _targetLufs.value = currentTarget()
        boostProcessor.refreshTrackGain()
    }

    fun setAllowLoudnessBoost(allow: Boolean) {
        _allowLoudnessBoost.value = allow
        prefs.edit { putBoolean("loudness_allow_boost", allow) }
        boostProcessor.refreshTrackGain()
    }

    /** Night mode: the old AGC that evens out loud and quiet parts inside a song. */
    fun setEvenOutEnabled(enabled: Boolean) {
        _isEvenOutEnabled.value = enabled
        prefs.edit { putBoolean("even_out_enabled", enabled) }
        applyBoost()
    }

    private fun videoOf(ref: com.example.juke.audio.TrackRef): String? =
        ref.uri?.let(com.example.juke.network.JukesApi::videoIdOf)
            ?: ref.mediaId.takeIf { VIDEO_ID.matches(it) }
            ?: loudnessStore.videoOf(ref.mediaId)

    private val serverRefreshScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
    @Volatile private var lastServerRefreshMs = 0L

    /**
     * Fetch the server's measurements of saved songs that have no figure with a peak yet (saved before
     * the server measured them). Runs at startup and when such a song plays, at most every 10 minutes.
     */
    private fun refreshFromServer() {
        val now = System.currentTimeMillis()
        if (now - lastServerRefreshMs < SERVER_REFRESH_MS) return
        lastServerRefreshMs = now
        serverRefreshScope.launch {
            val ids = loudnessStore.videosNeedingServerFigure()
            if (ids.isEmpty()) return@launch
            val found = com.example.juke.network.JukesApi.refreshLoudness(ids.take(500))
            Log.d(tag, "Server loudness: $found of ${ids.size} saved songs")
        }
    }

    init {
        loadPreferences()
        boostProcessor.gainProvider = { ref ->
            val album = if (useAlbumMode()) albumOf(ref) else null
            val self = loudnessOf(ref)
            // A saved song still without a peak: the server may have measured it since; ask (for next time).
            if (self?.peakDb == null && loudnessStore.videoOf(ref.mediaId) != null) refreshFromServer()
            val target = currentTarget() + if (speakerOutput) SPEAKER_OFFSET_DB else 0f
            val offset = loudnessStore.offset(ref.mediaId)
            GainPlanner.plan(self, album, target, _allowLoudnessBoost.value, offset).also {
                Log.d(tag, "Normalize ${ref.mediaId}: lufs=${self?.lufs} peak=${self?.peakDb} album=${album?.size} " +
                    "target=$target offset=$offset gain=$it dB")
            }
        }
        com.example.juke.network.JukesApi.onLoudness = { videoId, lufs, peak -> loudnessStore.recordHint(videoId, lufs, peak) }
        com.example.juke.network.JukesApi.onAudioSource = { mediaId, videoId -> loudnessStore.link(mediaId, videoId) }
        boostProcessor.onMeasured = { ref, r ->
            Log.d(tag, "Measured ${ref.mediaId}: ${r.integratedLufs} LUFS, peak ${r.peakDb} dBFS over ${r.measuredSeconds}s")
            loudnessStore.record(ref.mediaId, r, ref.albumKey)
        }
        var loaded = false
        loudnessStore.onChanged = {
            _targetLufs.value = currentTarget()
            _measuredTrackCount.value = loudnessStore.measuredCount
            // The first load can land just after playback started: pick up that track's gain once.
            // Later measurements only nudge the target for the next track, never mid-song.
            if (!loaded) { loaded = true; boostProcessor.refreshTrackGain(); refreshFromServer() }
        }
        loudnessStore.load()
        updateOutput()
        audioManager?.registerAudioDeviceCallback(object : android.media.AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out android.media.AudioDeviceInfo>?) = updateOutput()
            override fun onAudioDevicesRemoved(removed: Array<out android.media.AudioDeviceInfo>?) = updateOutput()
        }, handler)
        applyBoost()
    }

    private fun loadPreferences() {
        // Load enabled states
        _isEqualizerEnabled.value = prefs.getBoolean("equalizer_enabled", false)
        _isBoosterEnabled.value = prefs.getBoolean("booster_enabled", false)
        _isNormalizationEnabled.value = prefs.getBoolean("normalization_enabled", false)
        _isEvenOutEnabled.value = prefs.getBoolean("even_out_enabled", false)
        
        // Load booster level
        _boosterLevel.value = prefs.getInt("booster_level", 0)
        _bassLevel.value = prefs.getInt("bass_level", 0)
        
        // Load eq bands
        val loadedBands = MutableList(10) { 0 }
        for (i in 0 until 10) {
            loadedBands[i] = prefs.getInt("eq_band_$i", 0)
        }
        _equalizerBands.value = loadedBands
        
        Log.d(tag, "Loaded preferences: EqEnabled=${_isEqualizerEnabled.value}, BoosterEnabled=${_isBoosterEnabled.value}, Level=${_boosterLevel.value}")
    }

    /**
     * Release audio effects resources without unregistering listener.
     */
    private fun releaseEffects() {
        try {
            equalizer?.release()
            equalizer = null
            Log.d(tag, "Audio effects keys released")
        } catch (e: Exception) {
            Log.e(tag, "Failed to release audio effects: ${e.message}")
        }
    }

    /**
     * Release all resources including listener.
     */
    fun release() {
        try {
            releaseEffects()
            currentAudioSessionId = 0
            Log.d(tag, "Audio effects fully released")
        } catch (e: Exception) {
            Log.e(tag, "Failed to release audio effects: ${e.message}")
        }
    }
}
