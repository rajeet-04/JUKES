package com.example.juke.home.layout

import android.content.Context
import com.example.juke.BuildConfig
import com.example.juke.home.HomeSection
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Debug builds only: Power Tools can put the static nodes of `debug-showcase.json` (every renderer, realistic content)
 * at the top of Home, to see them on a device. The layouts-v2 fixtures ship as debug assets (app/build.gradle.kts), and
 * the switch is kept in debug prefs so it survives a restart.
 */
object DebugSamples {
    private const val PREFS = "debug_sdui"
    private const val KEY = "showcase"
    val cards = MutableStateFlow<List<HomeSection>>(emptyList())

    /** The static sections of a v2 document: tree nodes and banners. Source-bound ones (radio, local rows) are left out. */
    fun cardsFrom(text: String): List<HomeSection> =
        HomeLayoutParser.parse(text, Int.MAX_VALUE, Instant.now()).layout?.sections.orEmpty().mapNotNull { s ->
            s.node?.takeUnless { it.type == "shelf" && it.source != null }?.let { HomeSection.RemoteCard(s.id, it) } // a source-bound shelf needs the feed
                ?: s.banner?.let { HomeSection.Banner(s.id, it.title, it.body, it.image?.takeIf(HomeHead::allowedImage), it.button, s.action) }
        }

    private fun showcase(context: Context) = cardsFrom(context.assets.open("debug-showcase.json").bufferedReader().readText())

    /** Called at app start: brings the switch back as it was left. */
    fun restore(context: Context) {
        if (BuildConfig.DEBUG && context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)) cards.value = showcase(context)
    }

    fun set(context: Context, on: Boolean) {
        if (!BuildConfig.DEBUG) return
        cards.value = if (on) showcase(context) else emptyList()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, on).apply()
    }
}
