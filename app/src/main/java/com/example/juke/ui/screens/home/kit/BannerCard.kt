package com.example.juke.ui.screens.home.kit

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.juke.home.HomeSection
import com.example.juke.ui.components.GlassPillButton
import com.example.juke.ui.theme.GlassLevel
import com.example.juke.ui.theme.GlassShapes
import com.example.juke.ui.theme.glassPane

/**
 * A card a layout can add without an app update: headline, optional body and image, optional button. Built from the same
 * glass pane, type styles and pill button as [HeroMixCard]. [onClick] is null when the banner has no (usable) action:
 * then it is plain text, not tappable, and has no button.
 */
@Composable
internal fun BannerCard(section: HomeSection.Banner, onClick: (() -> Unit)?, level: GlassLevel = GlassLevel.Thick) {
    val tap = if (onClick != null) Modifier.clickable(role = Role.Button, onClickLabel = section.button ?: section.title, onClick = onClick) else Modifier
    Box(
        Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .glassPane(GlassShapes.Card, level)
            .then(tap)
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            section.image?.let {
                Box(Modifier.size(112.dp).clip(RoundedCornerShape(ArtCorner))) { ArtImage(it, Modifier.fillMaxSize()) }
                Spacer(Modifier.width(16.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(section.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                section.body?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis) }
                if (onClick != null && section.button != null) {
                    Spacer(Modifier.height(10.dp))
                    GlassPillButton(text = section.button, onClick = onClick)
                }
            }
        }
    }
}
