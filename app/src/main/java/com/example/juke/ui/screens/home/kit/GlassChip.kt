package com.example.juke.ui.screens.home.kit

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.juke.ui.theme.GlassShapes
import com.example.juke.ui.theme.liquidGlass
import com.example.juke.utils.rememberJukeHaptics

/** The clear liquid-glass pill of Home's mood row; a picked one is a brighter body of the same glass. */
@Composable
internal fun GlassChip(label: String, on: Boolean, clickLabel: String, touchTarget: Boolean = false, onClick: () -> Unit) {
    val haptic = rememberJukeHaptics()
    // [touchTarget] grows the layout to a 48 dp target around the pill; Home's own mood row stays as it was (no growth).
    Box(if (touchTarget) Modifier.minimumInteractiveComponentSize() else Modifier) { Box(
        Modifier
            .clip(GlassShapes.Pill)
            .liquidGlass(shape = GlassShapes.Pill, fill = MaterialTheme.colorScheme.onSurface.copy(alpha = if (on) 0.22f else 0.05f), blur = 2.dp)
            .clickable(role = Role.Button, onClickLabel = clickLabel) { haptic.click(); onClick() }
            .semantics { selected = on }
            .padding(horizontal = 16.dp, vertical = 9.dp)
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
    } }
}
