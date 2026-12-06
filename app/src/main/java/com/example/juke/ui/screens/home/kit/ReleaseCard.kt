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
    val haptic = rememberJukeHaptics()
    var menuOpen by remember { mutableStateOf(false) }
    val date = remember(album.releaseDate) {
        album.releaseDate?.let { runCatching { LocalDate.parse(it).format(releaseDateFormat) }.getOrNull() }
    }
    val artist = album.artists.joinToString(", ") { it.name }
    val kind = if (album.albumType == "single") "Single" else "Album"
    Column(
        modifier = Modifier
            .width(148.dp)
            .glassPane(GlassShapes.Card, GlassLevel.Regular)
            .semantics(mergeDescendants = true) {
                contentDescription = "${album.name}, $kind by $artist${date?.let { ", released $it" }.orEmpty()}"
            }
            .onRightClick { menuOpen = true }
            .combinedClickable(
                role = Role.Button,
                onClickLabel = "Open ${album.name}",
                onLongClickLabel = "More options for ${album.name}",
                onLongClick = { haptic.heavyClick(); menuOpen = true }
            ) { haptic.click(); onClick() }
    ) {
        ActionMenu(menuOpen, { menuOpen = false }, actions)
        ArtImage(album.images.firstOrNull()?.url, Modifier.fillMaxWidth().height(148.dp))
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(album.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(artist, date).joinToString(" · "), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
