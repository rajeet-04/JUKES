package com.example.juke.ui.spike

import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.juke.home.HomeSection
import com.example.juke.ui.components.GlassPillButton
import com.example.juke.ui.screens.home.kit.ArtImage
import com.example.juke.ui.screens.home.kit.BannerCard
import com.example.juke.ui.screens.home.kit.CoverCard
import com.example.juke.ui.screens.home.kit.SectionHeader
import com.example.juke.ui.theme.GlassLevel
import com.example.juke.ui.theme.GlassShapes
import com.example.juke.ui.theme.glassPane
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Spike (a): one node type, registry of composables, styling only through named tokens. Unknown type = skipped. */
@Serializable
data class Node(
    val type: String,
    val id: String? = null,
    val title: String? = null,
    val data: Map<String, String> = emptyMap(),
    val style: Map<String, String> = emptyMap(),
    val params: Map<String, String> = emptyMap(),
    val action: String? = null,
    val children: List<Node> = emptyList(),
)

private val json = Json { ignoreUnknownKeys = true; isLenient = true }
fun decodeNode(s: String): Node = json.decodeFromString(s)

@Composable
fun Render(n: Node) { registry[n.type]?.invoke(n) }

private fun act(n: Node) { Log.d("RendererSpike", "action ${n.action}") }

private fun space(t: String?): Dp = when (t) { "xs" -> 4.dp; "s" -> 8.dp; "m" -> 12.dp; "l" -> 16.dp; "xl" -> 24.dp; else -> 0.dp }

@Composable
private fun textStyle(t: String?) = with(MaterialTheme.typography) {
    when (t) { "title.lg" -> titleLarge; "title.md" -> titleMedium; "body.sm" -> bodySmall; "label.md" -> labelMedium; else -> bodyMedium }
}

@Composable
private fun color(t: String?) = with(MaterialTheme.colorScheme) {
    when (t) { "on_surface_variant" -> onSurfaceVariant; "primary", "accent" -> primary; else -> onSurface }
}

private fun Node.corner() = when (style["corner"]) { "pill" -> GlassShapes.Pill; "none" -> RoundedCornerShape(0.dp); else -> GlassShapes.Card }

@Composable
private fun Node.box(): Modifier {
    val glass = when (style["surface"]) { "glass" -> Modifier.glassPane(corner(), GlassLevel.Regular); "glass.thin" -> Modifier.glassPane(corner(), GlassLevel.Thin); else -> Modifier }
    return glass.padding(space(style["padding"]))
}

private val registry: Map<String, @Composable (Node) -> Unit> = buildMap {
    put("shelf") { n ->
        Column {
            SectionHeader(n.title.orEmpty())
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) { items(n.children) { Render(it) } }
        }
    }
    put("tile") { n ->
        val t = n.data["title"].orEmpty(); val s = n.data["subtitle"].orEmpty()
        CoverCard(t, s, n.data["image"], "$t, $s") { act(n) }
    }
    put("hero") { n ->
        BannerCard(HomeSection.Banner(n.id ?: "hero", n.data["title"].orEmpty(), n.data["body"], n.data["image"], n.data["button"], n.action)) { act(n) }
    }
    put("box") { n -> Box(n.box()) { n.children.forEach { Render(it) } } }
    put("column") { n -> Column(n.box(), Arrangement.spacedBy(space(n.style["gap"]))) { n.children.forEach { Render(it) } } }
    put("row") { n -> Row(n.box(), Arrangement.spacedBy(space(n.style["gap"])), Alignment.CenterVertically) { n.children.forEach { Render(it) } } }
    put("text") { n -> Text(n.data["text"].orEmpty(), style = textStyle(n.style["text"]), color = color(n.style["color"]), maxLines = n.style["max_lines"]?.toIntOrNull() ?: Int.MAX_VALUE) }
    put("image") { n ->
        val ratio = when (n.style["aspect"]) { "16_9" -> 16f / 9; "4_3" -> 4f / 3; else -> 1f }
        ArtImage(n.data["url"], Modifier.fillMaxWidth().aspectRatio(ratio).clip(n.corner()))
    }
    put("spacer") { n -> Spacer(Modifier.size(space(n.style["size"]))) }
    put("button") { n ->
        val label = n.data["label"].orEmpty()
        if (n.style["kind"] == "text") TextButton({ act(n) }) { Text(label) } else GlassPillButton(label, { act(n) })
    }
}
