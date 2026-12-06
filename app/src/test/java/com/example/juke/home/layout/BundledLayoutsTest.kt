package com.example.juke.home.layout

import java.io.File
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Layouts the Worker ships (exported as `bundled-<id>.json`) must be fully understood by this app version. */
class BundledLayoutsTest {
    @Test fun `every bundled layout parses with all sections and no issue`() {
        val dir = File("../spotdown-kv-worker/test/fixtures/layouts")
        val files = dir.listFiles { f -> f.name.startsWith("bundled-") && f.name.endsWith(".json") }!!
        assertTrue("no bundled layouts in ${dir.absolutePath}", files.isNotEmpty())
        for (f in files) {
            val text = f.readText()
            val authored = Json.parseToJsonElement(text).jsonObject["sections"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }
            val p = HomeLayoutParser.parse(text, app = 36, now = Instant.parse("2026-12-06T12:00:00Z"))
            assertEquals(f.name, emptyList<LayoutIssue>(), p.issues)
            assertEquals(f.name, authored, p.layout!!.sections.map { it.id })
            assertEquals(f.name, "bundled-" + p.layout!!.id + ".json", f.name)
        }
    }
}
