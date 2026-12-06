package com.example.juke.config

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/** What PostHog said about one flag: [variant] for multivariate flags, [payload] for the JSON payload. */
@Serializable
data class FlagResult(val variant: String? = null, val payload: JsonElement? = null)

/** The facade's view of PostHog's answer; built in AnalyticsManager. A null entry = flag absent or disabled. */
data class PostHogAnswer(val errorsLoading: Boolean, val flags: Map<String, FlagResult?>)

@Serializable
data class StoredAnswer(val at: String = "", val app: Int = 0, val flags: Map<String, FlagResult?> = emptyMap())

/** An experiment flag's first applied value, kept until the variant flag's payload `gen` changes. */
@Serializable
data class Pin(val value: JsonElement, val gen: Int? = null)

/** Everything the facade persists, in one prefs key ([SharedPrefsFlagStore]). */
@Serializable
data class StoredConfig(
    val v: Int = 1,
    val answer: StoredAnswer? = null,
    val lastGood: Map<String, JsonElement> = emptyMap(),
    val overrides: Map<String, JsonElement> = emptyMap(),
    val pins: Map<String, Pin> = emptyMap(),
)

interface FlagStore {
    /** null = nothing stored, or unparseable (treated the same: defaults). */
    fun read(): StoredConfig?
    fun write(c: StoredConfig)
}

class SharedPrefsFlagStore(context: Context) : FlagStore {
    private val prefs = context.applicationContext.getSharedPreferences("remote_config", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    override fun read(): StoredConfig? =
        runCatching { json.decodeFromString<StoredConfig>(prefs.getString("state", null) ?: return null) }.getOrNull()

    override fun write(c: StoredConfig) {
        prefs.edit().putString("state", json.encodeToString(StoredConfig.serializer(), c)).apply()
    }
}
