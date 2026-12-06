package com.example.juke.ui.screens

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import com.example.juke.services.Source
import com.example.juke.services.SourceMemory
import com.example.juke.ui.components.GlassButton
import com.example.juke.ui.components.GlassFilterChip
import com.example.juke.ui.components.GlassTopAppBar
import com.example.juke.ui.icons.JukeIcons
import com.example.juke.ui.theme.GlassCard
import com.example.juke.utils.Diagnostics
import com.example.juke.utils.ListeningStats
import com.example.juke.utils.rememberJukeHaptics
import kotlinx.coroutines.launch

/** Advanced settings, gesture shortcuts and diagnostics for people who want to tune the app. */
@Composable
fun PowerToolsScreen(onNavigateBack: () -> Unit, bottomPadding: androidx.compose.ui.unit.Dp = 0.dp) {
    val context = LocalContext.current
    val haptic = rememberJukeHaptics()
    val scope = rememberCoroutineScope()
    val memory = remember { SourceMemory(context) }
    val power = remember { context.getSharedPreferences("power_prefs", Context.MODE_PRIVATE) }
    val settings = remember { context.getSharedPreferences("music_settings_prefs", Context.MODE_PRIVATE) }

    var preferred by remember { mutableStateOf(memory.preferred) }
    var rejected by remember { mutableIntStateOf(memory.rejectedSongCount()) }
    var cooldown by remember { mutableIntStateOf(settings.getInt("favourite_cooldown", 20).coerceIn(10, 40)) }
    var doubleTap by remember { mutableStateOf(power.getBoolean("mini_double_tap_play_pause", false)) }
    var longPress by remember { mutableStateOf(power.getBoolean("mini_long_press_favorite", false)) }
    var shareStats by remember { mutableStateOf(com.example.juke.analytics.AnalyticsManager.isEnabled(context)) }
    var stats by remember { mutableStateOf<ListeningStats?>(null) }
    LaunchedEffect(Unit) { stats = Diagnostics.stats(context) }

    fun share(subject: String, text: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(send, subject))
    }

    Column(Modifier.fillMaxSize()) {
        GlassTopAppBar(
            title = { Text("Power Tools", fontWeight = FontWeight.Bold) },
            navigationIcon = {
                IconButton(onClick = onNavigateBack) {
                    Icon(JukeIcons.Back, "Back", tint = MaterialTheme.colorScheme.onSurface)
                }
            }
        )
        LazyColumn(
            // Weighted so the list owns the remaining height and scrolls; the bottom inset keeps the last
            // card clear of the floating mini player and tab bar.
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 100.dp + bottomPadding),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                Section("Advanced") {
                    Label("First audio source", "Which provider is tried first. A source you reject with \"Wrong song? Refetch\" always goes last for that song.")
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val options = listOf<Source?>(null) + memory.available
                        options.forEach { option ->
                            GlassFilterChip(
                                selected = preferred == option,
                                onClick = {
                                    haptic.click()
                                    preferred = option
                                    memory.preferred = option
                                },
                                label = { Text(option?.name?.lowercase()?.replaceFirstChar { it.uppercase() } ?: "Auto") }
                            )
                        }
                    }
                    Label("Favourite cooldown", "Songs before a favourite can come back in recommendations. Other songs play once per listening session.")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(10, 15, 20, 30, 40).forEach { n ->
                            GlassFilterChip(
                                selected = cooldown == n,
                                onClick = {
                                    haptic.click()
                                    cooldown = n
                                    settings.edit { putInt("favourite_cooldown", n) }
                                },
                                label = { Text("$n") }
                            )
                        }
                    }
                    Label("Rejected sources", "$rejected songs have a source you rejected.")
                    GlassButton(onClick = {
                        haptic.confirm()
                        memory.resetRejected()
                        rejected = 0
                    }) { Text("Reset rejected sources") }
                }
            }

            if (!com.example.juke.account.Account.isDesktop) item {
                Section("Privacy") {
                    SwitchRow(
                        "Share usage and listening stats",
                        "A daily summary of what you play (songs, minutes) goes to JUKES analytics, under your account email when logged in. Needed for your year-end Spun. Turning it off stops sending and clears what is saved on this device.",
                        shareStats
                    ) {
                        haptic.toggle()
                        shareStats = it
                        com.example.juke.analytics.AnalyticsManager.setEnabled(context, it)
                    }
                }
            }

            item {
                Section("Gestures and shortcuts") {
                    SwitchRow("Double-tap mini player", "Play or pause", doubleTap) {
                        haptic.toggle()
                        doubleTap = it
                        power.edit { putBoolean("mini_double_tap_play_pause", it) }
                    }
                    SwitchRow("Long-press mini player", "Add or remove the favourite", longPress) {
                        haptic.toggle()
                        longPress = it
                        power.edit { putBoolean("mini_long_press_favorite", it) }
                    }
                    Label("Also built in", "Tap Search again to select your query and type. Swipe the mini player to change songs. Queue ⋮ menu: shuffle, sort, clear played, save as playlist.")
                }
            }

            item {
                Section("Experiments") {
                    Label("Flags", "Value now, where it came from, and the review date. An override applies after a restart.")
                    com.example.juke.config.Flags.all.forEach { ExperimentRow(it) }
                    val am = com.example.juke.analytics.AnalyticsManager.getIfInitialized()
                    Label(
                        "Debug logging",
                        if (am?.debugLoggingActive() == true) "Active on this device: full logging, no sampling or cap" else "Not active on this device (install id ${am?.installId() ?: "-"})"
                    )
                    GlassButton(onClick = {
                        haptic.confirm()
                        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
                            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                        context.startActivity(launch)
                        Runtime.getRuntime().exit(0)
                    }) { Text("Restart now") }
                }
            }

            if (com.example.juke.BuildConfig.DEBUG) item {
                Section("Debug: server-driven UI") {
                    val on by com.example.juke.home.layout.DebugSamples.cards.collectAsStateWithLifecycle()
                    SwitchRow("Show v2 sample cards on Home", "debug-showcase.json: every renderer with realistic content, above the feed. Kept across restarts.", on.isNotEmpty()) {
                        haptic.toggle()
                        com.example.juke.home.layout.DebugSamples.set(context, it)
                    }
                }
            }

            item {
                Section("Lock") {
                    Label("Hide Power Tools", "Locks this page again. Unlock it by tapping the version in Audio Control 7 times.")
                    GlassButton(onClick = {
                        haptic.confirm()
                        power.edit { putBoolean("power_tools_unlocked", false) }
                        onNavigateBack()
                    }) { Text("Lock Power Tools") }
                }
            }

            item {
                Section("Diagnostics and export") {
                    val s = stats
                    if (s == null) {
                        Label("Library", "Loading…")
                    } else {
                        Label(
                            "Library",
                            "${s.tracks} tracks · ${s.totalPlays} plays · ${s.favourites} favourites" +
                                if (s.topArtists.isNotEmpty()) "\nTop: " + s.topArtists.joinToString { "${it.first} (${it.second})" } else ""
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlassButton(onClick = {
                            haptic.click()
                            scope.launch { share("JUKE diagnostics", Diagnostics.report(context)) }
                        }) { Text("Share diagnostics") }
                        GlassButton(onClick = {
                            haptic.click()
                            scope.launch { share("JUKE backup", Diagnostics.backupJson(context)) }
                        }) { Text("Export backup") }
                    }
                    Label("Backup contents", "Settings, playlists and favourites as JSON. No credentials. Diagnostics include recent app log lines.")
                }
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@Composable
private fun Label(title: String, subtitle: String) {
    Column {
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChecked)
    }
}

@Composable
private fun ExperimentRow(flag: com.example.juke.config.Flag<*>) {
    val flags = com.example.juke.config.Flags
    var open by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf(flags.overrideOf(flag)?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }.orEmpty()) }
    var error by remember { mutableStateOf(false) }
    val expired = java.time.LocalDate.now() > flag.expires
    // Pending only until the next cold start applies it; overrideOf reads what is stored, not what is applied.
    val pending = flags.overrideOf(flag)?.takeIf { flags.source(flag) != com.example.juke.config.Source.OVERRIDE }
    Column(Modifier.fillMaxWidth().clickable { open = !open }) {
        Text(flag.key, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Text(
            "${flags[flag]} · ${flags.source(flag).name.lowercase()} · review by ${flag.expires}" +
                (if (flag.experiment) " · experiment" else "") + (if (pending != null) " · override pending" else ""),
            style = MaterialTheme.typography.bodySmall,
            color = if (expired) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    if (open && flag !is com.example.juke.config.JsonFlag) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        androidx.compose.material3.OutlinedTextField(
            value = text, onValueChange = { text = it; error = false }, singleLine = true, isError = error,
            label = { Text("Override (default ${flag.default})") }, modifier = Modifier.weight(1f)
        )
        GlassButton(onClick = {
            val v: Any? = when (flag) {
                is com.example.juke.config.IntFlag -> text.toIntOrNull()
                is com.example.juke.config.DoubleFlag -> text.toDoubleOrNull()
                is com.example.juke.config.BoolFlag -> text.toBooleanStrictOrNull()
                is com.example.juke.config.StringFlag -> text
                is com.example.juke.config.JsonFlag -> null
            }
            val raw = when (v) { is Boolean -> kotlinx.serialization.json.JsonPrimitive(v); is Number -> kotlinx.serialization.json.JsonPrimitive(v); is String -> kotlinx.serialization.json.JsonPrimitive(v); else -> null }
            if (raw != null && flag.parse(raw) != null) { flags.setOverride(flag, v); open = false } else error = true
        }) { Text("Set") }
        GlassButton(onClick = { flags.setOverride(flag, null); text = ""; open = false }) { Text("Clear") }
    }
}
