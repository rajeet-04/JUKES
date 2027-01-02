package com.example.juke.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.juke.services.DownloadProgress
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private val titleWidths = listOf(0.72f, 0.58f, 0.81f, 0.66f, 0.76f, 0.63f)
private val subtitleWidths = listOf(0.36f, 0.49f, 0.42f, 0.31f, 0.53f, 0.39f)

@Composable
fun ShapedSkeletonBlock(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(12.dp)
) {
    Box(
        modifier = modifier
            .clip(shape)
            .shimmerEffect()
    )
}

/**
 * A downloading song's progress: percent, [DownloadProgress.PREPARING], or null when it isn't
 * downloading. Only the row that shows the song recomposes as it changes.
 */
@Composable
fun rememberDownloadProgress(title: String, artist: String): Int? {
    val key = remember(title, artist) { DownloadProgress.key(title, artist) }
    val progress by remember(key) {
        DownloadProgress.active.map { it[key] }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(DownloadProgress.active.value[key])
    return progress
}

/** "Downloading 42%", or what is happening before the first bytes arrive. */
fun downloadLabel(progress: Int): String =
    if (progress == DownloadProgress.PREPARING) "Preparing download" else "Downloading $progress%"

/** The loading skeleton behind a song row, filled from the left as the song downloads. */
@Composable
fun Modifier.downloadSkeleton(progress: Int?): Modifier {
    if (progress == null) return this
    val fill by animateFloatAsState(progress.coerceAtLeast(0) / 100f, label = "downloadFill")
    val color = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
    return clip(RoundedCornerShape(10.dp))
        .shimmerEffect()
        .drawBehind { drawRect(color, size = Size(size.width * fill, size.height)) }
}

@Composable
private fun TrackRowSkeleton(index: Int) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ShapedSkeletonBlock(
            modifier = Modifier.size(48.dp),
            shape = RoundedCornerShape(8.dp)
        )
        Spacer(modifier = Modifier.width(14.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ShapedSkeletonBlock(
                modifier = Modifier
                    .fillMaxWidth(titleWidths[index % titleWidths.size])
                    .height(18.dp),
                shape = RoundedCornerShape(6.dp)
            )
            ShapedSkeletonBlock(
                modifier = Modifier
                    .fillMaxWidth(subtitleWidths[index % subtitleWidths.size])
                    .height(12.dp),
                shape = RoundedCornerShape(6.dp)
            )
        }
        Spacer(modifier = Modifier.width(16.dp))
        ShapedSkeletonBlock(
            modifier = Modifier
                .width(28.dp)
                .height(10.dp),
            shape = RoundedCornerShape(5.dp)
        )
    }
}

@Composable
fun TrackListSkeleton(
    modifier: Modifier = Modifier,
    count: Int = 8,
    contentPadding: PaddingValues = PaddingValues(top = 16.dp, bottom = 100.dp)
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(0.dp)
    ) {
        items(count) { index ->
            TrackRowSkeleton(index = index)
        }
    }
}

@Composable
fun MediaDetailSkeleton(
    modifier: Modifier = Modifier,
    count: Int = 6,
    contentPadding: PaddingValues = PaddingValues(
        start = 20.dp,
        top = 16.dp,
        end = 20.dp,
        bottom = 16.dp
    )
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                ShapedSkeletonBlock(
                    modifier = Modifier.size(200.dp),
                    shape = RoundedCornerShape(16.dp)
                )
                Spacer(modifier = Modifier.height(18.dp))
                ShapedSkeletonBlock(
                    modifier = Modifier
                        .fillMaxWidth(0.62f)
                        .height(28.dp),
                    shape = RoundedCornerShape(8.dp)
                )
                Spacer(modifier = Modifier.height(12.dp))
                ShapedSkeletonBlock(
                    modifier = Modifier
                        .fillMaxWidth(0.42f)
                        .height(18.dp),
                    shape = RoundedCornerShape(6.dp)
                )
                Spacer(modifier = Modifier.height(18.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeat(3) {
                        ShapedSkeletonBlock(
                            modifier = Modifier
                                .width(72.dp)
                                .height(28.dp),
                            shape = RoundedCornerShape(50)
                        )
                    }
                }
            }
        }

        items(count) { index ->
            TrackRowSkeleton(index = index)
        }
    }
}

@Composable
fun PlayerSkeleton(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        ShapedSkeletonBlock(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f),
            shape = RoundedCornerShape(28.dp)
        )
        Spacer(modifier = Modifier.height(32.dp))
        ShapedSkeletonBlock(
            modifier = Modifier
                .fillMaxWidth(0.74f)
                .height(30.dp),
            shape = RoundedCornerShape(8.dp)
        )
        Spacer(modifier = Modifier.height(12.dp))
        ShapedSkeletonBlock(
            modifier = Modifier
                .fillMaxWidth(0.42f)
                .height(18.dp),
            shape = RoundedCornerShape(6.dp)
        )
        Spacer(modifier = Modifier.height(32.dp))
        ShapedSkeletonBlock(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp),
            shape = CircleShape
        )
        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            ShapedSkeletonBlock(
                modifier = Modifier
                    .width(42.dp)
                    .height(12.dp),
                shape = RoundedCornerShape(4.dp)
            )
            ShapedSkeletonBlock(
                modifier = Modifier
                    .width(42.dp)
                    .height(12.dp),
                shape = RoundedCornerShape(4.dp)
            )
        }
        Spacer(modifier = Modifier.height(36.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ShapedSkeletonBlock(
                modifier = Modifier.size(48.dp),
                shape = CircleShape
            )
            ShapedSkeletonBlock(
                modifier = Modifier.size(72.dp),
                shape = CircleShape
            )
            ShapedSkeletonBlock(
                modifier = Modifier.size(48.dp),
                shape = CircleShape
            )
        }
    }
}

@Composable
fun HomeSkeleton(
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 0.dp
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 24.dp,
            top = 0.dp,
            end = 24.dp,
            bottom = 24.dp + bottomPadding
        ),
        verticalArrangement = Arrangement.spacedBy(24.dp)
    ) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(top = 24.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ShapedSkeletonBlock(
                        modifier = Modifier
                            .width(56.dp)
                            .height(12.dp),
                        shape = RoundedCornerShape(6.dp)
                    )
                    ShapedSkeletonBlock(
                        modifier = Modifier
                            .fillMaxWidth(0.64f)
                            .height(34.dp),
                        shape = RoundedCornerShape(10.dp)
                    )
                }
                Spacer(modifier = Modifier.width(16.dp))
                ShapedSkeletonBlock(
                    modifier = Modifier.size(48.dp),
                    shape = CircleShape
                )
            }
        }

        item {
            ShapedSkeletonBlock(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(280.dp),
                shape = RoundedCornerShape(32.dp)
            )
        }

        item { HomeSkeletonSection() }
        item { HomeSkeletonSection() }
    }
}

@Composable
private fun HomeSkeletonSection() {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            ShapedSkeletonBlock(
                modifier = Modifier
                    .width(132.dp)
                    .height(18.dp),
                shape = RoundedCornerShape(6.dp)
            )
            ShapedSkeletonBlock(
                modifier = Modifier
                    .width(56.dp)
                    .height(14.dp),
                shape = RoundedCornerShape(6.dp)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            repeat(3) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ShapedSkeletonBlock(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(0.92f),
                        shape = RoundedCornerShape(20.dp)
                    )
                    ShapedSkeletonBlock(
                        modifier = Modifier
                            .fillMaxWidth(0.86f)
                            .height(14.dp),
                        shape = RoundedCornerShape(6.dp)
                    )
                    ShapedSkeletonBlock(
                        modifier = Modifier
                            .fillMaxWidth(0.56f)
                            .height(12.dp),
                        shape = RoundedCornerShape(6.dp)
                    )
                }
            }
        }
    }
}