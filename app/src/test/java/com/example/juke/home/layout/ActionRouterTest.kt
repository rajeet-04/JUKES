package com.example.juke.home.layout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionRouterTest {
    private val calls = mutableListOf<String>()
    private val router = ActionRouter(object : ActionUi {
        override fun play(a: Action.Play) { calls += "play" }
        override fun queue(a: Action.Queue) { calls += "queue" }
        override fun album(a: Action.Album) { calls += "album" }
        override fun artist(a: Action.Artist) { calls += "artist" }
        override fun mix(a: Action.Mix) { calls += "mix" }
        override fun mood(a: Action.Mood) { calls += "mood" }
        override fun screen(a: Action.Screen) { calls += "screen" }
        override fun url(a: Action.Url) { calls += "url" }
        override fun playlist(a: Action.Playlist) { calls += "playlist:" + a.shareId }
        override fun jam(a: Action.Jam) { calls += "jam:" + a.code }
    })
    private val vid = "dQw4w9WgXcQ"
    private val sp = "4aawyAB9vmqN3uQ7FjRGTy"

    @Test fun `a card may run every verb`() {
        val all = listOf("play/$vid", "queue/$vid", "album/$sp", "artist/$sp", "mix?seed=$vid", "mood/Chill", "screen/spun",
            "url?u=https%3A%2F%2Fgithub.com", "p/aB3dE5gH7j", "j/ABCDEF")
        all.forEach { assertTrue(it, router.dispatch("juke://$it", Origin.CARD)) }
        assertEquals(listOf("play", "queue", "album", "artist", "mix", "mood", "screen", "url", "playlist:aB3dE5gH7j", "jam:ABCDEF"), calls)
    }

    @Test fun `an intent may only open a shared playlist or a jam`() {
        assertTrue(router.dispatch(Action.Playlist("aB3dE5gH7j"), Origin.INTENT))
        assertTrue(router.dispatch(Action.Jam("ABCDEF"), Origin.INTENT))
        for (u in listOf("play/$vid", "queue/$vid", "album/$sp", "artist/$sp", "mix?seed=$vid", "mood/Chill", "screen/settings", "url?u=https%3A%2F%2Fgithub.com"))
            assertFalse(u, router.dispatch("juke://$u", Origin.INTENT))
        assertEquals(listOf("playlist:aB3dE5gH7j", "jam:ABCDEF"), calls)
    }

    @Test fun `an unparseable uri runs nothing`() {
        assertFalse(router.dispatch("juke://explode/now", Origin.CARD))
        assertEquals(emptyList<String>(), calls)
    }
}
