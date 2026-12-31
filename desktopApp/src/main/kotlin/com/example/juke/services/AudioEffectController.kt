package com.example.juke.services

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Bass and booster are mpv audio filters; normalisation has no desktop equivalent yet. */
class AudioEffectController private constructor(context: Context) {
    companion object {
        @Volatile private var instance: AudioEffectController? = null
        fun get(context: Context): AudioEffectController = instance ?: synchronized(this) { instance ?: AudioEffectController(context.applicationContext).also { instance = it } }
    }
    private val prefs = context.getSharedPreferences("audio_effects", Context.MODE_PRIVATE)
    private var player: MpvPlayer? = null

    private val _boosterLevel = MutableStateFlow(prefs.getInt("booster_level", 0))
    val boosterLevel: StateFlow<Int> = _boosterLevel.asStateFlow()
    private val _bassLevel = MutableStateFlow(prefs.getInt("bass_level", 0))
    val bassLevel: StateFlow<Int> = _bassLevel.asStateFlow()
    private val _isBoosterEnabled = MutableStateFlow(prefs.getBoolean("booster_enabled", false))
    val isBoosterEnabled: StateFlow<Boolean> = _isBoosterEnabled.asStateFlow()
    private val _isNormalizationEnabled = MutableStateFlow(prefs.getBoolean("normalization_enabled", false))
    val isNormalizationEnabled: StateFlow<Boolean> = _isNormalizationEnabled.asStateFlow()

    // Loudness settings: stored so the shared settings screen works, but nothing on desktop applies them yet.
    private val _loudnessLevel = MutableStateFlow(runCatching { com.example.juke.audio.LoudnessLevel.valueOf(prefs.getString("loudness_level", null) ?: "") }.getOrDefault(com.example.juke.audio.LoudnessLevel.BALANCED))
    val loudnessLevel: StateFlow<com.example.juke.audio.LoudnessLevel> = _loudnessLevel.asStateFlow()
    private val _allowLoudnessBoost = MutableStateFlow(prefs.getBoolean("loudness_allow_boost", true))
    val allowLoudnessBoost: StateFlow<Boolean> = _allowLoudnessBoost.asStateFlow()
    private val _isEvenOutEnabled = MutableStateFlow(prefs.getBoolean("even_out_enabled", false))
    val isEvenOutEnabled: StateFlow<Boolean> = _isEvenOutEnabled.asStateFlow()
    private val _loudnessMode = MutableStateFlow(runCatching { com.example.juke.audio.LoudnessMode.valueOf(prefs.getString("loudness_mode", null) ?: "") }.getOrDefault(com.example.juke.audio.LoudnessMode.AUTO))
    val loudnessMode: StateFlow<com.example.juke.audio.LoudnessMode> = _loudnessMode.asStateFlow()
    val targetLufs: StateFlow<Float> = MutableStateFlow(com.example.juke.audio.GainPlanner.DEFAULT_TARGET_LUFS)
    val measuredTrackCount: StateFlow<Int> = MutableStateFlow(0)
    fun setLoudnessLevel(level: com.example.juke.audio.LoudnessLevel) { _loudnessLevel.value = level; prefs.edit { putString("loudness_level", level.name) } }
    fun setAllowLoudnessBoost(allow: Boolean) { _allowLoudnessBoost.value = allow; prefs.edit { putBoolean("loudness_allow_boost", allow) } }
    fun setEvenOutEnabled(enabled: Boolean) { _isEvenOutEnabled.value = enabled; prefs.edit { putBoolean("even_out_enabled", enabled) } }
    fun setLoudnessMode(mode: com.example.juke.audio.LoudnessMode) { _loudnessMode.value = mode; prefs.edit { putString("loudness_mode", mode.name) } }
    fun songOffsetDb(mediaId: String): Float = prefs.getFloat("offset_$mediaId", 0f)
    fun setSongOffsetDb(mediaId: String, db: Float) = prefs.edit { putFloat("offset_$mediaId", db) }

    /** Called once, when the player is created; it keeps the filters across songs. */
    fun attach(p: MpvPlayer) { player = p; apply() }

    private fun apply() {
        val on = _isBoosterEnabled.value // one switch gates both, as on Android
        val boost = if (on) _boosterLevel.value / 100.0 * 9.0 else 0.0
        val bass = if (on) _bassLevel.value / 100.0 * 12.0 else 0.0
        player?.setEffects(boost, bass)
    }
    private fun again(block: () -> Unit) { block(); apply() }
    fun setBoosterLevel(percentage: Int) = again { _boosterLevel.value = percentage.coerceIn(0, 100); prefs.edit { putInt("booster_level", _boosterLevel.value) } }
    fun setBassLevel(percentage: Int) = again { _bassLevel.value = percentage.coerceIn(0, 100); prefs.edit { putInt("bass_level", _bassLevel.value) } }
    fun setBoosterEnabled(enabled: Boolean) = again { _isBoosterEnabled.value = enabled; prefs.edit { putBoolean("booster_enabled", enabled) } }
    fun setNormalizationEnabled(enabled: Boolean) { _isNormalizationEnabled.value = enabled; prefs.edit { putBoolean("normalization_enabled", enabled) } }
    fun release() {}
}
