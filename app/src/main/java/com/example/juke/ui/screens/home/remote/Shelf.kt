package com.example.juke.ui.screens.home.remote

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.juke.home.layout.NodeRenderer
import com.example.juke.home.layout.RendererRegistry
import com.example.juke.home.layout.UiNode
import com.example.juke.ui.components.ArrowRow
import com.example.juke.ui.screens.home.kit.SectionHeader
import com.example.juke.ui.theme.GlassLevel
import com.example.juke.ui.theme.GlassShapes
import com.example.juke.ui.theme.glassPane

/**
 * `shelf` with static children: a [SectionHeader] over an [ArrowRow] (`row`, and `grid2`, for which Home has no generic
 * grid), or a glass column (`list`). Children that cannot draw are left out up front; fewer than two left drops the whole
 * shelf (a lone card in a row looks broken). A shelf made only of chips is the mood row (inset 16, gap 8, no header inset).
 * A source-bound shelf has nothing to draw yet and is skipped.
 */
internal object Shelf {
    fun renderer(reg: () -> RendererRegistry) = NodeRenderer { n ->
        n as UiNode.Container
        if (n.source != null) return@NodeRenderer null
        val drawn = n.children.mapNotNull { c -> reg().resolve(c)?.let { c.id to it } }
        if (drawn.size < 2) return@NodeRenderer null
        val title = n.title
        val chips = n.children.all { it.type == "chip" }
        val list = n.params["layout"] == "list"
        val draw: @Composable () -> Unit = {
            Column {
                if (title != null) SectionHeader(title)
                when {
                    list -> Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().glassPane(GlassShapes.Card, GlassLevel.Regular).padding(vertical = 6.dp)) { drawn.forEach { (_, d) -> d() } }
                    chips -> LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { items(drawn, key = { it.first }) { it.second() } }
                    else -> ArrowRow { items(drawn, key = { it.first }) { it.second() } }
                }
            }
        }
        draw
    }
}
