package com.example.juke.home.layout

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Turns one validated node into something drawable, or null for "nothing to draw". Do every fallible step here
 * (reading data, picking tokens) and keep the returned composable lambda free of throws: Compose cannot catch
 * an exception thrown while composing, so the error boundary only covers this function.
 */
fun interface NodeRenderer {
    fun prepare(node: UiNode): (@Composable () -> Unit)?
}

/**
 * Renderers by node `type`. A type with no renderer is skipped, and a renderer that throws drops just its own node
 * ([onError] hears about it): siblings and the rest of the section keep drawing.
 */
class RendererRegistry(private val renderers: Map<String, NodeRenderer>, private val onError: (UiNode, Throwable) -> Unit = { _, _ -> }) {
    fun resolve(node: UiNode): (@Composable () -> Unit)? {
        val r = renderers[node.type] ?: return null
        return try { r.prepare(node) } catch (e: Exception) { onError(node, e); null }
    }

    /** Draws [node], or nothing. Containers call this for each child, so every node is its own boundary. */
    @Composable
    fun Node(node: UiNode) {
        val drawn = remember(node) { resolve(node) }
        drawn?.invoke()
    }

    companion object {
        /** Placeholders until the real renderers land (visual spec): text for leaves, a column for containers. `chips` and `spun_card` have none yet. */
        fun default(onError: (UiNode, Throwable) -> Unit = { _, _ -> }): RendererRegistry {
            lateinit var reg: RendererRegistry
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
                        n.children.forEach { c -> key(c.id) { reg.Node(c) } }
                    }
                }
                draw
            }
            reg = RendererRegistry(UiNodeDecoder.TYPES.associateWith { if (it in UiNodeDecoder.CONTAINERS) container else leaf }, onError)
            return reg
        }
    }
}
