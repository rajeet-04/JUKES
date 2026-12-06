package com.example.juke.ui.screens.home.kit

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.juke.home.FeedSong
import com.example.juke.home.HomeSection
import com.example.juke.ui.components.GlassPillButton
import com.example.juke.ui.screens.home.FeedMenu
import com.example.juke.ui.screens.home.SongLine
import com.example.juke.ui.theme.GlassLevel
import com.example.juke.ui.theme.GlassShapes
import com.example.juke.ui.theme.glassPane

/** One mix as a big clear-glass card: a 2×2 cover collage, its name, Play, and a few songs. */
@Composable
internal fun HeroMixCard(section: HomeSection.HeroMix, loadingId: String?, play: (FeedSong) -> Unit, menu: FeedMenu, onOpen: () -> Unit) {
    val songs = section.songs
    Box(
        Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .glassPane(GlassShapes.Card, GlassLevel.Thick)
            .clickable(role = Role.Button, onClickLabel = "Open ${section.subtitle}", onClick = onOpen)
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(112.dp).clip(RoundedCornerShape(ArtCorner))) {
                    Column {
                        songs.take(4).chunked(2).forEach { pair ->
                            Row { pair.forEach { ArtImage(it.art, Modifier.size(56.dp)) } }
                        }
                    }
                }
                Column(Modifier.weight(1f).padding(start = 16.dp)) {
                    Text(section.subtitle, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("${songs.size} songs", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    androidx.compose.foundation.layout.Spacer(Modifier.height(10.dp))
                    GlassPillButton(text = "Play", onClick = { play(songs.first()) })
                }
            }
            androidx.compose.foundation.layout.Spacer(Modifier.height(8.dp))
            songs.drop(4).take(3).forEach { song -> SongLine(song, loadingId == song.videoId, leading = null, menu) { play(song) } }
        }
    }
}
