package com.example.juke.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.juke.cleanup.CleanupFilters
import com.example.juke.cleanup.CleanupSong
import com.example.juke.cleanup.CleanupSort
import com.example.juke.cleanup.SavedCleanupFilter
import com.example.juke.cleanup.Show
import com.example.juke.cleanup.matching
import com.example.juke.ui.components.GlassAlertDialog
import com.example.juke.ui.components.GlassModalBottomSheet
import com.example.juke.ui.components.GlassPillButton
import com.example.juke.ui.components.LabelledSlider
import com.example.juke.ui.components.SettingsChipRow
import com.example.juke.ui.components.SettingsSwitchRow
import com.example.juke.utils.rememberJukeHaptics

private val playStops = listOf(0, 1, 2, 3, 4, 5, 10, 20, 50, null)
private val artistPlayStops = listOf(0, 1, 2, 5, 10, 20, 50, 100, null)
private val dayStops = listOf(0, 7, 14, 30, 60, 90, 180, 365)

private fun playsLabel(plays: Int?) = when (plays) {
    null -> "Any number"
    0 -> "No plays"
    1 -> "Once"
    else -> "$plays times"
}

private fun daysLabel(days: Int) = when (days) {
    0 -> "Any time"
    365 -> "1 year"
    else -> "$days days"
}

/** Edits a copy of the filters, counting matches live. Nothing changes until "Show songs". */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CleanupFilterSheet(
    initial: CleanupFilters,
    songs: List<CleanupSong>,
    saved: List<SavedCleanupFilter>,
    onSave: (SavedCleanupFilter) -> Unit,
    onApply: (CleanupFilters) -> Unit,
    onDismiss: () -> Unit
) {
    var draft by remember { mutableStateOf(initial) }
    var naming by remember { mutableStateOf(false) }
    val matches = remember(draft, songs) { songs.matching(draft) }

    GlassModalBottomSheet(onDismiss, Modifier.statusBarsPadding(), sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "Filters",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f).semantics { heading() }
            )
            TextButton({ draft = CleanupFilters() }, enabled = draft != CleanupFilters()) { Text("Reset") }
            TextButton({ naming = true }) { Text("Save") }
        }
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            FilterSection("Song") {
                StopSlider("Played at most", playStops, draft.maxPlays, ::playsLabel) { draft = draft.copy(maxPlays = it) }
                StopSlider("Not played for", dayStops, draft.idleDays, ::daysLabel) { draft = draft.copy(idleDays = it) }
                StopSlider("Saved for at least", dayStops, draft.savedDays, ::daysLabel) { draft = draft.copy(savedDays = it) }
            }
            FilterSection("Artist") {
                // Totals over all of the artist's songs, not this one song.
                StopSlider("Artist played at most", artistPlayStops, draft.artistMaxPlays, ::playsLabel) { draft = draft.copy(artistMaxPlays = it) }
                StopSlider("Artist not played for", dayStops, draft.artistIdleDays, ::daysLabel) { draft = draft.copy(artistIdleDays = it) }
                ShowChips("Artists you follow", draft.followedArtists) { draft = draft.copy(followedArtists = it) }
            }
            FilterSection("Album") {
                StopSlider("Album played at most", artistPlayStops, draft.albumMaxPlays, ::playsLabel) { draft = draft.copy(albumMaxPlays = it) }
                StopSlider("Album not played for", dayStops, draft.albumIdleDays, ::daysLabel) { draft = draft.copy(albumIdleDays = it) }
            }
            FilterSection("Likes, playlists and skips") {
                ShowChips("Liked songs", draft.liked) { draft = draft.copy(liked = it) }
                ShowChips("Songs in playlists", draft.inPlaylists) { draft = draft.copy(inPlaylists = it) }
            }
            val haptic = rememberJukeHaptics()
            Column(Modifier.padding(horizontal = 8.dp)) {
                SettingsSwitchRow("Only songs you often skip", "Skipped early more than played lately", draft.onlySkipped) {
                    haptic.toggle()
                    draft = draft.copy(onlySkipped = it)
                }
            }
            FilterSection("Order") {
                SettingsChipRow(
                    "Show first",
                    listOf(
                        CleanupSort.LEAST_PLAYED to "Least played", CleanupSort.LONGEST_UNPLAYED to "Longest unplayed",
                        CleanupSort.LARGEST to "Largest", CleanupSort.ARTIST to "By artist"
                    ),
                    draft.sort
                ) { draft = draft.copy(sort = it) }
            }
        }
        GlassPillButton(
            when (matches.size) {
                0 -> "No songs match"
                1 -> "Show 1 song, ${formatFileSize(matches.sumOf { it.sizeBytes })}"
                else -> "Show ${matches.size} songs, ${formatFileSize(matches.sumOf { it.sizeBytes })}"
            },
            onClick = { onApply(draft) },
            enabled = matches.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp).navigationBarsPadding()
        )
    }

    if (naming) {
        var name by remember { mutableStateOf("") }
        val clean = name.trim()
        val replaces = saved.any { it.name.equals(clean, ignoreCase = true) }
        GlassAlertDialog(
            onDismissRequest = { naming = false },
            title = { Text("Save filter") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it.take(24) }, label = { Text("Name") }, singleLine = true)
                    if (replaces) Text("This replaces your saved filter with the same name.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton({
                    naming = false
                    onSave(SavedCleanupFilter(clean, draft))
                }, enabled = clean.isNotEmpty()) { Text(if (replaces) "Replace" else "Save") }
            },
            dismissButton = { TextButton({ naming = false }) { Text("Cancel", color = MaterialTheme.colorScheme.onSurface) } }
        )
    }
}

@Composable
private fun FilterSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
        content()
    }
}

@Composable
private fun <T> StopSlider(label: String, stops: List<T>, value: T, text: (T) -> String, onValue: (T) -> Unit) {
    val haptic = rememberJukeHaptics()
    val index = stops.indexOf(value).coerceAtLeast(0)
    LabelledSlider(label, text(value), index, 0..stops.lastIndex, steps = stops.size - 2) {
        if (it != index) {
            haptic.tick()
            onValue(stops[it])
        }
    }
}

@Composable
private fun ShowChips(label: String, value: Show, onValue: (Show) -> Unit) =
    SettingsChipRow(label, listOf(Show.HIDE to "Hide", Show.INCLUDE to "Include", Show.ONLY to "Only these"), value, onValue)
