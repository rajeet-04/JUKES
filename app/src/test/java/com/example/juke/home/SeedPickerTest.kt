package com.example.juke.home

import com.example.juke.config.Cfg
import com.example.juke.models.Track
import org.junit.Assert.assertEquals
import org.junit.Test

class SeedPickerTest {
    private fun t(i: Int, artist: String = "A$i", yt: String? = "v$i") = Track(uuid = "u$i", title = "T$i", artist = artist, durationSec = 1, ytVideoId = yt)

    @Test fun `defaults reproduce the old inline seed choice`() {
        val recent = (1..12).map { t(it, artist = "A${it % 10}") } + t(40, yt = null)
        val most = (20..60).map { t(it) } + t(3)
        val fav = (70..90).map { t(it) }
        val old = (recent.filter { it.ytVideoId != null }.distinctBy { it.artist }.take(8) +
            most.filter { it.ytVideoId != null } + fav.filter { it.ytVideoId != null }).distinctBy { it.uuid }
        val new = SeedPicker.pick(recent, most, fav, Cfg.recsSeedCount.default, Cfg.recsMostPlayedMax.default, Cfg.recsFavouritesMax.default)
        assertEquals(old.map { it.uuid }, new.map { it.uuid })
    }

    @Test fun `caps limit each list`() {
        val l = (1..20).map { t(it) }
        val got = SeedPicker.pick(l, l.map { t(it.uuid.drop(1).toInt() + 100) }, l.map { t(it.uuid.drop(1).toInt() + 200) }, 2, 3, 0)
        assertEquals(5, got.size)
    }
}
