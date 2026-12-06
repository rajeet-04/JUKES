package com.example.juke.config

import java.time.LocalDate
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/** Where a remote value comes from in PostHog. */
sealed interface Remote {
    /** A field of the JSON payload of PostHog flag [flag]. */
    data class Field(val flag: String, val field: String) : Remote
    /** The variant key of multivariate PostHog flag [flag] is the value. */
    data class Variant(val flag: String) : Remote
}

/** A typed setting with a compiled default. [key] is "group.name"; [expires] is a review date, never read at runtime. */
sealed class Flag<T : Any>(
    val key: String,
    val default: T,
    val expires: LocalDate,
    remote: Remote?,
    /** true: pinned per device and reported as an exposure. */
    val experiment: Boolean,
) {
    val remote: Remote = remote ?: Remote.Field("cfg-" + key.substringBefore('.'), key.substringAfter('.'))

    /** null = invalid remote value (ignored, falls to the next source). */
    abstract fun parse(raw: JsonElement): T?
}

private fun JsonElement.num(): Double? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

class IntFlag(key: String, default: Int, val range: IntRange, expires: LocalDate, remote: Remote? = null, experiment: Boolean = false) :
    Flag<Int>(key, default, expires, remote, experiment) {
    override fun parse(raw: JsonElement): Int? =
        raw.num()?.takeIf { it == Math.rint(it) && it in range.first.toDouble()..range.last.toDouble() }?.toInt()
}

class DoubleFlag(key: String, default: Double, val range: ClosedFloatingPointRange<Double>, expires: LocalDate, remote: Remote? = null, experiment: Boolean = false) :
    Flag<Double>(key, default, expires, remote, experiment) {
    override fun parse(raw: JsonElement): Double? = raw.num()?.takeIf { it in range }
}

class BoolFlag(key: String, default: Boolean, expires: LocalDate, remote: Remote? = null, experiment: Boolean = false) :
    Flag<Boolean>(key, default, expires, remote, experiment) {
    override fun parse(raw: JsonElement): Boolean? = (raw as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
}

class StringFlag(key: String, default: String, val pattern: Regex, expires: LocalDate, remote: Remote? = null, experiment: Boolean = false) :
    Flag<String>(key, default, expires, remote, experiment) {
    override fun parse(raw: JsonElement): String? =
        (raw as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { pattern.matches(it) }
}

/** A JSON object setting (e.g. logging rules); the default is the empty object. Contents are validated by whoever reads it. */
class JsonFlag(key: String, expires: LocalDate, remote: Remote? = null) :
    Flag<JsonObject>(key, JsonObject(emptyMap()), expires, remote, false) {
    override fun parse(raw: JsonElement): JsonObject? = raw as? JsonObject
}
