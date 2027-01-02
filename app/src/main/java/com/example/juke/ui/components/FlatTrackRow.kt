package com.example.juke.ui.components

import androidx.compose.runtime.remember
import androidx.compose.foundation.interaction.MutableInteractionSource
import com.example.juke.ui.theme.pressScale
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.juke.ui.icons.JukeIcons
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage

/** Flat, dense track row shared by the album / artist / playlist detail screens (matches Library). */
@Composable
fun FlatTrackRow(
    imageUrl: String?,
    title: String,
    subtitle: String,
    duration: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** Long press, right click and the 3 dots open these. Empty: no menu. */
    actions: List<MenuAction> = emptyList(),
    /** Shown instead of the cover (album tracklists, where every cover would be the same). */
    number: Int? = null,
    /** From [rememberDownloadProgress]: the row turns into a filling skeleton while the song downloads. */
    downloadProgress: Int? = null
) {
    var menuOpen by remember { mutableStateOf(false) }
    val rowSource = remember { MutableInteractionSource() }
    Column(modifier = modifier.fillMaxWidth()) {
        Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .focusRing()
                .onMenuKey { if (actions.isNotEmpty()) menuOpen = true }
                .pressScale(rowSource)
                .clip(RoundedCornerShape(10.dp))
                .onRightClick { menuOpen = true }
                .combinedClickable(
                    interactionSource = rowSource,
                    indication = androidx.compose.foundation.LocalIndication.current,
                    onLongClick = if (actions.isEmpty()) null else ({ menuOpen = true }),
                    onClick = onClick
                )
                .downloadSkeleton(downloadProgress)
                .heightIn(min = 48.dp)
                .padding(horizontal = 4.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (number != null) Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                Text(
                    number.toString(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else AsyncImage(
                model = imageUrl ?: "",
                contentDescription = null,
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)),
                contentScale = ContentScale.Crop
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    if (downloadProgress != null) "${downloadLabel(downloadProgress)} · $subtitle" else subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                duration,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.padding(end = 8.dp)
            )
            if (actions.isNotEmpty()) IconButton(onClick = { menuOpen = true }, Modifier.size(36.dp)) {
                Icon(JukeIcons.More, "Options for $title", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        ActionMenu(menuOpen, { menuOpen = false }, actions)
        }
        HorizontalDivider(
            modifier = Modifier.padding(start = 60.dp),
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
        )
    }
}
