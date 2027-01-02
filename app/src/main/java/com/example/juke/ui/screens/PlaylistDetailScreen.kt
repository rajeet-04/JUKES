package com.example.juke.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.example.juke.models.SpotifyTrack
import com.example.juke.ui.components.FlatTrackRow
import com.example.juke.ui.components.GlassButton
import com.example.juke.ui.components.GlassTopAppBar
import com.example.juke.ui.components.MediaDetailSkeleton
import com.example.juke.ui.components.SwipeToAddNextContainer
import com.example.juke.ui.icons.JukeIcons
import com.example.juke.viewmodels.MusicViewModel
import com.example.juke.viewmodels.PlaylistDetailViewModel
import kotlinx.coroutines.launch

@Composable
fun PlaylistDetailScreen(
    playlistDetailViewModel: PlaylistDetailViewModel = viewModel(),
    musicViewModel: MusicViewModel = viewModel(),
    onNavigateBack: () -> Unit,
    bottomPadding: Dp = 0.dp
) {
    val uiState by playlistDetailViewModel.uiState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val playlist = uiState.playlist

    // This playlist "owns" playback when the loaded song is one of its tracks: Play then pauses/resumes instead of restarting.
    val musicState = musicViewModel.uiState.collectAsStateWithLifecycle()
    val trackIds = androidx.compose.runtime.remember(uiState.tracks) { uiState.tracks.mapNotNullTo(HashSet()) { it.id } }
    val isThisPlaylist by androidx.compose.runtime.remember(trackIds) {
        androidx.compose.runtime.derivedStateOf { musicState.value.currentTrack?.spotifyId?.let { it in trackIds } == true }
    }
    val isPlaying by androidx.compose.runtime.remember { androidx.compose.runtime.derivedStateOf { musicState.value.isPlaying } }
    // Lets the player say "Playing from <playlist>" and open it again.
    fun context() = playlist?.let {
        com.example.juke.viewmodels.PlayContext(
            com.example.juke.viewmodels.PlayContext.Kind.PLAYLIST, it.id, it.name,
            keys = trackIds, playlist = it
        )
    }

    val barActions: @Composable RowScope.() -> Unit = {
        com.example.juke.ui.components.ShareButton("playlist", playlist?.id)
    }
    val bar: @Composable (String) -> Unit = { title ->
        GlassTopAppBar(
            title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { IconButton(onClick = onNavigateBack) { Icon(JukeIcons.Back, "Back") } },
            actions = barActions
        )
    }
    // Over the cover: a round back button and a capsule of actions on a dark scrim.
    val floatingBar: @Composable () -> Unit = {
        val scrim = Color.Black.copy(alpha = 0.38f)
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides Color.White) {
            Row(
                modifier = Modifier.statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp).fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.clip(CircleShape).background(scrim)) {
                    IconButton(onClick = onNavigateBack) { Icon(JukeIcons.Back, "Back") }
                }
                Spacer(Modifier.weight(1f))
                Row(Modifier.clip(RoundedCornerShape(24.dp)).background(scrim), verticalAlignment = Alignment.CenterVertically, content = barActions)
            }
        }
    }

    Scaffold(
        topBar = { if (uiState.isLoading || playlist == null) bar(playlist?.name ?: "Playlist") },
        containerColor = Color.Transparent
    ) { paddingValues ->
        if (uiState.isLoading || playlist == null) {
            MediaDetailSkeleton(
                modifier = Modifier.padding(paddingValues),
                contentPadding = PaddingValues(start = 20.dp, top = 16.dp, end = 20.dp, bottom = 16.dp + bottomPadding)
            )
        } else {
            val listState = androidx.compose.foundation.lazy.rememberLazyListState()
            // Same move as the artist and album pages: the title shrinks up into the glass header.
            val density = androidx.compose.ui.platform.LocalDensity.current
            val statusTop = WindowInsets.statusBars.getTop(density).toFloat()
            val pinX = with(density) { 76.dp.toPx() }
            val pinCenterY = statusTop + with(density) { 36.dp.toPx() }
            val finalScale = 0.55f
            var nameX by remember(playlist.id) { mutableStateOf(0f) }
            var nameY by remember(playlist.id) { mutableStateOf(0f) }
            var nameW by remember(playlist.id) { mutableStateOf(0) }
            var nameH by remember(playlist.id) { mutableStateOf(0) }
            val nameReady = nameY > 0f && nameW > 0
            fun collapse(): Float {
                if (!(nameY > 0f && nameW > 0)) return 0f
                val scrolledPx = if (listState.firstVisibleItemIndex > 0) Float.MAX_VALUE else listState.firstVisibleItemScrollOffset.toFloat()
                val pinTop = pinCenterY - nameH * finalScale / 2f
                val span = (nameY - pinTop).coerceAtLeast(1f)
                return (scrolledPx / span).coerceIn(0f, 1f)
            }
            val scrolled by remember { derivedStateOf { collapse() > 0.88f } }
            val total = playlist.tracks?.total ?: uiState.tracks.size
            val meta = listOfNotNull(
                playlist.owner.displayName?.let { "By $it" },
                "$total ${if (total == 1) "track" else "tracks"}"
            ).joinToString("  ·  ")

            Box(Modifier.fillMaxSize()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 16.dp + bottomPadding),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    // Hero: the cover runs to the top of the screen, title set on it, left-aligned.
                    item {
                        Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
                            AsyncImage(
                                model = playlist.images.firstOrNull()?.url ?: "",
                                contentDescription = playlist.name,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop
                            )
                            Box(
                                Modifier.fillMaxSize().background(
                                    Brush.verticalGradient(
                                        0.4f to Color.Transparent,
                                        1f to MaterialTheme.colorScheme.background
                                    )
                                )
                            )
                            Column(
                                Modifier.align(Alignment.BottomStart).fillMaxWidth()
                                    .padding(start = 20.dp, end = 20.dp, bottom = 14.dp)
                            ) {
                                Text(
                                    text = playlist.name,
                                    style = MaterialTheme.typography.headlineLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .onGloballyPositioned {
                                            if (listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0) {
                                                val pos = it.positionInRoot()
                                                nameX = pos.x; nameY = pos.y; nameW = it.size.width; nameH = it.size.height
                                            }
                                        }
                                        .alpha(if (nameReady) 0f else 1f)
                                )
                                Text(
                                    meta,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White.copy(alpha = 0.75f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 4.dp)
                                )
                            }
                        }
                    }

                    item {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            playlist.description?.takeIf { it.isNotBlank() }?.let { desc ->
                                Text(
                                    desc,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                val has = uiState.tracks.isNotEmpty()
                                val pause = isThisPlaylist && isPlaying
                                Button(
                                    onClick = {
                                        if (isThisPlaylist) musicViewModel.togglePlayPause()
                                        else musicViewModel.setQueueFromSpotifyTracks(uiState.tracks, 0, from = context())
                                    },
                                    enabled = has,
                                    modifier = Modifier.weight(1f).height(48.dp)
                                ) {
                                    Icon(if (pause) JukeIcons.Pause else JukeIcons.Play, null, Modifier.size(20.dp))
                                    Text(if (pause) "Pause" else if (isThisPlaylist) "Resume" else "Play", Modifier.padding(start = 8.dp))
                                }
                                FilledTonalIconButton(
                                    onClick = { musicViewModel.setQueueFromSpotifyTracks(uiState.tracks.shuffled(), 0, from = context()) },
                                    enabled = has, modifier = Modifier.size(48.dp)
                                ) { Icon(JukeIcons.Shuffle, "Shuffle") }
                                FilledTonalIconButton(
                                    onClick = { playlistDetailViewModel.importPlaylistOffline() },
                                    enabled = has && !uiState.isImportingPlaylist,
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    if (uiState.isImportingPlaylist) CircularProgressIndicator(
                                        progress = {
                                            if (uiState.importTotal > 0) uiState.importProgress.toFloat() / uiState.importTotal else 0f
                                        },
                                        modifier = Modifier.size(22.dp), strokeWidth = 2.dp
                                    ) else Icon(JukeIcons.Download, "Save playlist offline")
                                }
                            }
                            if (uiState.isImportingPlaylist) Text(
                                "Saving offline: ${uiState.importProgress} of ${uiState.importTotal}. Keeps going if you close the app.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    items(uiState.tracks) { track ->
                        Box(Modifier.padding(horizontal = 12.dp)) {
                            SwipeToAddNextContainer(
                                onAddNext = { scope.launch { musicViewModel.queueSpotifyTrackNext(track) } }
                            ) {
                                TrackItem(
                                    track = track,
                                    musicViewModel = musicViewModel,
                                    onClick = {
                                        scope.launch {
                                            // Queue this track and all tracks below it from the playlist
                                            musicViewModel.setQueueFromSpotifyTracks(
                                                uiState.tracks, uiState.tracks.indexOf(track), from = context()
                                            )
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
                Box(Modifier.align(Alignment.TopCenter)) { if (scrolled) bar("") else floatingBar() }
                if (nameReady) {
                    Text(
                        text = playlist.name,
                        style = MaterialTheme.typography.headlineLarge,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .width(with(density) { nameW.toDp() })
                            .graphicsLayer {
                                val t = collapse()
                                val sc = 1f + (finalScale - 1f) * t
                                val pinTop = pinCenterY - nameH * finalScale / 2f
                                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
                                scaleX = sc; scaleY = sc
                                translationX = nameX + (pinX - nameX) * t
                                val scroll = if (listState.firstVisibleItemIndex > 0) 1_000_000f else listState.firstVisibleItemScrollOffset.toFloat()
                                translationY = maxOf(nameY - scroll, pinTop).let { if (t >= 1f) pinTop else it }
                            }
                    )
                }
            }
        }
    }
}

@Composable
private fun TrackItem(
    track: SpotifyTrack,
    musicViewModel: MusicViewModel,
    onClick: () -> Unit
) {
    FlatTrackRow(
        actions = com.example.juke.ui.components.spotifyTrackActions(track, musicViewModel, play = onClick),
        imageUrl = track.album.images.lastOrNull()?.url,
        title = track.name,
        subtitle = "${track.artists.joinToString(", ") { it.name }} · ${track.album.name}",
        duration = formatDuration(track.durationMs),
        downloadProgress = com.example.juke.ui.components.rememberDownloadProgress(track.name, track.artists.joinToString(", ") { it.name }),
        onClick = onClick
    )
}

private fun formatDuration(durationMs: Int): String {
    val totalSeconds = durationMs / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%d:%02d".format(minutes, seconds)
}
