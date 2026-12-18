package com.example.juke.ui.components

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import com.example.juke.utils.rememberJukeHaptics
import com.example.juke.wrapped.WrappedWindow
import java.time.LocalDate

/** Decides when an invitation sheet (register, or link YouTube Music) may show: at most once every 3 days. */
object AccountNudge {
    private const val PREFS = "account_nudge"
    private const val EVERY_MS = 3L * 24 * 60 * 60 * 1000

    /**
     * True when the sheet is due. The first launch only starts the clock, so a new install gets
     * three quiet days before the first ask.
     */
    fun due(context: Context, now: Long = System.currentTimeMillis()): Boolean {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val last = p.getLong("last_shown", 0L)
        if (last == 0L) { p.edit { putLong("last_shown", now) }; return false }
        return now - last >= EVERY_MS
    }

    /** Any way of closing the sheet counts as shown: the next ask is 3 days away. */
    fun markShown(context: Context, now: Long = System.currentTimeMillis()) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putLong("last_shown", now) }
    }
}

/** A dismissable invitation to register, shown at startup to logged-out users. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountNudgeSheet(onCreate: () -> Unit, onDismiss: () -> Unit) {
    val haptic = rememberJukeHaptics()
    val year = LocalDate.now().year
    val spunOpen = WrappedWindow.isOpen(LocalDate.now())
    GlassModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                if (spunOpen) "Your Spun '${year % 100} is waiting" else "Keep what you love",
                style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold
            )
            Text(
                if (spunOpen)
                    "Spun is your year in listening: your top songs, artists and albums, the minutes you played, your longest streak. It is only built for accounts. Create one now, free, and JUKES counts the listening you have already done on this phone."
                else
                    "A free account turns JUKES into yours on every phone. Spun, your year in listening, is built from your account each December, so the listening you do now is counted.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(
                    "Liked songs, playlists and settings follow you to every device",
                    "Reinstall or switch phones and your library is still there",
                    "Control playback from any device you are logged in on"
                ).forEach { Text("•  $it", style = MaterialTheme.typography.bodyMedium) }
            }
            GlassPillButton(
                text = "Create my account",
                modifier = Modifier.fillMaxWidth(),
                onClick = { haptic.heavyClick(); onCreate() }
            )
            TextButton(
                onClick = { haptic.click(); onDismiss() },
                modifier = Modifier.align(Alignment.CenterHorizontally)
            ) { Text("Not now") }
        }
    }
}

/** A dismissable invitation to link YouTube Music, shown to registered users who haven't. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun YoutubeNudgeSheet(onConnect: () -> Unit, onDismiss: () -> Unit) {
    val haptic = rememberJukeHaptics()
    GlassModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("Radio that knows your taste", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(
                "Connect your YouTube Music account and JUKES builds radio and recommendations from what you already listen to there. Without it, radio is anonymous and starts from scratch.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(
                    "Radio and \"play similar\" follow your own taste",
                    "Your session is stored encrypted and used only for your recommendations",
                    "Disconnect any time in Settings and your data is deleted"
                ).forEach { Text("•  $it", style = MaterialTheme.typography.bodyMedium) }
            }
            GlassPillButton(
                text = "Connect YouTube Music",
                modifier = Modifier.fillMaxWidth(),
                onClick = { haptic.heavyClick(); onConnect() }
            )
            TextButton(
                onClick = { haptic.click(); onDismiss() },
                modifier = Modifier.align(Alignment.CenterHorizontally)
            ) { Text("Not now") }
        }
    }
}
