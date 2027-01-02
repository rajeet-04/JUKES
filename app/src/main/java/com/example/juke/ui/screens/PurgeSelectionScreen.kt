package com.example.juke.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.juke.cleanup.CleanupFilterStore
import com.example.juke.cleanup.CleanupFilters
import com.example.juke.cleanup.CleanupSong
import com.example.juke.cleanup.CleanupSort
import com.example.juke.cleanup.SavedCleanupFilter
import com.example.juke.cleanup.Show
import com.example.juke.cleanup.SuggestionGroup
import com.example.juke.cleanup.filterFacts
import com.example.juke.cleanup.matching
import com.example.juke.cleanup.playSummary
import com.example.juke.cleanup.suggestionGroup
import com.example.juke.ui.components.GlassAlertDialog
import com.example.juke.ui.components.GlassCard
import com.example.juke.ui.components.GlassFilterChip
import com.example.juke.ui.components.GlassTopAppBar
import com.example.juke.ui.components.TrackListSkeleton
import com.example.juke.ui.icons.JukeIcons
import com.example.juke.utils.rememberJukeHaptics
import com.example.juke.viewmodels.MusicViewModel
import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow

private val presets = listOf(
    SavedCleanupFilter("No recorded plays", CleanupFilters(maxPlays = 0)),
    SavedCleanupFilter("Not played in 30 days", CleanupFilters(idleDays = 30, sort = CleanupSort.LONGEST_UNPLAYED)),
    SavedCleanupFilter("Artists you rarely play", CleanupFilters(artistMaxPlays = 5, sort = CleanupSort.ARTIST)),
    SavedCleanupFilter("Albums you rarely play", CleanupFilters(albumMaxPlays = 2, sort = CleanupSort.ARTIST)),
    SavedCleanupFilter("Often skipped", CleanupFilters(onlySkipped = true))
)

/** Where the filter sheet starts when the built-in suggestions are showing: the closest rule to them. */
private val suggestedAsFilters = CleanupFilters(maxPlays = 4, idleDays = 14)

/** Downloaded songs to delete: the built-in suggestions, or the user's own filters. Deleting can be undone for 5 seconds. */
@Composable
fun PurgeSelectionScreen(
    musicViewModel: MusicViewModel,
    onNavigateBack: () -> Unit,
    bottomPadding: Dp = 0.dp
) {
    val haptic = rememberJukeHaptics()
    val purge by musicViewModel.purgeState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val store = remember { CleanupFilterStore(context) }
    var filters by remember { mutableStateOf(store.active) }
    var saved by remember { mutableStateOf(store.saved) }
    var editing by remember { mutableStateOf(false) }
    var deletingFilter by remember { mutableStateOf<SavedCleanupFilter?>(null) }
    var loaded by remember { mutableStateOf<List<CleanupSong>?>(null) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    // Keeps deleted rows hidden until the reload after the deletion has landed.
    var hidden by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirming by remember { mutableStateOf(false) }

    LaunchedEffect(purge.pending) {
        val pendingIds = purge.pending?.trackIds
        if (pendingIds != null) hidden = pendingIds
        loaded = musicViewModel.loadCleanupSongs()
        if (pendingIds == null) hidden = emptySet()
    }

    val available = remember(loaded, hidden) { loaded?.filterNot { it.track.uuid in hidden } }
    val tracks = remember(available, filters) { available?.matching(filters) }
    val chosen = tracks.orEmpty().filter { it.track.uuid in selected }
    fun sizeOf(list: List<CleanupSong>) = formatFileSize(list.sumOf { it.sizeBytes })
    fun use(next: CleanupFilters?) {
        filters = next
        store.active = next
        // A selection made under other rules shouldn't carry over to a list that hides part of it.
        selected = emptySet()
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            GlassTopAppBar(
                title = { Text("Free up space", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(JukeIcons.Back, "Back", tint = MaterialTheme.colorScheme.onSurface)
                    }
                },
                actions = {
                    if (!tracks.isNullOrEmpty()) {
                        val all = chosen.size == tracks.size
                        TextButton(onClick = {
                            haptic.click()
                            selected = if (all) emptySet() else tracks.map { it.track.uuid }.toSet()
                        }) { Text(if (all) "Deselect all" else "Select all") }
                    }
                }
            )
            if (tracks != null) FilterBar(
                filters = filters,
                saved = saved,
                onEdit = { editing = true },
                onUse = ::use,
                onDelete = { deletingFilter = it }
            )
            when {
                tracks == null -> TrackListSkeleton(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 12.dp, bottom = bottomPadding + 24.dp)
                )

                tracks.isEmpty() -> Column(
                    Modifier.fillMaxSize().padding(start = 32.dp, end = 32.dp, bottom = bottomPadding),
                    verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("Nothing to clean up", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(
                        if (filters == null) "Songs you rarely play will show up here." else "No downloaded songs match these filters.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                else -> LazyColumn(
                    modifier = Modifier.weight(1f),
                    // Room for the delete bar, so the last song can always scroll clear of it.
                    contentPadding = PaddingValues(bottom = bottomPadding + if (chosen.isNotEmpty() || purge.pending != null) 96.dp else 24.dp)
                ) {
                    item(key = "summary") {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                            Text(
                                sizeOf(tracks),
                                style = MaterialTheme.typography.displaySmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                summaryText(songs(tracks.size), filters),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    val groups: List<Pair<String?, List<CleanupSong>>> = when {
                        filters == null -> tracks.groupBy { suggestionGroup(it) }
                            .let { found -> SuggestionGroup.entries.mapNotNull { g -> found[g]?.let { g.title to it } } }
                        filters?.sort == CleanupSort.ARTIST -> tracks.groupBy { it.leadArtist }.toList()
                        else -> listOf(null to tracks)
                    }
                    groups.forEach { (title, songs) ->
                        val ids = songs.map { it.track.uuid }.toSet()
                        if (title != null) item(key = "group:$title") {
                            val allChosen = selected.containsAll(ids)
                            GroupHeader(
                                title = title,
                                detail = "${songs(songs.size)}, ${sizeOf(songs)}",
                                allSelected = allChosen
                            ) {
                                haptic.click()
                                selected = if (allChosen) selected - ids else selected + ids
                            }
                        }
                        items(songs, key = { it.track.uuid }) { song ->
                            val id = song.track.uuid
                            PurgeTrackItem(song, filterFacts(song, filters), id in selected) {
                                haptic.click()
                                selected = if (it) selected + id else selected - id
                            }
                        }
                    }
                }
            }
        }

        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(start = 12.dp, end = 12.dp, bottom = bottomPadding + 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (purge.failed) ActionBar("Some songs couldn't be deleted", null, "OK") { musicViewModel.dismissPurgeFailure() }
            purge.pending?.let { pending ->
                ActionBar(
                    "${songs(pending.tracks.size)} deleted", null,
                    action = if (purge.committing) "Deleting…" else "Undo",
                    enabled = !purge.committing
                ) { musicViewModel.undoPurge() }
            }
            if (chosen.isNotEmpty()) {
                ActionBar("${songs(chosen.size)} selected", sizeOf(chosen), "Delete", danger = true, enabled = !purge.committing) {
                    confirming = true
                }
            }
        }
    }

    if (confirming) {
        GlassAlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Delete ${songs(chosen.size)}?") },
            text = {
                val liked = chosen.count { it.track.isFavourite }
                val listed = chosen.count { it.inPlaylist }
                val also = listOfNotNull(
                    "$liked from your liked songs".takeIf { liked > 0 }, "$listed from your playlists".takeIf { listed > 0 }
                ).joinToString(" and ")
                Text(
                    "This removes the downloaded files and frees ${sizeOf(chosen)}." +
                        (if (also.isEmpty()) "" else " It also removes $also.") +
                        " You can undo for 5 seconds before deletion is permanent."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    hidden = hidden + chosen.map { it.track.uuid }
                    musicViewModel.stagePurge(chosen.map { it.track })
                    selected = emptySet()
                    confirming = false
                }, enabled = chosen.isNotEmpty() && !purge.committing) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton({ confirming = false }) { Text("Cancel", color = MaterialTheme.colorScheme.onSurface) } }
        )
    }

    if (editing) {
        CleanupFilterSheet(
            initial = filters ?: suggestedAsFilters,
            songs = available.orEmpty(),
            saved = saved,
            onSave = { new ->
                saved = saved.filterNot { it.name.equals(new.name, ignoreCase = true) } + new
                store.saved = saved
                use(new.filters)
                editing = false
            },
            onApply = {
                use(it)
                editing = false
            },
            onDismiss = { editing = false }
        )
    }

    deletingFilter?.let { filter ->
        GlassAlertDialog(
            onDismissRequest = { deletingFilter = null },
            title = { Text("Remove \"${filter.name}\"?") },
            text = { Text("This removes the saved filter. Your songs are not affected.") },
            confirmButton = {
                TextButton({
                    saved = saved - filter
                    store.saved = saved
                    if (filters == filter.filters) use(null)
                    deletingFilter = null
                }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton({ deletingFilter = null }) { Text("Cancel", color = MaterialTheme.colorScheme.onSurface) } }
        )
    }
}

private fun summaryText(count: String, filters: CleanupFilters?): String {
    if (filters == null) return "in $count you may not need. Liked and playlist songs are not suggested."
    val exposed = listOfNotNull(
        "liked songs".takeIf { filters.liked != Show.HIDE }, "playlist songs".takeIf { filters.inPlaylists != Show.HIDE }
    ).joinToString(" and ")
    return "in $count that match your filters." + if (exposed.isEmpty()) "" else " This list can include $exposed."
}

/** Filters, the built-in suggestions, ready-made filters, then the user's own. The active saved one can be removed. */
@Composable
private fun FilterBar(
    filters: CleanupFilters?,
    saved: List<SavedCleanupFilter>,
    onEdit: () -> Unit,
    onUse: (CleanupFilters?) -> Unit,
    onDelete: (SavedCleanupFilter) -> Unit
) {
    val haptic = rememberJukeHaptics()
    val active = (saved + presets).firstOrNull { it.filters == filters }
    @Composable
    fun Chip(label: String, selected: Boolean, trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit) = GlassFilterChip(
        selected = selected,
        onClick = {
            haptic.click()
            onClick()
        },
        label = { Text(label, maxLines = 1) },
        modifier = Modifier.heightIn(min = 48.dp),
        trailingIcon = trailing
    )
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val custom = filters != null && active == null
        Chip(if (custom) "Custom filters" else "Filters", custom, { Icon(JukeIcons.Equalizer, null, Modifier.size(18.dp)) }, onEdit)
        saved.forEach { filter ->
            val on = active == filter
            Chip(filter.name, on, if (!on) null else {
                {
                    Icon(
                        JukeIcons.Close, "Remove filter ${filter.name}",
                        Modifier.size(18.dp)
                    )
                }
            }) { if (on) onDelete(filter) else onUse(filter.filters) }
        }
        Chip("Suggested", filters == null) { onUse(null) }
        presets.forEach { preset -> Chip(preset.name, active == preset) { onUse(preset.filters) } }
    }
}

private fun songs(count: Int) = if (count == 1) "1 song" else "$count songs"

@Composable
private fun GroupHeader(title: String, detail: String, allSelected: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) { heading() }) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TextButton(
            onToggle,
            Modifier.heightIn(min = 48.dp).semantics { contentDescription = "${if (allSelected) "Deselect" else "Select"} group: $title" }
        ) { Text(if (allSelected) "Deselect" else "Select") }
    }
}

/** Floating bar above the mini player: what is pending, and the one thing to do about it. */
@Composable
private fun ActionBar(
    title: String,
    detail: String?,
    action: String,
    danger: Boolean = false,
    enabled: Boolean = true,
    onAction: () -> Unit
) {
    GlassCard(Modifier.fillMaxWidth()) {
        Row(
            Modifier.heightIn(min = 64.dp).padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }) {
                Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onAction, Modifier.heightIn(min = 48.dp), enabled = enabled) {
                Text(
                    action,
                    fontWeight = FontWeight.SemiBold,
                    color = if (danger && enabled) MaterialTheme.colorScheme.error else Color.Unspecified
                )
            }
        }
    }
}

@Composable
private fun PurgeTrackItem(song: CleanupSong, facts: String?, isSelected: Boolean, onToggle: (Boolean) -> Unit) {
    val track = song.track
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (isSelected) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f) else Color.Transparent)
            .toggleable(value = isSelected, role = Role.Checkbox, onValueChange = onToggle)
            .heightIn(min = 72.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center
        ) {
            if (track.thumbnailUri != null) {
                AsyncImage(track.thumbnailUri, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
            } else {
                Icon(JukeIcons.MusicNote, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                track.title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            listOfNotNull(track.artist, playSummary(song), facts).forEach {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
        }
        Checkbox(
            checked = isSelected,
            onCheckedChange = null,
            colors = CheckboxDefaults.colors(uncheckedColor = MaterialTheme.colorScheme.onSurfaceVariant)
        )
    }
}

fun formatFileSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val exp = (ln(bytes.toDouble()) / ln(1024.0)).toInt()
    val pre = listOf("K", "M", "G", "T", "P", "E")[exp - 1]
    return String.format(Locale.US, "%.1f %sB", bytes / 1024.0.pow(exp.toDouble()), pre)
}
