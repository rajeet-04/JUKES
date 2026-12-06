package com.example.juke.home.layout

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.example.juke.ui.screens.home.remote.RemoteRenderers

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

    /**
     * A whole card (a section's root): a primitive card that breaks [CardRules] is dropped and reported, one without a
     * `surface` gets `glass` (no free-floating primitive cards on Home), then the tree is drawn node by node.
     */
    @Composable
    fun Card(tree: UiNode) {
        val root = remember(tree) {
            val problem = CardRules.problem(tree)
            when {
                problem != null -> { onError(tree, IllegalArgumentException(problem)); null }
                tree is UiNode.Container && tree.type != "shelf" && "surface" !in tree.style -> tree.copy(style = tree.style + ("surface" to "glass"))
                else -> tree
            }
        }
        if (root != null) Node(root)
    }

    companion object {
        fun default(onError: (UiNode, Throwable) -> Unit = { _, _ -> }): RendererRegistry {
            lateinit var reg: RendererRegistry
            reg = RendererRegistry(RemoteRenderers.all { reg }, onError)
            return reg
        }
    }
}
