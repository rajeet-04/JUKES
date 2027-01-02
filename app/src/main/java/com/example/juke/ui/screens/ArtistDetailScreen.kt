package com.example.juke.ui.screens

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.TextButton
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.example.juke.utils.FollowedArtists
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.example.juke.models.SpotifyAlbum
import com.example.juke.models.SpotifyImage
import com.example.juke.models.SpotifyTrack
import com.example.juke.ui.components.FlatTrackRow
import com.example.juke.ui.components.GlassTopAppBar
import com.example.juke.ui.components.MediaDetailSkeleton
import com.example.juke.ui.components.SwipeToAddNextContainer
import com.example.juke.ui.components.artistReleases
import com.example.juke.ui.icons.ExtendedMaterialIcons
import com.example.juke.ui.icons.JukeIcons
import com.example.juke.utils.BlacklistManager
import com.example.juke.viewmodels.MusicViewModel
import com.example.juke.viewmodels.SearchViewModel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@Composable
fun ArtistDetailScreen(
    searchViewModel: SearchViewModel = viewModel(),
    musicViewModel: MusicViewModel = viewModel(),
    onNavigateBack: () -> Unit,
    onNavigateToAlbum: (SpotifyAlbum) -> Unit = {},
    bottomPadding: Dp = 0.dp
) {
    val uiState by searchViewModel.artistDetailState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    val artist = uiState.artist


    val barActions: @Composable RowScope.() -> Unit = {
                    if (artist != null) {
                        com.example.juke.ui.components.ShareButton("artist", artist.id)
                        val isBlacklisted = remember(artist.name) {
                            BlacklistManager.containsBlacklistedArtist(context, artist.name)
                        }
                        var blacklisted by remember(artist.name) { mutableStateOf(isBlacklisted) }
                        IconButton(onClick = {
                            if (blacklisted) {
                                BlacklistManager.removeArtist(context, artist.name)
                                Toast.makeText(context, "${artist.name} unblocked", Toast.LENGTH_SHORT).show()
                            } else {
                                BlacklistManager.addArtist(context, artist.name)
                                Toast.makeText(context, "${artist.name} blocked", Toast.LENGTH_SHORT).show()
                            }
                            blacklisted = !blacklisted
                        }) {
                            Icon(
                                imageVector = if (blacklisted)
                                    ExtendedMaterialIcons.BlockFilled
                                else
                                    ExtendedMaterialIcons.BlockOutlined,
                                contentDescription = if (blacklisted) "Unblock Artist" else "Block Artist",
                                tint = if (blacklisted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
    }
    val bar: @Composable (String) -> Unit = { title ->
        GlassTopAppBar(
            title = { Text(title) },
            navigationIcon = { IconButton(onClick = onNavigateBack) { Icon(JukeIcons.Back, "Back") } },
            actions = barActions
        )
    }
    // Over the photo: no bar, just a round back button and a capsule of actions on a dark scrim.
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
        topBar = { if (uiState.isLoading || artist == null) bar("Artist") },
        containerColor = androidx.compose.ui.graphics.Color.Transparent
    ) { paddingValues ->
        if (uiState.isLoading || artist == null) {
            MediaDetailSkeleton(
                modifier = Modifier.padding(paddingValues),
                contentPadding = PaddingValues(
                    start = 20.dp,
                    top = 16.dp,
                    end = 20.dp,
                    bottom = 16.dp + bottomPadding
                )
            )
        } else {
            val artistPhoto = bestImageUrl(artist.images) ?: artist.images.firstOrNull()?.url
            // The artist's own picture, as Spotify shows it (even when it is plain black).
            val heroUrl = artistPhoto
            val followedIds by remember { FollowedArtists.ids(context) }.collectAsStateWithLifecycle()
            val following = artist.id != null && artist.id in followedIds
            var showAllTracks by remember(artist.id) { mutableStateOf(false) }
            val listState = androidx.compose.foundation.lazy.rememberLazyListState()
            // The big name travels up with the page, shrinks and settles in the header: one text, not two.
            val density = androidx.compose.ui.platform.LocalDensity.current
            val statusTop = WindowInsets.statusBars.getTop(density).toFloat()
            val pinX = with(density) { 76.dp.toPx() }
            val pinCenterY = statusTop + with(density) { 36.dp.toPx() }
            val finalScale = 0.46f
            var nameX by remember(artist.id) { mutableStateOf(0f) }
            var nameY by remember(artist.id) { mutableStateOf(0f) }
            var nameW by remember(artist.id) { mutableStateOf(0) }
            var nameH by remember(artist.id) { mutableStateOf(0) }
            val nameReady = nameY > 0f && nameW > 0
            // 0 = name sits in the photo, 1 = name is the header title.
            fun collapse(): Float {
                if (!(nameY > 0f && nameW > 0)) return 0f
                val scrolledPx = if (listState.firstVisibleItemIndex > 0) Float.MAX_VALUE else listState.firstVisibleItemScrollOffset.toFloat()
                val pinTop = pinCenterY - nameH * finalScale / 2f
                val span = (nameY - pinTop).coerceAtLeast(1f)
                return (scrolledPx / span).coerceIn(0f, 1f)
            }
            val scrolled by remember { derivedStateOf { collapse() > 0.88f } }
            Box(Modifier.fillMaxSize()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 0.dp, bottom = 16.dp + bottomPadding),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                // Hero: the artist's picture (or their top track's cover when Spotify has none),
                // the name set on it, left-aligned.
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(0.95f)
                    ) {
                        // Wrap: a blurred, enlarged copy fills the card; the sharp picture sits on it
                        // with its left and right edges faded into the blur.
                        AsyncImage(
                            model = heroUrl ?: "",
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize().blur(36.dp),
                            contentScale = ContentScale.Crop
                        )
                        AsyncImage(
                            model = heroUrl ?: "",
                            contentDescription = artist.name,
                            modifier = Modifier.fillMaxSize(),
                            alignment = Alignment.TopCenter,
                            contentScale = ContentScale.Crop
                        )
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        0.45f to Color.Transparent,
                                        1f to MaterialTheme.colorScheme.background
                                    )
                                )
                        )
                        Row(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(start = 20.dp, end = 16.dp, bottom = 18.dp),
                            verticalAlignment = Alignment.Bottom
                        ) {
                            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = artist.name,
                                style = MaterialTheme.typography.displaySmall,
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
                            val meta = listOfNotNull(
                                artist.followers?.let { "${formatNumber(it.total)} followers" },
                                artist.genres.take(2).takeIf { it.isNotEmpty() }?.joinToString(" • ")
                            ).joinToString("  ·  ")
                            if (meta.isNotEmpty()) {
                                Text(
                                    text = meta,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color.White.copy(alpha = 0.78f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            }
                        val onFollow = {
                            artist.id?.let { id ->
                                val now = FollowedArtists.toggle(context, id)
                                Toast.makeText(
                                    context,
                                    if (now) "Following ${artist.name}. New releases will show on Home." else "Unfollowed ${artist.name}",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                            Unit
                        }
                        if (following) {
                            FilledTonalButton(onClick = onFollow, contentPadding = PaddingValues(horizontal = 20.dp)) {
                                Icon(Icons.Filled.Check, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Following")
                            }
                        } else {
                            Button(onClick = onFollow, contentPadding = PaddingValues(horizontal = 20.dp)) {
                                Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Follow")
                            }
                        }
                        }
                    }
                }

                // Top Tracks Section
                if (uiState.topTracks.isNotEmpty()) {
                    item {
                        val top = uiState.topTracks.take(10)
                        val from by musicViewModel.playingFrom.collectAsStateWithLifecycle()
                        val playing by remember(musicViewModel) { musicViewModel.uiState.map { it.isPlaying }.distinctUntilChanged() }
                            .collectAsStateWithLifecycle(initialValue = false)
                        com.example.juke.ui.components.PlayShuffleRow(
                            modifier = Modifier.padding(horizontal = 20.dp),
                            title = "Top Tracks",
                            onShuffle = { musicViewModel.setQueueFromSpotifyTracks(top.shuffled(), 0, from = topContext(artist, top)) },
                            onPlay = {
                                musicViewModel.playList(com.example.juke.viewmodels.PlayContext.Kind.ARTIST, artist.id.orEmpty()) {
                                    musicViewModel.setQueueFromSpotifyTracks(top, 0, from = topContext(artist, top))
                                }
                            },
                            playing = playing && from?.isList(com.example.juke.viewmodels.PlayContext.Kind.ARTIST, artist.id.orEmpty()) == true
                        )
                    }

                    // Five rows first, like the lists Spotify and YouTube Music open with.
                    val topTracksSubset = uiState.topTracks.take(10)
                    val shown = if (showAllTracks) topTracksSubset else topTracksSubset.take(5)
                    items(shown) { track ->
                        Box(Modifier.padding(horizontal = 20.dp)) {
                            SwipeToAddNextContainer(
                                onAddNext = {
                                    scope.launch {
                                        musicViewModel.queueSpotifyTrackNext(track)
                                    }
                                }
                            ) {
                                TrackItem(
                                    track = track,
                                    musicViewModel = musicViewModel,
                                    onClick = {
                                        scope.launch {
                                            // Queue this track and all tracks below it
                                            musicViewModel.setQueueFromSpotifyTracks(
                                                topTracksSubset,
                                                topTracksSubset.indexOf(track),
                                                from = topContext(artist, topTracksSubset)
                                            )
                                        }
                                    }
                                )
                            }
                        }
                    }
                    if (topTracksSubset.size > 5) {
                        item {
                            TextButton(
                                onClick = { showAllTracks = !showAllTracks },
                                modifier = Modifier.padding(horizontal = 12.dp)
                            ) { Text(if (showAllTracks) "Show less" else "Show more") }
                        }
                    }
                }

                // Discography: newest release, then albums and singles lanes
                artistReleases(uiState.albums, gutter = 20.dp, onOpen = onNavigateToAlbum)
            }
            Box(Modifier.align(Alignment.TopCenter)) { if (scrolled) bar("") else floatingBar() }
            if (nameReady) {
                Text(
                    text = artist.name,
                    style = MaterialTheme.typography.displaySmall,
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
                            // follows the page up until it reaches the header, then settles there
                            translationY = maxOf(nameY - listScroll(listState), pinTop).let { if (t >= 1f) pinTop else it }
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
        imageUrl = bestImageUrl(track.album.images) ?: track.album.images.lastOrNull()?.url,
        title = track.name,
        subtitle = "${track.artists.joinToString(", ") { it.name }} · ${track.album.name}",
        duration = formatDuration(track.durationMs),
        downloadProgress = com.example.juke.ui.components.rememberDownloadProgress(track.name, track.artists.joinToString(", ") { it.name }),
        onClick = onClick
    )
}


private fun listScroll(state: androidx.compose.foundation.lazy.LazyListState): Float =
    if (state.firstVisibleItemIndex > 0) 1_000_000f else state.firstVisibleItemScrollOffset.toFloat()

private fun formatNumber(num: Int): String {
    return when {
        num >= 1_000_000 -> "${num / 1_000_000}M"
        num >= 1_000 -> "${num / 1_000}K"
        else -> num.toString()
    }
}

private fun formatDuration(durationMs: Int): String {
    val totalSeconds = durationMs / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%d:%02d".format(minutes, seconds)
}

// Helper to pick best available image (prefer 640x640)
private fun bestImageUrl(images: List<SpotifyImage>?): String? {
    if (images.isNullOrEmpty()) return null
    images.find { (it.height == 640 || it.width == 640) }?.let { return it.url }
    return images.maxByOrNull { (it.height ?: 0) * (it.width ?: 0) }?.url
}

/** An artist's top tracks as a list the player can name and reopen. */
private fun topContext(artist: com.example.juke.models.SpotifyArtist, tracks: List<SpotifyTrack>) =
    com.example.juke.viewmodels.PlayContext(
        com.example.juke.viewmodels.PlayContext.Kind.ARTIST, artist.id.orEmpty(), artist.name,
        keys = tracks.mapNotNullTo(HashSet()) { it.id }
    )
