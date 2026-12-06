package com.example.juke.home.layout

import com.example.juke.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ActionTest {
    private val vid = "dQw4w9WgXcQ"
    private val sp = "4aawyAB9vmqN3uQ7FjRGTy"

    @Test fun `play and queue carry title and artist, decoded`() {
        assertEquals(Action.Play(vid, "Kesariya (Brahmastra)", "Arijit Singh"), parseAction("juke://play/$vid?t=Kesariya%20%28Brahmastra%29&a=Arijit+Singh"))
        assertEquals(Action.Queue(vid, null, null), parseAction("juke://queue/$vid"))
        assertEquals(Action.Play(vid, "Tum Hi Ho – आशिकी", null), parseAction("juke://play/$vid?t=Tum%20Hi%20Ho%20%E2%80%93%20%E0%A4%86%E0%A4%B6%E0%A4%BF%E0%A4%95%E0%A5%80"))
    }

    @Test fun `play rejects a bad video id`() {
        assertNull(parseAction("juke://play/short"))
        assertNull(parseAction("juke://play/"))
        assertNull(parseAction("juke://play"))
        assertNull(parseAction("juke://play/$vid-extra-long"))
    }

    @Test fun `album and artist take a spotify id`() {
        assertEquals(Action.Album(sp), parseAction("juke://album/$sp"))
        assertEquals(Action.Artist(sp), parseAction("juke://artist/$sp"))
        assertNull(parseAction("juke://album/nope"))
        assertNull(parseAction("juke://artist/$sp/../x"))
    }

    @Test fun `mix needs a seed`() {
        assertEquals(Action.Mix(vid, "Late night"), parseAction("juke://mix?seed=$vid&title=Late%20night"))
        assertEquals(Action.Mix(vid, null), parseAction("juke://mix?seed=$vid"))
        assertNull(parseAction("juke://mix"))
        assertNull(parseAction("juke://mix?seed=x"))
    }

    @Test fun `mood title is decoded and bounded`() {
        assertEquals(Action.Mood("Chill & Relax"), parseAction("juke://mood/Chill%20%26%20Relax"))
        assertEquals(Action.Mood("A+B"), parseAction("juke://mood/A+B"))
        assertNull(parseAction("juke://mood/${"x".repeat(61)}"))
        assertNull(parseAction("juke://mood"))
    }

    @Test fun `screen is one of the closed names`() {
        for (n in listOf("home", "search", "library", "settings", "spun")) assertEquals(Action.Screen(n), parseAction("juke://screen/$n"))
        assertNull(parseAction("juke://screen/admin"))
        assertNull(parseAction("juke://screen"))
    }

    @Test fun `url allows https on three hosts only`() {
        assertEquals(Action.Url("https://github.com/rajeet-04/JUKES/releases"), parseAction("juke://url?u=https%3A%2F%2Fgithub.com%2Frajeet-04%2FJUKES%2Freleases"))
        assertEquals(Action.Url("https://j.rajeet.in/x"), parseAction("juke://url?u=https%3A%2F%2Fj.rajeet.in%2Fx"))
        assertNull(parseAction("juke://url?u=http%3A%2F%2Fgithub.com"))
        assertNull(parseAction("juke://url?u=https%3A%2F%2Fevil.example%2F"))
        assertNull(parseAction("juke://url?u=https%3A%2F%2Fgithub.com.evil.example%2F"))
        assertNull(parseAction("juke://url?u=https%3A%2F%2Fgithub.com%40evil.example%2F"))
        assertNull(parseAction("juke://url?u=javascript%3Aalert(1)"))
        assertNull(parseAction("juke://url"))
    }

    @Test fun `share and jam keep their existing validation`() {
        assertEquals(Action.Playlist("aB3dE5gH7j"), parseAction("juke://p/aB3dE5gH7j"))
        assertNull(parseAction("juke://p/short"))
        assertEquals(Action.Jam("ABCDEF"), parseAction("juke://j/abcdef"))
        assertNull(parseAction("juke://j/ABC0EF")) // 0 is not in the code alphabet
    }

    @Test fun `unknown verbs, other schemes and junk are null, never a throw`() {
        for (s in listOf("juke://explode/now", "https://github.com", "juke://", "juke:play/$vid", "", "juke://play/$vid?t=%ZZ", "juke://play/ bad id", "javascript:alert(1)", "JUKE://play/$vid", "juke://" + "a".repeat(2000)))
            assertNull(s, parseAction(s))
    }

    @Test fun `actionVerb names what failed to parse`() {
        assertEquals("explode", actionVerb("juke://explode/now?x=1"))
        assertNull(actionVerb("https://x"))
    }

    @Test fun `externalAction finds a jam or playlist link anywhere in shared text, and nothing else`() {
        val host = BuildConfig.SHARE_BASE_URL.trimEnd('/')
        assertEquals(Action.Playlist("aB3dE5gH7j"), externalAction("look $host/p/aB3dE5gH7j"))
        assertEquals(Action.Jam("ABCDEF"), externalAction("join $host/j/ABCDEF now"))
        assertNull(externalAction("juke://play/$vid"))
        assertNull(externalAction("juke://screen/settings"))
    }
}
