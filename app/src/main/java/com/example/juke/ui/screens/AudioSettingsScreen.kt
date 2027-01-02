package com.example.juke.ui.screens

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.juke.BuildConfig
import com.example.juke.ambient.AmbientPrefs
import com.example.juke.audio.GainPlanner
import com.example.juke.audio.LoudnessLevel
import com.example.juke.audio.LoudnessMode
import com.example.juke.network.JukesApi
import com.example.juke.network.SpotifyApi
import com.example.juke.services.UpdateManager
import com.example.juke.ui.components.AccountSection
import com.example.juke.ui.components.DesktopAppSection
import com.example.juke.ui.components.GlassAlertDialog
import com.example.juke.ui.components.GlassTopAppBar
import com.example.juke.ui.components.LabelledSlider
import com.example.juke.ui.components.SettingsChipRow
import com.example.juke.ui.components.SettingsDivider
import com.example.juke.ui.components.SettingsExpandRow
import com.example.juke.ui.components.SettingsGroup
import com.example.juke.ui.components.SettingsLinkRow
import com.example.juke.ui.components.SettingsRow
import com.example.juke.ui.components.SettingsSwitchRow
import com.example.juke.ui.icons.JukeIcons
import com.example.juke.ui.theme.GlassPrefs
import com.example.juke.utils.BlacklistManager
import com.example.juke.utils.rememberJukeHaptics
import com.example.juke.viewmodels.MusicViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun AudioSettingsScreen(
    musicViewModel: MusicViewModel,
    onNavigateBack: () -> Unit,
    onNavigateToPurge: () -> Unit,
    onNavigateToPowerTools: () -> Unit = {},
    onNavigateToYoutubeSignIn: () -> Unit = {},
    onNavigateToActivity: () -> Unit = {},
    bottomPadding: Dp = 0.dp
) {
    val context = LocalContext.current
    val haptic = rememberJukeHaptics()
    // Held here, not in a list item: scrolling an item away would cancel a running disconnect.
    val scope = rememberCoroutineScope()

    // Power Tools stay locked until the version line is tapped 7 times (like Android's developer options).
    val powerPrefs = remember { context.getSharedPreferences("power_prefs", Context.MODE_PRIVATE) }
    var powerUnlocked by remember { mutableStateOf(powerPrefs.getBoolean("power_tools_unlocked", false)) }

    var deletingRadioData by remember { mutableStateOf(false) }
    var radioDeleteFailed by remember { mutableStateOf(false) }
    var showDisconnect by remember { mutableStateOf(false) }
    var showRegions by remember { mutableStateOf(false) }
    var showBlocked by remember { mutableStateOf(false) }
    val marketCode by musicViewModel.marketCode.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize()) {
        GlassTopAppBar(
            title = { Text("Settings", fontWeight = FontWeight.Bold) },
            navigationIcon = {
                IconButton(onClick = onNavigateBack) {
                    Icon(JukeIcons.Back, "Back", tint = MaterialTheme.colorScheme.onSurface)
                }
            }
        )
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = bottomPadding + 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item { AccountSection(onNavigateToActivity) }
            item { SoundSettings(musicViewModel) }
            item { PlaybackSettings(musicViewModel) }
            item {
                RadioSettings(
                    musicViewModel = musicViewModel,
                    deleting = deletingRadioData,
                    deleteFailed = radioDeleteFailed,
                    onConnect = onNavigateToYoutubeSignIn,
                    onDisconnect = { showDisconnect = true },
                    showBlocked = showBlocked,
                    onToggleBlocked = { showBlocked = !showBlocked },
                    region = getCountryName(marketCode),
                    onRegion = { showRegions = true }
                )
            }
            item { AppearanceSettings(musicViewModel) }
            item {
                SettingsGroup("Storage") {
                    SettingsLinkRow("Free up space", "Review downloaded songs you rarely play", onClick = onNavigateToPurge)
                }
            }
            item {
                AboutSettings(powerUnlocked) {
                    if (powerUnlocked) {
                        haptic.click()
                        onNavigateToPowerTools()
                    } else {
                        haptic.reject()
                        Toast.makeText(context, "Locked. Tap the version below 7 times to unlock.", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            item {
                VersionFooter(powerUnlocked) {
                    powerUnlocked = true
                    powerPrefs.edit { putBoolean("power_tools_unlocked", true) }
                }
            }
        }
    }

    if (showRegions) {
        MarketCodeDialog(
            currentCode = marketCode,
            onDismiss = { showRegions = false },
            onSelect = { newCode ->
                musicViewModel.setMarketCode(newCode)
                SpotifyApi.setDefaultMarket(newCode)
                showRegions = false
            }
        )
    }

    if (showDisconnect) {
        GlassAlertDialog(
            onDismissRequest = { showDisconnect = false },
            title = { Text("Disconnect YouTube Music?") },
            text = {
                Text("This removes your Google sign-in from JUKE and deletes your radio session from the server. Radio will use anonymous recommendations until you connect again.")
            },
            confirmButton = {
                TextButton(onClick = {
                    showDisconnect = false
                    deletingRadioData = true
                    radioDeleteFailed = false
                    scope.launch {
                        try {
                            JukesApi.disconnectYoutube()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            radioDeleteFailed = true
                        } finally {
                            deletingRadioData = false
                        }
                    }
                }) { Text("Disconnect", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton({ showDisconnect = false }) { Text("Cancel", color = MaterialTheme.colorScheme.onSurface) } }
        )
    }
}

@Composable
private fun SoundSettings(musicViewModel: MusicViewModel) {
    val haptic = rememberJukeHaptics()
    val isBoosterEnabled by musicViewModel.isBoosterEnabled.collectAsStateWithLifecycle()
    val boosterLevel by musicViewModel.boosterLevel.collectAsStateWithLifecycle()
    val bassLevel by musicViewModel.bassLevel.collectAsStateWithLifecycle()
    val isNormalizationEnabled by musicViewModel.isNormalizationEnabled.collectAsStateWithLifecycle()
    val loudnessLevel by musicViewModel.loudnessLevel.collectAsStateWithLifecycle()
    val loudnessMode by musicViewModel.loudnessMode.collectAsStateWithLifecycle()
    val allowLoudnessBoost by musicViewModel.allowLoudnessBoost.collectAsStateWithLifecycle()
    val loudnessTarget by musicViewModel.loudnessTargetLufs.collectAsStateWithLifecycle()
    val measuredTracks by musicViewModel.measuredTrackCount.collectAsStateWithLifecycle()
    val isEvenOutEnabled by musicViewModel.isEvenOutEnabled.collectAsStateWithLifecycle()

    SettingsGroup("Sound") {
        SettingsSwitchRow(
            "Volume normalization",
            "Plays songs at a similar volume and keeps each song's own loud and quiet parts",
            isNormalizationEnabled
        ) {
            haptic.toggle()
            musicViewModel.toggleVolumeNormalization(it)
        }
        AnimatedVisibility(isNormalizationEnabled, enter = expandVertically(), exit = shrinkVertically()) {
            Column {
                Column(
                    Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SettingsChipRow("Level", LoudnessLevel.entries.map { it to it.label() }, loudnessLevel) { musicViewModel.setLoudnessLevel(it) }
                    SettingsChipRow("Apply to", LoudnessMode.entries.map { it to it.label() }, loudnessMode) { musicViewModel.setLoudnessMode(it) }
                    Text(
                        when (loudnessMode) {
                            LoudnessMode.AUTO -> "Albums played in order keep their quiet and loud songs. Shuffle evens out every song."
                            LoudnessMode.TRACK -> "Every song plays at the same level."
                            LoudnessMode.ALBUM -> "Songs from one album in a row share one level."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                SettingsSwitchRow(
                    "Raise quiet songs",
                    "Only as far as their peaks allow",
                    allowLoudnessBoost
                ) {
                    haptic.toggle()
                    musicViewModel.setAllowLoudnessBoost(it)
                }
                Text(
                    if (measuredTracks < GainPlanner.MIN_SAMPLES_FOR_MEDIAN)
                        "Target %.1f LUFS. Learning your library: %d of %d songs measured. Until a song is measured, YouTube's loudness turns down loud ones."
                            .format(loudnessTarget, measuredTracks, GainPlanner.MIN_SAMPLES_FOR_MEDIAN)
                    else "Target %.1f LUFS, learned from %d songs you played".format(loudnessTarget, measuredTracks),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
                )
            }
        }
        SettingsDivider()
        SettingsSwitchRow(
            "Even out quiet parts",
            "Night mode: lifts quiet passages and lowers loud ones inside a song",
            isEvenOutEnabled
        ) {
            haptic.toggle()
            musicViewModel.toggleEvenOut(it)
        }
        SettingsDivider()
        SettingsSwitchRow("Volume and bass boost", "Raise volume and bass separately", isBoosterEnabled) {
            haptic.toggle()
            musicViewModel.toggleVolumeBooster(it)
        }
        AnimatedVisibility(isBoosterEnabled, enter = expandVertically(), exit = shrinkVertically()) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp)) {
                LabelledSlider("Volume", "$boosterLevel%", boosterLevel, 0..100) {
                    if (it / 5 != boosterLevel / 5) haptic.tick()
                    musicViewModel.setVolumeBoosterLevel(it)
                }
                LabelledSlider("Bass", "$bassLevel%", bassLevel, 0..100) {
                    if (it / 5 != bassLevel / 5) haptic.tick()
                    musicViewModel.setBassLevel(it)
                }
                Text(
                    "High levels can distort the sound.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun PlaybackSettings(musicViewModel: MusicViewModel) {
    val context = LocalContext.current
    val haptic = rememberJukeHaptics()
    val musicPrefs = remember { context.getSharedPreferences("music_settings_prefs", Context.MODE_PRIVATE) }
    val audioPrefs = remember { context.getSharedPreferences("audio_effects_prefs", Context.MODE_PRIVATE) }
    var progressive by remember { mutableStateOf(musicPrefs.getBoolean("progressive_playback", true)) }
    var batterySaver by remember { mutableStateOf(audioPrefs.getBoolean("battery_saver_playback", false)) }
    val isStreamMode by musicViewModel.isStreamMode.collectAsStateWithLifecycle()
    val isSkipSilenceEnabled by musicViewModel.isSkipSilenceEnabled.collectAsStateWithLifecycle()
    val isBoosterEnabled by musicViewModel.isBoosterEnabled.collectAsStateWithLifecycle()
    val isNormalizationEnabled by musicViewModel.isNormalizationEnabled.collectAsStateWithLifecycle()
    val isEvenOutEnabled by musicViewModel.isEvenOutEnabled.collectAsStateWithLifecycle()
    // Offloaded playback bypasses the in-app audio processing, so it only engages while
    // boost, normalization, even out and skip silence are off.
    val saverPaused = batterySaver &&
        (isBoosterEnabled || isNormalizationEnabled || isEvenOutEnabled || isSkipSilenceEnabled)

    SettingsGroup("Playback") {
        SettingsSwitchRow("Stream mode", "Play songs without saving them to this device", isStreamMode) {
            haptic.toggle()
            musicViewModel.toggleStreamMode(it)
        }
        SettingsDivider()
        SettingsSwitchRow(
            "Play while downloading",
            "Start songs before the download finishes. The full file is still saved.",
            progressive
        ) {
            haptic.toggle()
            progressive = it
            musicPrefs.edit { putBoolean("progressive_playback", it) }
            JukesApi.progressiveEnabled = it
        }
        SettingsDivider()
        SettingsSwitchRow("Skip silence", "Trim quiet intros and outros", isSkipSilenceEnabled) {
            haptic.toggle()
            musicViewModel.toggleSkipSilence(it)
        }
        SettingsDivider()
        SettingsSwitchRow(
            "Battery saver playback",
            if (saverPaused) "Works only when normalization, even out, boost and skip silence are off"
            else "Decode on the audio chip so the CPU can sleep",
            batterySaver,
            status = if (saverPaused) "Paused" else null
        ) {
            haptic.toggle()
            batterySaver = it
            audioPrefs.edit { putBoolean("battery_saver_playback", it) }
        }
    }
}

@Composable
private fun RadioSettings(
    musicViewModel: MusicViewModel,
    deleting: Boolean,
    deleteFailed: Boolean,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    showBlocked: Boolean,
    onToggleBlocked: () -> Unit,
    region: String,
    onRegion: () -> Unit
) {
    val haptic = rememberJukeHaptics()
    val session by JukesApi.session.collectAsStateWithLifecycle()
    var personalised by remember(session) { mutableStateOf(JukesApi.personalisedRadio) }
    val connected = session == JukesApi.Session.CONNECTED
    val recommendationCount by musicViewModel.recommendationCount.collectAsStateWithLifecycle()

    SettingsGroup("Radio and search") {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            LabelledSlider("Songs loaded ahead", "$recommendationCount songs", recommendationCount, 3..15, steps = 11) {
                if (it != recommendationCount) haptic.tick()
                musicViewModel.setRecommendationCount(it)
            }
            Text(
                "The rest of the radio loads as you reach it or tap it.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        SettingsDivider()
        SettingsLinkRow("Spotify region", "The country whose music appears in search", region, onRegion)
        SettingsDivider()
        BlockedArtists(showBlocked, onToggleBlocked)
        SettingsDivider()
        SettingsSwitchRow(
            "Personalised radio",
            when {
                session == JukesApi.Session.RECONNECT -> "Sign in to Google again. Radio is using anonymous recommendations."
                connected -> "Recommendations from your YouTube Music account"
                else -> "Connect your YouTube Music account to use it"
            },
            checked = personalised && connected,
            enabled = connected && !deleting
        ) {
            haptic.toggle()
            personalised = it
            JukesApi.setPersonalisedRadio(it)
        }
        if (!connected) {
            SettingsRow(
                if (session == JukesApi.Session.RECONNECT) "Reconnect Google" else "Connect YouTube Music",
                "JUKE stores your encrypted YouTube Music session for recommendations.",
                enabled = !deleting,
                onClick = onConnect
            ) { Icon(JukeIcons.Forward, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        if (session != JukesApi.Session.OFF) {
            SettingsRow(
                if (deleting) "Disconnecting…" else "Disconnect and delete my data",
                if (deleteFailed) "Couldn't confirm deletion. Tap to try again."
                else "Removes your Google sign-in from JUKE and your radio session from the server",
                danger = true,
                enabled = !deleting,
                onClick = onDisconnect
            )
        }
    }
}

/** Unblocked names stay listed until the list closes, so a wrong tap can be taken back. */
@Composable
private fun BlockedArtists(expanded: Boolean, onToggle: () -> Unit) {
    val context = LocalContext.current
    var blocked by remember { mutableStateOf(BlacklistManager.getBlacklistedArtists(context)) }
    val listed = remember(expanded) { blocked.sorted() }

    if (blocked.isEmpty() && !expanded) {
        SettingsRow("Blocked artists", "None. Block an artist from a song's menu to stop recommending them.")
        return
    }
    SettingsExpandRow("Blocked artists", "Never recommended to you", expanded, "${blocked.size}", onToggle)
    AnimatedVisibility(expanded, enter = expandVertically(), exit = shrinkVertically()) {
        Column(Modifier.padding(start = 16.dp, end = 4.dp, bottom = 8.dp)) {
            listed.forEach { artist ->
                val isBlocked = artist in blocked
                val name = artist.split(" ").joinToString(" ") { word -> word.replaceFirstChar { it.uppercase() } }
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        name,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (isBlocked) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = {
                            if (isBlocked) BlacklistManager.removeArtist(context, artist)
                            else BlacklistManager.addArtist(context, artist)
                            blocked = BlacklistManager.getBlacklistedArtists(context)
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .semantics { contentDescription = if (isBlocked) "Unblock $name" else "Block $name again" }
                    ) { Text(if (isBlocked) "Unblock" else "Undo") }
                }
            }
        }
    }
}

@Composable
private fun AppearanceSettings(musicViewModel: MusicViewModel) {
    val context = LocalContext.current
    val haptic = rememberJukeHaptics()
    val uiPrefs = remember { context.getSharedPreferences("ui_prefs", Context.MODE_PRIVATE) }
    val isMiniPlayerLyricsEnabled by musicViewModel.isMiniPlayerLyricsEnabled.collectAsStateWithLifecycle()

    SettingsGroup("Appearance") {
        SettingsSwitchRow("Mini player lyrics", "Show synced lyrics in the mini player", isMiniPlayerLyricsEnabled) {
            haptic.toggle()
            musicViewModel.toggleMiniPlayerLyrics(it)
        }
        SettingsDivider()
        SettingsSwitchRow(
            "Background waves",
            "Soft waves in the artwork's colours that move with the music",
            AmbientPrefs.enabled
        ) {
            haptic.toggle()
            AmbientPrefs.enabled = it
            uiPrefs.edit { putBoolean("ambient_waves", it) }
        }
        SettingsDivider()
        SettingsSwitchRow(
            "Solid surfaces",
            if (GlassPrefs.supported) "Turn off blur and transparency" else "Always on: glass needs Android 13 or newer",
            checked = GlassPrefs.solid,
            enabled = GlassPrefs.supported
        ) {
            haptic.toggle()
            GlassPrefs.solid = it
            uiPrefs.edit { putBoolean("solid_surfaces", it) }
        }
    }
}

@Composable
private fun AboutSettings(powerUnlocked: Boolean, onPowerTools: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }

    SettingsGroup("More") {
        SettingsRow(
            "Power Tools",
            if (powerUnlocked) "Sources, repeat threshold, gestures, diagnostics and backup"
            else "Locked. Tap the version below 7 times to unlock.",
            onClick = onPowerTools
        ) {
            Icon(
                if (powerUnlocked) JukeIcons.Forward else Icons.Rounded.Lock,
                if (powerUnlocked) null else "Locked",
                Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        SettingsDivider()
        DesktopAppSection()
        SettingsRow(if (checking) "Checking for updates…" else "Check for updates", enabled = !checking, onClick = {
            checking = true
            scope.launch {
                val release = UpdateManager.checkForUpdates(context, force = true)
                checking = false
                if (release != null) UpdateManager.manualRelease.value = release
                else Toast.makeText(context, "You're on the latest version", Toast.LENGTH_SHORT).show()
            }
        })
        SettingsDivider()
        SettingsLinkRow("Star on GitHub") {
            context.startActivity(Intent(Intent.ACTION_VIEW, "https://github.com/rajeet-04/JUKES".toUri()))
        }
    }
}

@Composable
private fun VersionFooter(powerUnlocked: Boolean, onUnlock: () -> Unit) {
    val context = LocalContext.current
    val haptic = rememberJukeHaptics()
    var versionTaps by remember { mutableIntStateOf(0) }
    var lastVersionTapAt by remember { mutableLongStateOf(0L) }

    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .heightIn(min = 48.dp)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                    val now = System.currentTimeMillis()
                    if (now - lastVersionTapAt > 2000L) versionTaps = 0
                    lastVersionTapAt = now
                    if (powerUnlocked) {
                        Toast.makeText(context, "Power Tools are already unlocked", Toast.LENGTH_SHORT).show()
                    } else {
                        versionTaps++
                        haptic.tick()
                        val left = 7 - versionTaps
                        if (left <= 0) {
                            onUnlock()
                            haptic.confirm()
                            Toast.makeText(context, "Power Tools unlocked", Toast.LENGTH_SHORT).show()
                        } else if (versionTaps >= 3) {
                            Toast.makeText(
                                context, "$left more tap${if (left == 1) "" else "s"} to unlock Power Tools", Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
                .padding(horizontal = 24.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                "JUKE v${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            "Made with ❤️ by MEEK",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private fun Enum<*>.label() = name.lowercase().replaceFirstChar { it.uppercase() }

// Popular markets for quick access (including IN, PK, NP as requested)
private val popularMarkets = listOf(
    "IN" to "India",
    "US" to "United States",
    "GB" to "United Kingdom",
    "CA" to "Canada",
    "AU" to "Australia",
    "PK" to "Pakistan",
    "DE" to "Germany",
    "FR" to "France",
    "JP" to "Japan",
    "BR" to "Brazil",
    "MX" to "Mexico",
    "NP" to "Nepal",
    "BD" to "Bangladesh",
    "LK" to "Sri Lanka",
    "ES" to "Spain",
    "IT" to "Italy",
    "KR" to "South Korea",
    "AR" to "Argentina",
    "NL" to "Netherlands",
    "SE" to "Sweden"
)

@Composable
private fun MarketCodeDialog(
    currentCode: String,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    val haptic = rememberJukeHaptics()

    val windowHeight = with(LocalDensity.current) {
        LocalWindowInfo.current.containerSize.height.toDp()
    }
    GlassAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                "Select Region",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column {
                TextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    label = { Text("Country or code") },
                    placeholder = { Text("Search country or code...") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )

                Spacer(modifier = Modifier.height(16.dp))

                LazyColumn(modifier = Modifier.heightIn(max = windowHeight * 0.4f)) {
                    val filtered = popularMarkets.filter {
                        it.first.contains(searchQuery, ignoreCase = true) ||
                                it.second.contains(searchQuery, ignoreCase = true)
                    }

                    items(filtered) { (code, name) ->
                        TextButton(
                            onClick = {
                                haptic.click()
                                onSelect(code)
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = if (code == currentCode)
                                    MaterialTheme.colorScheme.primary
                                else
                                    MaterialTheme.colorScheme.onSurface
                            )
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    name,
                                    fontWeight = if (code == currentCode) FontWeight.Bold else FontWeight.Normal
                                )
                                Text(
                                    code,
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                haptic.click()
                onDismiss()
            }) {
                Text("Close")
            }
        }
    )
}

private fun getCountryName(code: String): String {
    return popularMarkets.firstOrNull { it.first == code }?.second ?: code
}
