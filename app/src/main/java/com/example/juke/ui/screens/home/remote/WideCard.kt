package com.example.juke.ui.screens.home.remote

import androidx.compose.runtime.Composable
import com.example.juke.home.layout.NodeRenderer
import com.example.juke.home.layout.UiNode
import com.example.juke.home.layout.parseAction
import com.example.juke.ui.screens.home.kit.ReleaseCard

/** `wide_card`: a release card from plain fields. The badge rides in the subtitle line as `subtitle · badge`, never as a pill. */
internal object WideCard {
    val renderer = NodeRenderer { n ->
        val d = (n as UiNode.Leaf).data
        val title = d["title"] ?: return@NodeRenderer null
        val line = listOfNotNull(d["subtitle"], d["badge"]).joinToString(" · ")
        val action = n.action?.let(::parseAction)
        val draw: @Composable () -> Unit = {
            val run = LocalCardActions.current
            ReleaseCard(title, line, d["image"], listOf(title, d["subtitle"], d["badge"]).filterNotNull().joinToString(", "), "${Tok.verb(action)} $title", { action?.let(run) })
        }
        draw
    }
}
