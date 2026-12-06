package com.example.juke.config

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

class PostHogBridgeTest {
    @Test fun `payload maps and primitives become json`() {
        val j = toJsonElement(mapOf("a" to 20, "b" to 1.5, "c" to true, "d" to "x", "e" to listOf(1, null), "f" to null))
        assertEquals(
            JsonObject(mapOf("a" to JsonPrimitive(20), "b" to JsonPrimitive(1.5), "c" to JsonPrimitive(true), "d" to JsonPrimitive("x"),
                "e" to JsonArray(listOf(JsonPrimitive(1), JsonNull)), "f" to JsonNull)), j)
    }

    @Test fun `a json string payload is parsed, other strings stay strings`() {
        assertEquals(JsonObject(mapOf("quick_picks" to JsonPrimitive(20))), toJsonElement("""{"quick_picks":20}"""))
        assertEquals(JsonPrimitive("hello"), toJsonElement("hello"))
    }
}
