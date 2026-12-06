package com.example.juke.config

import com.posthog.PostHog
import com.posthog.PostHogFeatureFlagsLoaded
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Registers [Flags.onPostHogFlags] with the SDK. Call once after PostHog is set up. */
fun listenForPostHogFlags(context: android.content.Context) {
    PostHog.onFeatureFlags { loaded: PostHogFeatureFlagsLoaded ->
        runCatching {
            val keys = Cfg.all.map { (it.remote as? Remote.Field)?.flag ?: (it.remote as Remote.Variant).flag }.toSet() + Flags.SENTINEL
            Flags.onPostHogFlags(PostHogAnswer(loaded.errorsLoading, keys.associateWith { key ->
                if (key !in loaded.variants) null
                else PostHog.getFeatureFlagResult(key, false)?.let { FlagResult(it.variant, it.payload?.let(::toJsonElement)) }
            }))
            RemoteConfig.prefetch(context)
        }
    }
}

/** PostHog hands payloads over as parsed maps or as JSON text; either way we want a [JsonElement]. */
internal fun toJsonElement(v: Any?): JsonElement = when (v) {
    null -> JsonNull
    is JsonElement -> v
    is Boolean -> JsonPrimitive(v)
    is Number -> JsonPrimitive(v)
    is String -> if (v.trimStart().startsWith("{") || v.trimStart().startsWith("[")) runCatching { Json.parseToJsonElement(v) }.getOrDefault(JsonPrimitive(v)) else JsonPrimitive(v)
    is Map<*, *> -> JsonObject(v.entries.associate { it.key.toString() to toJsonElement(it.value) })
    is Iterable<*> -> JsonArray(v.map(::toJsonElement))
    else -> JsonPrimitive(v.toString())
}
