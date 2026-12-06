package com.example.juke.home.layout

import android.content.Context
import com.example.juke.BuildConfig
import com.example.juke.home.HomeSection
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Debug builds only: Power Tools can put the static nodes of the v2 `valid-tree` fixture at the top of Home as
 * RemoteCards, to see every renderer on a device. The fixture ships as a debug asset (see app/build.gradle.kts).
 */
object DebugSamples {
    val cards = MutableStateFlow<List<HomeSection>>(emptyList())

    fun cardsFrom(text: String): List<HomeSection> =
        HomeLayoutParser.parse(text, Int.MAX_VALUE, Instant.now()).layout?.sections.orEmpty()
            .mapNotNull { s -> s.node?.let { HomeSection.RemoteCard(s.id, it) } }

    fun toggle(context: Context): Boolean {
        if (!BuildConfig.DEBUG) return false
        cards.value = if (cards.value.isEmpty()) cardsFrom(context.assets.open("valid-tree.json").bufferedReader().readText()) else emptyList()
        return cards.value.isNotEmpty()
    }
}
