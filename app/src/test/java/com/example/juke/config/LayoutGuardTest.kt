package com.example.juke.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutGuardTest {
    private class Mem : GuardStore { override var applying: String? = null; override var bad: Set<String> = emptySet() }
    private val store = Mem()
    private fun guard() = LayoutGuard(store) // a new instance = a new process over the same prefs

    @Test fun `a clean start finds no marker`() = assertNull(guard().recoverFromCrash())

    @Test fun `a marker left behind is a crash and bans that version`() {
        guard().begin("rf@\"e1\"")                      // process 1 applies the layout and dies
        val g = guard()
        assertEquals("rf@\"e1\"", g.recoverFromCrash())  // process 2 notices
        assertTrue(g.isBad("rf@\"e1\""))
        assertNull(g.recoverFromCrash())                 // reported once
    }

    @Test fun `a new etag of the same layout gets another chance`() {
        guard().begin("rf@\"e1\""); guard().recoverFromCrash()
        assertFalse(guard().isBad("rf@\"e2\""))
    }

    @Test fun `a layout that rendered cleanly leaves no marker`() {
        val g = guard(); g.begin("rf@\"e1\""); g.rendered()
        assertNull(guard().recoverFromCrash()); assertFalse(guard().isBad("rf@\"e1\""))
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
