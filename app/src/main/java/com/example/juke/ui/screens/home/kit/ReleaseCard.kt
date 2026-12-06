package com.example.juke.ui.screens.home.kit

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.juke.models.SpotifyAlbum
import com.example.juke.ui.components.ActionMenu
import com.example.juke.ui.components.MenuAction
import com.example.juke.ui.components.onRightClick
import com.example.juke.ui.theme.GlassLevel
import com.example.juke.ui.theme.GlassShapes
import com.example.juke.ui.theme.glassPane
import com.example.juke.utils.rememberJukeHaptics
import java.time.LocalDate
import java.time.format.DateTimeFormatter

internal val releaseDateFormat = DateTimeFormatter.ofPattern("MMM d")

@Composable
internal fun ReleaseCard(album: SpotifyAlbum, onClick: () -> Unit, actions: List<MenuAction>) {
    val date = remember(album.releaseDate) {
        album.releaseDate?.let { runCatching { LocalDate.parse(it).format(releaseDateFormat) }.getOrNull() }
    }
    val artist = album.artists.joinToString(", ") { it.name }
    val kind = if (album.albumType == "single") "Single" else "Album"
    ReleaseCard(
        album.name, listOfNotNull(artist, date).joinToString(" · "), album.images.firstOrNull()?.url,
        "${album.name}, $kind by $artist${date?.let { ", released $it" }.orEmpty()}", "Open ${album.name}", onClick, actions,
    )
}

/** The release card from plain fields: art on top, a name and one muted line. [actions] empty = no long-press menu. */
@Composable
internal fun ReleaseCard(title: String, line: String, imageUrl: String?, description: String, clickLabel: String, onClick: () -> Unit, actions: List<MenuAction> = emptyList()) {
    val haptic = rememberJukeHaptics()
    var menuOpen by remember { mutableStateOf(false) }
    val menu = actions.isNotEmpty()
    Column(
        modifier = Modifier
            .width(148.dp)
            .glassPane(GlassShapes.Card, GlassLevel.Regular)
            .semantics(mergeDescendants = true) { contentDescription = description }
            .onRightClick { if (menu) menuOpen = true }
            .combinedClickable(
                role = Role.Button,
                onClickLabel = clickLabel,
                onLongClickLabel = if (menu) "More options for $title" else null,
                onLongClick = if (menu) ({ haptic.heavyClick(); menuOpen = true }) else null
            ) { haptic.click(); onClick() }
    ) {
        if (menu) ActionMenu(menuOpen, { menuOpen = false }, actions)
        ArtImage(imageUrl, Modifier.fillMaxWidth().height(148.dp))
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(line, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
