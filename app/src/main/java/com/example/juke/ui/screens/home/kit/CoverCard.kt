package com.example.juke.ui.screens.home.kit

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.juke.ui.components.onRightClick
import com.example.juke.ui.theme.GlassLevel
import com.example.juke.ui.theme.GlassShapes
import com.example.juke.ui.theme.glassPane
import com.example.juke.utils.rememberJukeHaptics

/** Square art with a caption over a dark fade, on a glass card; the shared shape for song lanes. */
@Composable
internal fun CoverCard(
    title: String,
    subtitle: String,
    imageUrl: String?,
    description: String,
    loading: Boolean = false,
    menu: MenuSlot? = null,
    clickLabel: String = "Play $title",
    onClick: () -> Unit,
) {
    val haptic = rememberJukeHaptics()
    var menuOpen by remember { mutableStateOf(false) }
    // The caption sits on a dark fade over art. With no art (none, or it failed to load) there is no fade and no white text.
    var artFailed by remember(imageUrl) { mutableStateOf(false) }
    val hasArt = imageUrl != null && !artFailed
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMedium), label = "coverCardScale")
    Box(
        modifier = Modifier
            .size(148.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .glassPane(GlassShapes.Card, GlassLevel.Regular)
            .semantics(mergeDescendants = true) { contentDescription = description }
            .onRightClick { if (menu != null) menuOpen = true }
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClickLabel = clickLabel,
                onLongClickLabel = if (menu == null) null else "More options for $title",
                onLongClick = if (menu == null) null else ({ haptic.heavyClick(); menuOpen = true })
            ) { haptic.click(); onClick() }
    ) {
        menu?.invoke(menuOpen) { menuOpen = false }
        ArtImage(imageUrl, Modifier.fillMaxSize(), onFailed = { artFailed = true })
        if (hasArt) Box(Modifier.fillMaxSize().background(Brush.verticalGradient(colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f)), startY = 160f)))
        Column(Modifier.align(Alignment.BottomStart).padding(12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = if (hasArt) Color.White else MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.labelMedium, color = if (hasArt) Color.White.copy(alpha = 0.78f) else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (loading) LoadingVeil()
    }
}
