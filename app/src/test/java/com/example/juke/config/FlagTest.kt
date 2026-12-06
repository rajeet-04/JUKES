package com.example.juke.config

import java.time.LocalDate
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FlagTest {
    private val exp = LocalDate.of(2027, 12, 31)
    private val int = IntFlag("feed.page_size", 3, 1..6, exp)
    private val dbl = DoubleFlag("recs.ratio", 0.5, 0.0..1.0, exp)
    private val bool = BoolFlag("feed.on", true, exp)
    private val str = StringFlag("home.layout", "default", Regex("^[a-z0-9_-]{1,40}$"), exp, Remote.Variant("home-layout"), experiment = true)

    @Test fun `int accepts a whole number in range`() {
        assertEquals(4, int.parse(JsonPrimitive(4)))
        assertEquals(4, int.parse(JsonPrimitive(4.0)))
    }

    @Test fun `int rejects out of range, fractions, strings, null`() {
        assertNull(int.parse(JsonPrimitive(0)))
        assertNull(int.parse(JsonPrimitive(7)))
        assertNull(int.parse(JsonPrimitive(2.5)))
        assertNull(int.parse(JsonPrimitive("4")))
        assertNull(int.parse(JsonNull))
    }

    @Test fun `double accepts numbers in range only`() {
        assertEquals(0.25, dbl.parse(JsonPrimitive(0.25))!!, 0.0)
        assertEquals(1.0, dbl.parse(JsonPrimitive(1))!!, 0.0)
        assertNull(dbl.parse(JsonPrimitive(1.5)))
        assertNull(dbl.parse(JsonPrimitive("0.2")))
    }

    @Test fun `bool takes only real booleans`() {
        assertEquals(false, bool.parse(JsonPrimitive(false)))
        assertNull(bool.parse(JsonPrimitive("false")))
        assertNull(bool.parse(JsonPrimitive(0)))
    }

    @Test fun `string must match the pattern`() {
        assertEquals("releases-first", str.parse(JsonPrimitive("releases-first")))
        assertNull(str.parse(JsonPrimitive("Bad Value")))
        assertNull(str.parse(JsonPrimitive(5)))
    }

    @Test fun `remote defaults to the group's cfg flag and field`() {
        assertEquals(Remote.Field("cfg-feed", "page_size"), int.remote)
        assertEquals(Remote.Variant("home-layout"), str.remote)
    }

    @Test fun `json takes objects only`() {
        val j = JsonFlag("log.rules", exp)
        assertEquals(kotlinx.serialization.json.JsonObject(emptyMap()), j.default)
        assertEquals(kotlinx.serialization.json.buildJsonObject { put("a", JsonPrimitive(1)) }, j.parse(kotlinx.serialization.json.buildJsonObject { put("a", JsonPrimitive(1)) }))
        assertNull(j.parse(JsonPrimitive("x")))
        assertNull(j.parse(JsonNull))
    }
}
