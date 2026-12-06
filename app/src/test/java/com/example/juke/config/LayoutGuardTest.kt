package com.example.juke.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutGuardTest {
    private class Mem : GuardStore { override var applying: String? = null; override var bad: Set<String> = emptySet() }
    private val store = Mem()
    private var clock = 1_000L
    private fun guard() = LayoutGuard(store) { clock } // a new instance = a new process over the same prefs
    private val key = "rf@\"e1\""

    @Test fun `a clean start finds no marker`() = assertNull(guard().recoverFromCrash { true })

    @Test fun `a leftover marker plus a crash since it was written bans that version`() {
        guard().begin(key)                                  // process 1 applies the layout at t=1000 and dies
        val g = guard()
        assertEquals(key, g.recoverFromCrash { at -> at == 1_000L })  // process 2: a crash file at or after 1000 exists
        assertTrue(g.isBad(key))
        assertNull(g.recoverFromCrash { true })             // reported once, marker gone
    }

    @Test fun `a leftover marker with no crash bans nothing and is cleared`() {
        guard().begin(key)                                  // swiped away within 5 s
        val g = guard()
        assertNull(g.recoverFromCrash { false })
        assertFalse(g.isBad(key)); assertNull(store.applying)
    }

    @Test fun `a crash from before the marker does not count`() {
        clock = 5_000L; guard().begin(key)
        assertNull(guard().recoverFromCrash { at -> 4_000L >= at })
        assertFalse(guard().isBad(key))
    }

    @Test fun `a new etag of the same layout gets another chance`() {
        guard().begin(key); guard().recoverFromCrash { true }
        assertFalse(guard().isBad("rf@\"e2\""))
    }

    @Test fun `a layout that rendered cleanly leaves no marker`() {
        val g = guard(); g.begin(key); g.rendered()
        assertNull(guard().recoverFromCrash { true }); assertFalse(guard().isBad(key))
    }

    @Test fun `choose skips a banned version`() {
        val dir = java.io.File.createTempFile("layout", "").apply { delete() }
        val cache = LayoutCache(dir)
        cache.write("rf", """{"sections":[{"id":"a","type":"auto","source":"radio_page:0"}]}""", "\"e1\"")
        val now = java.time.Instant.EPOCH
        assertEquals("default", chooseLayout("rf", true, cache, 36, now) { it == "rf@\"e1\"" }.layoutId)
        assertEquals("rf", chooseLayout("rf", true, cache, 36, now) { false }.layoutId)
        dir.deleteRecursively()
    }
}
