package com.example.juke.ui.screens.home.kit

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.juke.ui.icons.JukeIcons

@Composable
internal fun LoadingVeil() {
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
    }
}

/** The corner of art inside a card (BannerCard, HeroMixCard, the `art` image token). */
internal val ArtCorner = 16.dp

@Composable
internal fun ArtImage(url: String?, modifier: Modifier, onFailed: () -> Unit = {}) {
    var failed by remember(url) { mutableStateOf(false) }
    // A missing url and a failed load look the same: the note icon on surfaceVariant.
    if (url != null && !failed) {
        AsyncImage(model = url, contentDescription = null, modifier = modifier, contentScale = ContentScale.Crop, onError = { failed = true; onFailed() })
    } else {
        Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
            Icon(JukeIcons.MusicNote, contentDescription = null, modifier = Modifier.size(32.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))
        }
    }
}

/** A long-press menu drawn by the card that owns it: (open, close). */
internal typealias MenuSlot = @Composable (Boolean, () -> Unit) -> Unit
