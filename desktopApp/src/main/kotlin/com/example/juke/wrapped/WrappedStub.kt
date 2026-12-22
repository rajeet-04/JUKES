package com.example.juke.wrapped

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import java.time.LocalDate

// Spun (Wrapped) is phone-only for now: its story uses ExoPlayer, audio taps and share sheets with no desktop twin.
// Home and the account nudge only need these two names.
object WrappedWindow {
    @Suppress("UNUSED_PARAMETER") fun isOpen(today: LocalDate): Boolean = false
}

@Composable
fun WrappedHomeCard(modifier: Modifier = Modifier) {}
