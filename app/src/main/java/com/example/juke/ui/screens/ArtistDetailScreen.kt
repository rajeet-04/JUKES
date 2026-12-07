package com.example.juke.ui.screens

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
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.outlined.Block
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


    Scaffold(
        topBar = {
            GlassTopAppBar(
                title = { Text(artist?.name ?: "Artist") },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(JukeIcons.Back, "Back")
                    }
                },
                actions = {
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
                                    Icons.Filled.Block
                                else
                                    Icons.Outlined.Block,
                                contentDescription = if (blacklisted) "Unblock Artist" else "Block Artist",
                                tint = if (blacklisted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            )
        },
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
            val coverFallback = uiState.topTracks.firstNotNullOfOrNull { t -> bestImageUrl(t.album.images) }
            // Spotify sends a near-black picture for artists without one: use a top track's cover then.
            var photoIsBlank by remember(artistPhoto) { mutableStateOf(false) }
            val heroUrl = if (artistPhoto == null || photoIsBlank) coverFallback ?: artistPhoto else artistPhoto
            val followedIds by remember { FollowedArtists.ids(context) }.collectAsStateWithLifecycle()
            val following = artist.id != null && artist.id in followedIds
            var showAllTracks by remember(artist.id) { mutableStateOf(false) }
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
                contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp + bottomPadding),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                // Hero: the artist's picture (or their top track's cover when Spotify has none),
                // the name set on it, left-aligned.
                item {
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 12.dp)
                            .fillMaxWidth()
                            .aspectRatio(1.3f)
                            .clip(RoundedCornerShape(28.dp))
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
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
                                .drawWithContent {
                                    drawContent()
                                    drawRect(
                                        Brush.horizontalGradient(
                                            0f to Color.Transparent, 0.22f to Color.Black,
                                            0.78f to Color.Black, 1f to Color.Transparent
                                        ),
                                        blendMode = androidx.compose.ui.graphics.BlendMode.DstIn
                                    )
                                },
                            contentScale = ContentScale.Fit,
                            onSuccess = { result ->
                                if (heroUrl == artistPhoto) photoIsBlank = isNearBlack(result.result.drawable)
                            }
                        )
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        0.35f to Color.Transparent,
                                        1f to Color.Black.copy(alpha = 0.82f)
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
                                overflow = TextOverflow.Ellipsis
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
        onClick = onClick
    )
}


/** True when the picture is close to black all over (Spotify's stand-in for a missing artist photo). */
private fun isNearBlack(drawable: android.graphics.drawable.Drawable): Boolean {
    // Coil hands out hardware bitmaps, which getPixel() rejects: copy to a software one first.
    val bitmap = (drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap ?: return false
    val small = runCatching {
        android.graphics.Bitmap.createScaledBitmap(
            bitmap.copy(android.graphics.Bitmap.Config.ARGB_8888, false), 8, 8, true
        )
    }.getOrNull() ?: return false
    var sum = 0.0
    for (x in 0 until 8) for (y in 0 until 8) {
        val c = small.getPixel(x, y)
        sum += (0.2126 * android.graphics.Color.red(c) + 0.7152 * android.graphics.Color.green(c) +
            0.0722 * android.graphics.Color.blue(c)) / 255.0
    }
    return sum / 64 < 0.06
}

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
