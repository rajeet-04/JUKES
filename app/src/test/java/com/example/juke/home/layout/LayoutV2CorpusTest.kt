package com.example.juke.home.layout

import java.io.File
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Worker's `analyzeV2` runs the same fixtures; Kotlin must report exactly what its sidecars say. */
class LayoutV2CorpusTest {
    @Test fun `v2 corpus matches the Worker sidecars`() {
        val dir = File("../spotdown-kv-worker/test/fixtures/layouts-v2")
        val cases = dir.listFiles { f -> f.name.endsWith(".json") && !f.name.endsWith(".expect.json") }!!
        assertTrue("corpus not found at ${dir.absolutePath}", cases.isNotEmpty())
        for (f in cases.sortedBy { it.name }) {
            val e = Json.parseToJsonElement(File(dir, f.name.removeSuffix(".json") + ".expect.json").readText()).jsonObject
            fun list(k: String) = e[k]!!.jsonArray.map { it.jsonPrimitive.content }
            val d = UiNodeDecoder(e["app"]!!.jsonPrimitive.int, Instant.parse(e["now"]!!.jsonPrimitive.content))
            val rejected = d.analyze(f.readText())
            assertEquals("${f.name} rejected", e["rejected"]!!.jsonPrimitive.boolean, rejected)
            assertEquals("${f.name} surviving", list("surviving"), d.surviving)
            assertEquals("${f.name} image_omitted", list("image_omitted"), d.imageOmitted)
            assertEquals("${f.name} style_dropped", list("style_dropped"), d.styleDropped)
            assertEquals("${f.name} no_action", list("no_action"), d.noAction)
        }
    }
}
