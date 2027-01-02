package com.example.juke.ui.screens

import com.example.juke.ui.icons.JukeIcons

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import com.example.juke.models.findOfflineTrack
import com.example.juke.ui.components.rememberDownloadProgress
import com.example.juke.viewmodels.DownloadStatus
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.example.juke.ui.components.MenuAction
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.example.juke.models.SpotifyAlbum
import com.example.juke.models.SpotifySimplifiedTrack
import com.example.juke.ui.components.FlatTrackRow
import com.example.juke.ui.components.GlassTopAppBar
import com.example.juke.ui.components.MediaDetailSkeleton
import com.example.juke.ui.components.SwipeToAddNextContainer
import com.example.juke.viewmodels.AlbumDetailViewModel
import com.example.juke.viewmodels.MusicViewModel
import kotlinx.coroutines.launch

@Composable
fun AlbumDetailScreen(
    albumDetailViewModel: AlbumDetailViewModel = viewModel(),
    musicViewModel: MusicViewModel = viewModel(),
    onNavigateBack: () -> Unit,
    bottomPadding: Dp = 0.dp
) {
    val uiState by albumDetailViewModel.uiState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val album = uiState.album
    val offlineTracks by musicViewModel.offlineTracks.collectAsStateWithLifecycle()
    val downloads by musicViewModel.uiState.collectAsStateWithLifecycle()
    val savedAlbums by musicViewModel.offlineAlbums.albums.collectAsStateWithLifecycle()
    val savedCount = uiState.tracks.count { it.findOfflineTrack(offlineTracks) != null }
    val allSaved = uiState.tracks.isNotEmpty() && savedCount == uiState.tracks.size
    val isSaving = album != null && (downloads.downloadQueue + listOfNotNull(downloads.currentDownload))
        .any { it.song.albumSpotifyId == album.id && it.status in listOf(DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING) }
    val wasRequested = savedAlbums.any { it.album.id == album?.id }
    val context = androidx.compose.ui.platform.LocalContext.current
    var showAlbumMenu by remember { mutableStateOf(false) }

    // Same actions as a playlist. Playing works for any track (streamed if not saved); queueing
    // only places songs already on the device, so it says when it had to leave some out.
    // Lets the player say "Playing from <album>" and open it again.
    fun context() = album?.let { a ->
        com.example.juke.viewmodels.PlayContext(
            com.example.juke.viewmodels.PlayContext.Kind.ALBUM, a.id.orEmpty(), a.name,
            keys = uiState.tracks.mapNotNullTo(HashSet()) { it.id } +
                uiState.tracks.mapNotNull { it.findOfflineTrack(offlineTracks)?.uuid }
        )
    }
    fun playAlbum(shuffle: Boolean) {
        val tracks = if (shuffle) uiState.tracks.shuffled() else uiState.tracks
        if (album == null || tracks.isEmpty()) return
        val locals = tracks.mapNotNull { it.findOfflineTrack(offlineTracks) }
        if (locals.size == tracks.size) musicViewModel.setQueue(locals, from = context())
        else musicViewModel.setQueueFromSimplifiedTracks(tracks, album, 0, from = context())
    }
    fun queueAlbum(next: Boolean) {
        val locals = uiState.tracks.mapNotNull { it.findOfflineTrack(offlineTracks) }
        if (locals.isEmpty()) {
            android.widget.Toast.makeText(context, "Save the album offline to queue it", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val skipped = uiState.tracks.size - locals.size
        musicViewModel.addAlbumTracks(locals, next) { ok ->
            val what = if (next) "will play next" else "added to queue end"
            android.widget.Toast.makeText(
                context,
                if (!ok) "Couldn’t queue the album"
                else "${locals.size} ${if (locals.size == 1) "song" else "songs"} $what" + if (skipped > 0) " ($skipped not saved offline were skipped)" else "",
                android.widget.Toast.LENGTH_SHORT
            ).show()
        }
    }


    val barActions: @Composable RowScope.() -> Unit = {
        com.example.juke.ui.components.ShareButton("album", album?.id)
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
        topBar = { if (uiState.isLoading || album == null) bar(album?.name ?: "Album") },
        containerColor = Color.Transparent
    ) { paddingValues ->
        if (uiState.isLoading || (album == null && uiState.error == null)) {
            MediaDetailSkeleton(
                modifier = Modifier.padding(paddingValues),
                contentPadding = PaddingValues(start = 20.dp, top = 16.dp, end = 20.dp, bottom = 16.dp + bottomPadding)
            )
        } else if (album == null) {
            Column(Modifier.padding(paddingValues).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(uiState.error ?: "Unable to load album", color = MaterialTheme.colorScheme.error)
            }
        } else {
            val listState = androidx.compose.foundation.lazy.rememberLazyListState()
            // Same move as the artist page: the title shrinks up into the glass header.
            val density = androidx.compose.ui.platform.LocalDensity.current
            val statusTop = WindowInsets.statusBars.getTop(density).toFloat()
            val pinX = with(density) { 76.dp.toPx() }
            val pinCenterY = statusTop + with(density) { 36.dp.toPx() }
            val finalScale = 0.55f
            var nameX by remember(album.id) { mutableStateOf(0f) }
            var nameY by remember(album.id) { mutableStateOf(0f) }
            var nameW by remember(album.id) { mutableStateOf(0) }
            var nameH by remember(album.id) { mutableStateOf(0) }
            val nameReady = nameY > 0f && nameW > 0
            fun collapse(): Float {
                if (!(nameY > 0f && nameW > 0)) return 0f
                val scrolledPx = if (listState.firstVisibleItemIndex > 0) Float.MAX_VALUE else listState.firstVisibleItemScrollOffset.toFloat()
                val pinTop = pinCenterY - nameH * finalScale / 2f
                val span = (nameY - pinTop).coerceAtLeast(1f)
                return (scrolledPx / span).coerceIn(0f, 1f)
            }
            val scrolled by remember { derivedStateOf { collapse() > 0.88f } }
            val artistLine = album.artists.joinToString(", ") { it.name }
            val trackCount = if (uiState.tracks.isNotEmpty()) uiState.tracks.size else album.totalTracks ?: 0
            val meta = listOfNotNull(
                album.albumType?.replaceFirstChar { it.titlecase(java.util.Locale.getDefault()) },
                album.releaseDate?.take(4)?.takeIf { it.isNotBlank() },
                "$trackCount ${if (trackCount == 1) "track" else "tracks"}"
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
                                model = album.images.firstOrNull()?.url ?: "",
                                contentDescription = album.name,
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
                                    text = album.name,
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
                                    artistLine,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = Color.White.copy(alpha = 0.9f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 2.dp)
                                )
                                Text(
                                    meta,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White.copy(alpha = 0.7f),
                                    modifier = Modifier.padding(top = 2.dp)
                                )
                            }
                        }
                    }

                    item {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            uiState.error?.let { error ->
                                Text(error, color = MaterialTheme.colorScheme.error)
                                Button(onClick = { albumDetailViewModel.loadAlbumDetails(album) }) { Text("Retry loading tracks") }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                // Once this album is playing, the button pauses and resumes it.
                                val from by musicViewModel.playingFrom.collectAsStateWithLifecycle()
                                val thisAlbum = from?.isList(com.example.juke.viewmodels.PlayContext.Kind.ALBUM, album.id) == true
                                val pause = thisAlbum && downloads.isPlaying
                                Button(
                                    onClick = { if (thisAlbum) musicViewModel.togglePlayPause() else playAlbum(false) },
                                    enabled = uiState.tracks.isNotEmpty(),
                                    modifier = Modifier.weight(1f).height(48.dp)
                                ) {
                                    Icon(if (pause) JukeIcons.Pause else JukeIcons.Play, null, Modifier.size(20.dp))
                                    Text(if (pause) "Pause" else if (thisAlbum) "Resume" else "Play", Modifier.padding(start = 8.dp))
                                }
                                FilledTonalIconButton(onClick = { playAlbum(true) }, enabled = uiState.tracks.isNotEmpty(), modifier = Modifier.size(48.dp)) {
                                    Icon(JukeIcons.Shuffle, "Shuffle")
                                }
                                // Save offline: one compact control that shows its own state.
                                val saveDone = allSaved && wasRequested
                                FilledTonalIconButton(
                                    onClick = { musicViewModel.saveAlbumOffline(album, uiState.tracks) },
                                    enabled = uiState.tracks.isNotEmpty() && !saveDone && !isSaving,
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    if (isSaving) CircularProgressIndicator(
                                        progress = { savedCount.toFloat() / uiState.tracks.size.coerceAtLeast(1) },
                                        modifier = Modifier.size(22.dp), strokeWidth = 2.dp
                                    ) else Icon(
                                        if (allSaved) JukeIcons.Check else JukeIcons.Download,
                                        if (saveDone) "Saved offline" else if (wasRequested) "Retry missing tracks" else "Save offline",
                                        tint = if (allSaved) MaterialTheme.colorScheme.primary else LocalContentColor.current
                                    )
                                }
                                Box {
                                    IconButton(onClick = { showAlbumMenu = true }, enabled = uiState.tracks.isNotEmpty()) {
                                        Icon(JukeIcons.More, "Album options")
                                    }
                                    androidx.compose.material3.DropdownMenu(expanded = showAlbumMenu, onDismissRequest = { showAlbumMenu = false }) {
                                        androidx.compose.material3.DropdownMenuItem(text = { Text("Play next") }, onClick = { showAlbumMenu = false; queueAlbum(true) })
                                        androidx.compose.material3.DropdownMenuItem(text = { Text("Add to queue") }, onClick = { showAlbumMenu = false; queueAlbum(false) })
                                    }
                                }
                            }
                            val n = uiState.tracks.size
                            val status = when {
                                allSaved && wasRequested -> "Saved offline"
                                isSaving -> "Saving offline: $savedCount of $n"
                                wasRequested || savedCount > 0 -> "$savedCount of $n ${if (n == 1) "track" else "tracks"} saved offline"
                                else -> null
                            }
                            if (status != null) Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }

                    itemsIndexed(uiState.tracks) { i, track ->
                        val addNext = {
                            scope.launch {
                                val local = track.findOfflineTrack(offlineTracks)
                                if (local != null) musicViewModel.addNext(local)
                                else musicViewModel.queueSimplifiedTrackNext(track, album)
                            }
                            Unit
                        }
                        Box(Modifier.padding(horizontal = 12.dp)) {
                            SwipeToAddNextContainer(onAddNext = addNext) {
                                TrackItem(
                                    track = track,
                                    album = album,
                                    number = track.trackNumber ?: (i + 1),
                                    onPlayNext = addNext,
                                    isOffline = track.findOfflineTrack(offlineTracks) != null,
                                    onDownload = { musicViewModel.addToDownloadQueue(com.example.juke.network.SpotifyApi.simplifiedTrackToSong(track, album)) },
                                    onClick = {
                                        scope.launch {
                                            if (track.findOfflineTrack(offlineTracks) != null) {
                                                musicViewModel.setQueue(uiState.tracks.drop(i)
                                                    .mapNotNull { it.findOfflineTrack(offlineTracks) }, from = context())
                                            } else {
                                                musicViewModel.setQueueFromSimplifiedTracks(uiState.tracks, album, i, from = context())
                                            }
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
                        text = album.name,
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
    track: SpotifySimplifiedTrack,
    album: SpotifyAlbum,
    isOffline: Boolean,
    onPlayNext: () -> Unit,
    onDownload: () -> Unit,
    number: Int,
    onClick: () -> Unit
) {
    FlatTrackRow(
        number = number,
        actions = listOf(MenuAction("Play", onClick), MenuAction("Play next", onPlayNext)) +
            listOfNotNull(if (!isOffline) MenuAction("Download", onDownload) else null) +
            com.example.juke.ui.components.shareAction("track", track.id) +
            com.example.juke.ui.components.mediaActions(album.id, track.artists.take(3).mapNotNull { a -> a.id?.let { a.name to it } }),
        imageUrl = album.images.lastOrNull()?.url,
        title = track.name,
        subtitle = track.artists.joinToString(", ") { it.name } + if (isOffline) " • Offline" else "",
        duration = formatDuration(track.durationMs),
        downloadProgress = rememberDownloadProgress(track.name, track.artists.joinToString(", ") { it.name }),
        onClick = onClick
    )
}

private fun formatDuration(durationMs: Int): String {
    val totalSeconds = durationMs / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%d:%02d".format(minutes, seconds)
}
