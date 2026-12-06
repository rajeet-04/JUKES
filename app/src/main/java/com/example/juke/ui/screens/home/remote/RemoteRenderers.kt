package com.example.juke.ui.screens.home.remote

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.juke.home.layout.NodeRenderer
import com.example.juke.home.layout.RendererRegistry
import com.example.juke.home.layout.UiNode
import com.example.juke.home.layout.UiNodeDecoder

/** Every tree renderer by node type; grows one group at a time. */
internal object RemoteRenderers {
    fun all(reg: () -> RendererRegistry): Map<String, NodeRenderer> = placeholders(reg) + Primitives.all(reg) + mapOf("tile" to Tile.renderer, "wide_card" to WideCard.renderer, "hero" to Hero.hero, "banner" to Hero.banner, "chip" to Chip.renderer, "text_block" to TextBlock.renderer, "shelf" to Shelf.renderer(reg), "chips" to Chrome.chips, "spun_card" to Chrome.spun)

    /** Text for leaves, a column for containers: stands in for a type until its renderer lands. */
    private fun placeholders(reg: () -> RendererRegistry): Map<String, NodeRenderer> {
        val leaf = NodeRenderer { n ->
            val text = (n as? UiNode.Leaf)?.data?.let { it["title"] ?: it["text"] ?: it["label"] ?: it["body"] }
            val draw: @Composable () -> Unit = { if (text != null) Text(text, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodyMedium) }
            draw
        }
        val container = NodeRenderer { n ->
            n as UiNode.Container
            val draw: @Composable () -> Unit = {
                Column {
                    n.title?.let { Text(it, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleLarge) }
                    n.children.forEach { c -> key(c.id) { reg().Node(c) } }
                }
            }
            draw
        }
        return UiNodeDecoder.TYPES.associateWith { if (it in UiNodeDecoder.CONTAINERS) container else leaf }
    }
}
