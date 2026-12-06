package com.example.juke.ui.screens.home.remote

import androidx.compose.runtime.Composable
import com.example.juke.home.HomeSection
import com.example.juke.home.layout.NodeRenderer
import com.example.juke.home.layout.UiNode
import com.example.juke.home.layout.parseAction
import com.example.juke.ui.screens.home.kit.BannerCard
import com.example.juke.ui.theme.GlassLevel

/**
 * `hero` and `banner`: [BannerCard]'s layout. `hero` takes `subtitle` where `banner` takes `body`, and a `surface` of
 * `glass` (default `glass.raised`). `eyebrow` is ignored: no native card has one. No usable action: plain text, no button.
 */
internal object Hero {
    private fun card(second: String) = NodeRenderer { n ->
        val d = (n as UiNode.Leaf).data
        val title = d["title"] ?: return@NodeRenderer null
        val section = HomeSection.Banner(n.id, title, d[second], d["image"], d["button"], n.action)
        val action = n.action?.let(::parseAction)
        val level = if (n.style["surface"] == "glass") GlassLevel.Regular else GlassLevel.Thick
        val draw: @Composable () -> Unit = {
            val run = LocalCardActions.current
            BannerCard(section, action?.let { { run(it) } }, level)
        }
        draw
    }

    val hero = card("subtitle")
    val banner = card("body")
}
