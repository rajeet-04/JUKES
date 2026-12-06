package com.example.juke.analytics

import java.time.Duration
import java.time.Instant
import java.util.zip.CRC32
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Decides whether [AnalyticsManager.trackEvent] sends an event (design doc 7.3). [rules] is `{event: {on, sample}}`,
 * [debug] is `{install_id, until}`. `$`-events, ui_error, log_cap_hit and daily_listening_report are never touched.
 */
class LogGate(
    private val rules: JsonObject,
    private val cap: Int,
    private val debug: JsonObject,
    private val installId: String,
    private val counter: Counter,
    private val now: () -> Instant = Instant::now,
    private val today: () -> String,
) {
    /** Persisted per-day state: events sent today and whether `log_cap_hit` already went out. */
    interface Counter { var day: String; var count: Int; var capSent: Boolean }

    class Verdict(val send: Boolean, val props: Map<String, Any>, val capHit: Boolean = false)

    /** True while this device is in the debug window: rules and cap are bypassed. */
    val debugActive: Boolean get() {
        if (debug["install_id"]?.contentOrNull() != installId) return false
        val until = runCatching { Instant.parse(debug["until"]?.contentOrNull() ?: return false) }.getOrNull() ?: return false
        val t = now()
        return until > t && Duration.between(t, until) <= Duration.ofHours(24)
    }

    @Synchronized
    fun check(event: String, props: Map<String, Any>): Verdict {
        if (event.startsWith("$") || event in EXEMPT || debugActive) return Verdict(true, props)
        val rule = runCatching { rules[event]?.jsonObject }.getOrNull()
        if (rule?.get("on")?.jsonPrimitive?.booleanOrNull == false) return Verdict(false, props)
        val sample = rule?.get("sample")?.jsonPrimitive?.doubleOrNull
        if (sample != null && sample < 1.0) {
            // CRC of near-identical ids is too regular on its own; fmix32 spreads it.
            var h = CRC32().also { it.update((installId + event).toByteArray()) }.value
            h = (h xor (h ushr 16)) * 0x85ebca6bL and 0xFFFFFFFFL
            h = (h xor (h ushr 13)) * 0xc2b2ae35L and 0xFFFFFFFFL
            h = h xor (h ushr 16)
            if (h / 4294967296.0 >= sample) return Verdict(false, props)
        }
        val day = today()
        if (counter.day != day) { counter.day = day; counter.count = 0; counter.capSent = false }
        if (counter.count >= cap) {
            val first = !counter.capSent
            counter.capSent = true
            return Verdict(false, props, capHit = first)
        }
        counter.count++
        return Verdict(true, if (sample != null && sample < 1.0) props + ("\$sample_rate" to sample) else props)
    }

    private fun kotlinx.serialization.json.JsonElement.contentOrNull() = (this as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull

    private companion object {
        val EXEMPT = setOf("ui_error", "log_cap_hit", "daily_listening_report")
    }
}
