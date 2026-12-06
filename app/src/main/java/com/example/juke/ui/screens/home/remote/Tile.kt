package com.example.juke.ui.screens.home.remote

import androidx.compose.runtime.Composable
import com.example.juke.home.layout.NodeRenderer
import com.example.juke.home.layout.UiNode
import com.example.juke.home.layout.parseAction
import com.example.juke.ui.screens.home.kit.CoverCard

/** `tile`: a [CoverCard] (visual spec 2.1). A missing image shows the kit placeholder; no action = a card that does nothing when tapped. */
internal object Tile {
    val renderer = NodeRenderer { n ->
        val d = (n as UiNode.Leaf).data
        val title = d["title"] ?: return@NodeRenderer null
        val subtitle = d["subtitle"].orEmpty()
        val image = d["image"]
        val action = n.action?.let(::parseAction)
        val draw: @Composable () -> Unit = {
            val run = LocalCardActions.current
            CoverCard(
                title, subtitle, image, listOf(title, subtitle).filter { it.isNotEmpty() }.joinToString(", "),
                clickLabel = "${Tok.verb(action)} $title",
            ) { action?.let(run) }
        }
        draw
    }
}
