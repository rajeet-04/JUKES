package com.example.juke.ui.screens.home.remote

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.juke.home.layout.NodeRenderer
import com.example.juke.home.layout.RendererRegistry
import com.example.juke.home.layout.UiNode
import com.example.juke.home.layout.parseAction
import com.example.juke.ui.components.GlassPillButton
import com.example.juke.ui.screens.home.kit.ArtCorner
import com.example.juke.ui.screens.home.kit.ArtImage

/** `box`/`row`/`column`/`text`/`image`/`spacer`/`button` (visual spec 2.2). Fallible work (token and action parsing) is in `prepare`. */
internal object Primitives {
    fun all(reg: () -> RendererRegistry): Map<String, NodeRenderer> = mapOf(
        "column" to layout(reg), "row" to layout(reg), "box" to layout(reg),
        "text" to NodeRenderer(::text), "image" to NodeRenderer(::image), "spacer" to NodeRenderer(::spacer), "button" to NodeRenderer(::button),
    )

    private fun layout(reg: () -> RendererRegistry) = NodeRenderer { n ->
        n as UiNode.Container
        val surface = n.style["surface"]?.takeIf { it != "plain" }
        val action = n.action?.let(::parseAction)
        val gap = Tok.space(n.style["gap"]) ?: 8.dp
        val pad = Tok.space(n.style["padding"]) ?: if (surface != null) 16.dp else 0.dp
        val align = n.style["align"]
        val label = firstText(n).orEmpty()
        val draw: @Composable () -> Unit = {
            val kids: @Composable () -> Unit = { n.children.forEach { c -> key(c.id) { reg().Node(c) } } }
            val inner: @Composable () -> Unit = {
                when (n.type) {
                    "row" -> Row(Modifier.padding(pad), Arrangement.spacedBy(gap), when (align) { "start" -> Alignment.Top; "end" -> Alignment.Bottom; else -> Alignment.CenterVertically }) { kids() }
                    "box" -> Box(Modifier.padding(pad), contentAlignment = when (align) { "center" -> Alignment.TopCenter; "end" -> Alignment.TopEnd; else -> Alignment.TopStart }) { kids() }
                    else -> Column(Modifier.padding(pad), Arrangement.spacedBy(gap), Tok.align(align)) { kids() }
                }
            }
            if (surface != null) GlassCardRoot(surface, action, label, inner) else inner()
        }
        draw
    }

    private fun firstText(n: UiNode): String? = when (n) {
        is UiNode.Leaf -> n.data["text"] ?: n.data["title"]
        is UiNode.Container -> n.children.firstNotNullOfOrNull(::firstText)
    }

    private fun text(n: UiNode): (@Composable () -> Unit)? {
        val s = (n as UiNode.Leaf).data["text"] ?: return null
        val lines = n.style["max_lines"]?.toIntOrNull() ?: 2
        val draw: @Composable () -> Unit = {
            Text(
                s, style = Tok.textStyle(n.style["text"], "body"), color = Tok.color(n.style["color"], "muted"),
                fontWeight = Tok.weight(n.style["weight"]), maxLines = lines, overflow = TextOverflow.Ellipsis,
            )
        }
        return draw
    }

    /** A missing `url` means the host was refused: the node is dropped, no empty box. */
    private fun image(n: UiNode): (@Composable () -> Unit)? {
        val d = (n as UiNode.Leaf).data
        val url = d["url"] ?: return null
        val size = n.style["size"] ?: "art"
        val alt = d["alt"]
        val corner = if (n.style["corner"] == "none") RoundedCornerShape(0.dp) else RoundedCornerShape(if (size == "thumb") 8.dp else ArtCorner)
        val box = when (size) {
            "thumb" -> Modifier.size(48.dp); "cover" -> Modifier.size(148.dp)
            "fill" -> Modifier.fillMaxWidth().aspectRatio(1f); else -> Modifier.size(112.dp)
        }
        val draw: @Composable () -> Unit = {
            val sem = if (alt != null) Modifier.semantics { contentDescription = alt } else Modifier
            Box(box.clip(corner).then(sem)) { ArtImage(url, Modifier.matchParentSize()) }
        }
        return draw
    }

    private fun spacer(n: UiNode): (@Composable () -> Unit)? {
        val size = Tok.space(n.style["size"]) ?: 8.dp
        val draw: @Composable () -> Unit = { Spacer(Modifier.size(size)) }
        return draw
    }

    /** A button with no usable action is dropped (as BannerCard drops its button). */
    private fun button(n: UiNode): (@Composable () -> Unit)? {
        val label = (n as UiNode.Leaf).data["label"] ?: return null
        val action = n.action?.let(::parseAction) ?: return null
        val text = n.style["kind"] == "text"
        val draw: @Composable () -> Unit = {
            val run = LocalCardActions.current
            if (text) {
                // No start padding, so the label lines up with the title and body above it.
                TextButton({ run(action) }, Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(start = 0.dp, top = 8.dp, end = 12.dp, bottom = 8.dp)) {
                    Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            } else GlassPillButton(label, { run(action) })
        }
        return draw
    }
}
