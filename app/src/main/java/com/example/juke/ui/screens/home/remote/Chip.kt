package com.example.juke.ui.screens.home.remote

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.example.juke.home.layout.NodeRenderer
import com.example.juke.home.layout.UiNode
import com.example.juke.home.layout.parseAction
import com.example.juke.ui.screens.home.kit.GlassChip

/** `chip`: the mood row's glass pill (38 dp tall) inside a 48 dp touch target. No selected state: the server cannot know it. */
internal object Chip {
    val renderer = NodeRenderer { n ->
        val label = (n as UiNode.Leaf).data["label"] ?: return@NodeRenderer null
        val action = n.action?.let(::parseAction)
        val draw: @Composable () -> Unit = {
            val run = LocalCardActions.current
            Box(Modifier.minimumInteractiveComponentSize()) { GlassChip(label, false, "${Tok.verb(action)} $label") { action?.let(run) } }
        }
        draw
    }
}
