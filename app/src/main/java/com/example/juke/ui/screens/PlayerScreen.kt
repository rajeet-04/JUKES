package com.example.juke.ui.screens

import android.annotation.SuppressLint
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.juke.R
import com.example.juke.database.PlaylistEntity
import com.example.juke.jam.toTrack
import com.example.juke.models.Track
import com.example.juke.ui.components.AddToPlaylistDialog
import com.example.juke.ui.components.CreatePlaylistDialog
import com.example.juke.ui.components.GlassAlertDialog
import com.example.juke.ui.components.GlassIconButton
import com.example.juke.ui.components.GlassModalBottomSheet
import com.example.juke.ui.components.PlayerSkeleton
import com.example.juke.ui.components.player.PlayerArtwork
import com.example.juke.ui.components.player.PlayerControls
import com.example.juke.ui.components.player.PlayerProgress
import com.example.juke.ui.components.player.QueueBottomSheetContent
import com.example.juke.ui.components.playerStage
import com.example.juke.ui.icons.JukeIcons
import com.example.juke.ui.theme.GlassBackdrop
import com.example.juke.ui.components.playerBackdrop
import com.example.juke.ui.theme.GlassCard
import com.example.juke.ui.theme.GlassShapes
import com.example.juke.ui.theme.JUKETheme
import com.example.juke.ui.theme.glassSheetColor
import com.example.juke.ui.theme.isGlassDark
import com.example.juke.utils.BlacklistManager
import com.example.juke.utils.LyricsRomanizer
import com.example.juke.utils.rememberJukeHaptics
import com.example.juke.viewmodels.LibraryViewModel
import com.example.juke.viewmodels.MusicViewModel
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

// Re-export LyricLine for compatibility if needed elsewhere,
// though it should ideally be in a model file.
data class LyricLine(
    val timeMs: Long,
    val text: String,
    /** Word timings from enhanced LRC (`<mm:ss.xx>word`); empty for line-synced lyrics. */
    val words: List<LyricWord> = emptyList()
)

/** A word (with its trailing space) and when it is sung, on the same clock as [LyricLine.timeMs]. */
data class LyricWord(val timeMs: Long, val text: String)

/**
 * Word stamps are sung where they say: the line's early lead would light words before they are
 * heard. Only the user's per-track offset and a small lead for the fill animation apply.
 */
const val WORD_RENDER_LEAD_MS = -120L

private val WORD_STAMP = """<(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?>""".toRegex()

/** Words of an enhanced-LRC line body, or empty when it has no word stamps. */
internal fun parseLyricWords(body: String, lineTimeMs: Long, offsetMs: Long): List<LyricWord> {
    val stamps = WORD_STAMP.findAll(body).toList()
    if (stamps.isEmpty()) return emptyList()
    val words = ArrayList<LyricWord>()
    val lead = body.substring(0, stamps.first().range.first).replace(INLINE_TIMESTAMP, "")
    if (lead.isNotBlank()) words += LyricWord(lineTimeMs, lead)
    stamps.forEachIndexed { i, m ->
        val end = stamps.getOrNull(i + 1)?.range?.first ?: body.length
        val text = body.substring(m.range.last + 1, end).replace(INLINE_TIMESTAMP, "")
        if (text.isEmpty()) return@forEachIndexed
        val frac = m.groupValues[3].padEnd(3, '0').take(3).toLongOrNull() ?: 0L
        val ms = m.groupValues[1].toLong() * 60_000 + m.groupValues[2].toLong() * 1000 + frac
        words += LyricWord((ms + WORD_RENDER_LEAD_MS + offsetMs).coerceAtLeast(0L), text)
    }
    return words
}

// Global render lead applies to existing and new tracks, in addition to per-track sync adjustments.
const val DEFAULT_LYRICS_RENDER_OFFSET_MS = -500L

private val INLINE_TIMESTAMP = """[\[<]\d{1,2}:\d{2}(?:[.:]\d{1,3})?[\]>]""".toRegex()

// Helper moved to top level or util file, keeping here for now to avoid breaking changes if used elsewhere
fun parseSyncedLyrics(syncedLyrics: String, offsetMs: Long = 0L): List<LyricLine> {
    val lines = mutableListOf<LyricLine>()
    val regex = """\[(\d{2}):(\d{2})\.(\d{1,3})]\s*(.*)""".toRegex()

    syncedLyrics.lines().forEach { line ->
        regex.find(line)?.let { match ->
            val minutes = match.groupValues[1].toLongOrNull() ?: 0L
            val seconds = match.groupValues[2].toLongOrNull() ?: 0L
            val frac = match.groupValues[3]
            var text = match.groupValues[4]
            val body = text

            // Basic cleanup of lrc artifact chars
            // Word-level sync files embed [mm:ss.xxx] / <mm:ss.xxx> stamps inside the line.
            text = text.replace(INLINE_TIMESTAMP, "").trim()

            val millisFromFrac = when (frac.length) {
                3 -> frac.toLongOrNull() ?: 0L
                2 -> (frac.toLongOrNull() ?: 0L) * 10L
                1 -> (frac.toLongOrNull() ?: 0L) * 100L
                else -> frac.padEnd(3, '0').take(3).toLongOrNull() ?: 0L
            }

            val timeMs = (minutes * 60 * 1000) + (seconds * 1000) + millisFromFrac
            val adjustedTimeMs = (timeMs + DEFAULT_LYRICS_RENDER_OFFSET_MS + offsetMs).coerceAtLeast(0L)
            if (text.isNotBlank()) {
                val words = parseLyricWords(body, timeMs + offsetMs, offsetMs)
                // The line's text is its words, so a word highlight never disagrees with it.
                lines.add(LyricLine(adjustedTimeMs, if (words.isEmpty()) text else words.joinToString("") { it.text }.trim(), words))
            }
        }
    }

    return lines.sortedBy { it.timeMs }
}

/** The line being sung, in the slack under the artwork; tap opens the full lyrics. */
@Composable
private fun CurrentLyricLine(
    syncedLyrics: String,
    offsetMs: Long,
    position: () -> Long,
    playing: Boolean,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier
) {
    val lines = remember(syncedLyrics, offsetMs) { parseSyncedLyrics(syncedLyrics, offsetMs) }
    val line by remember(lines) { androidx.compose.runtime.derivedStateOf { lines.lastOrNull { it.timeMs <= position() } } }
    val clock = if (lines.any { it.words.isNotEmpty() }) com.example.juke.ui.components.player.rememberFrameClock(position, playing) else null
    androidx.compose.animation.Crossfade(
        targetState = line,
        animationSpec = androidx.compose.animation.core.tween(220),
        label = "currentLyricLine",
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClickLabel = "Open lyrics", onClick = onOpen)
    ) { shown ->
        // Left-aligned on the title's edge, bold and bright, as the line reads in Spotify.
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
            // With word timings the line is sung word by word, as in the full lyrics.
            if (shown != null) com.example.juke.ui.components.player.KaraokeLine(
                shown, clock?.takeIf { shown.words.isNotEmpty() },
                MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, fontSize = 18.sp, lineHeight = 22.sp),
                maxLines = 2
            )
        }
    }
}

@SuppressLint("ConfigurationScreenWidthHeight")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(
    musicViewModel: MusicViewModel,
    libraryViewModel: LibraryViewModel = viewModel(),
    onDismiss: () -> Unit,
    onNavigateToArtist: (String) -> Unit,
    onNavigateToAlbum: (String) -> Unit,
    onShareTrack: (String) -> Unit,
    /** Tap on "Playing from …": opens the list the queue was started from. */
    onOpenPlayingFrom: (com.example.juke.viewmodels.PlayContext) -> Unit = {}
) {
    // Phones get the stage player; the desktop build keeps its wide layout.
    val stagePlayer = !com.example.juke.account.Account.isDesktop
    BackHandler(onBack = onDismiss)
    var stage by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(PlayerStage.Art) }
    var lyricsSyncOpen by remember { mutableStateOf(false) }
    // Back from lyrics, the queue or the mix returns to the artwork before it closes the player.
    BackHandler(enabled = stagePlayer && stage != PlayerStage.Art) { lyricsSyncOpen = false; stage = PlayerStage.Art }

    val coroutineScope = androidx.compose.runtime.rememberCoroutineScope()
    val uiState by musicViewModel.uiState.collectAsStateWithLifecycle()
    // Never read here: only the progress bar and lyrics read it (through positionNow), so a 300 ms
    // tick recomposes them alone, not this whole screen and the glass on it.
    val positionState = musicViewModel.position.collectAsStateWithLifecycle()
    val positionNow: () -> Long = remember(positionState) { { positionState.value } }
    val currentTrack = uiState.currentTrack
    val playingFrom by musicViewModel.playingFrom.collectAsStateWithLifecycle()
    var showQueue by remember { mutableStateOf(false) }
    var showSaveQueue by remember { mutableStateOf(false) }
    val playbackSpeed by musicViewModel.playbackSpeed.collectAsStateWithLifecycle()
    var showLyrics by remember { mutableStateOf(false) }
    var showSleepTimerDialog by remember { mutableStateOf(false) }
    var showSongVolume by remember { mutableStateOf(false) }
    val normalizationOn by musicViewModel.isNormalizationEnabled.collectAsStateWithLifecycle()
    var showArtistSelectionSheet by remember { mutableStateOf(false) }
    var showBlacklistPicker by remember { mutableStateOf(false) }
    val romanizeLyrics by musicViewModel.isRomanizedLyricsEnabled.collectAsStateWithLifecycle()
    val sleepTimerRemaining by musicViewModel.sleepTimerRemaining.collectAsStateWithLifecycle()
    val haptic = rememberJukeHaptics()

    var showAddToPlaylistDialog by remember { mutableStateOf<Track?>(null) }
    var showNewPlaylistDialog by remember { mutableStateOf(false) }
    var trackPlaylists by remember {
        mutableStateOf<List<PlaylistEntity>>(emptyList())
    }
    val libraryUiState by libraryViewModel.uiState.collectAsStateWithLifecycle()

    // Fetch playlists for the selected track when dialog opens
    LaunchedEffect(showAddToPlaylistDialog) {
        showAddToPlaylistDialog?.let { track ->
            trackPlaylists = libraryViewModel.getPlaylistsForTrack(track.uuid)
        }
    }

    val configuration = LocalConfiguration.current
    // Smallest side, so a phone turned to landscape (800+ dp wide) does not get the tablet sizes
    val isTablet = configuration.smallestScreenWidthDp >= 600

    val lifecycleOwner = LocalLifecycleOwner.current
    // Poll the position only while playing; paused, one read is enough (no 300 ms wakeups).
    LaunchedEffect(lifecycleOwner, uiState.isPlaying) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            musicViewModel.updateProgress()
            while (uiState.isPlaying) {
                delay(300.milliseconds)
                musicViewModel.updateProgress()
            }
        }
    }

    if (currentTrack == null) {
        if (uiState.isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                PlayerSkeleton()
            }
        } else {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No track playing")
            }
        }
        return
    }

    var romanizedTrack by remember(
        currentTrack.uuid,
        romanizeLyrics,
        currentTrack.syncedLyrics,
        currentTrack.plainLyrics,
        currentTrack.romanizedSyncedLyrics,
        currentTrack.romanizedPlainLyrics
    ) { mutableStateOf<Track?>(null) }

    LaunchedEffect(
        currentTrack.uuid,
        currentTrack.syncedLyrics,
        currentTrack.plainLyrics,
        currentTrack.romanizedSyncedLyrics,
        currentTrack.romanizedPlainLyrics,
        romanizeLyrics
    ) {
        if (!romanizeLyrics) {
            romanizedTrack = null
            return@LaunchedEffect
        }

        // A saved result that still has non-Latin lines came from a failed request: redo it.
        val complete = LyricsRomanizer::isFullyRomanized
        // Failed lines (offline, rate-limited, network blocked in background) are retried a few
        // times; successful lines are cached in memory, so a retry only re-asks for the failures.
        for (attempt in 0..3) {
            if (attempt > 0) delay((5_000L * attempt).milliseconds)
            val romanizedSynced = LyricsRomanizer.current(currentTrack.syncedLyrics, currentTrack.romanizedSyncedLyrics) { LyricsRomanizer.romanizeSyncedLyrics(it) }
            val romanizedPlain = LyricsRomanizer.current(currentTrack.plainLyrics, currentTrack.romanizedPlainLyrics) { LyricsRomanizer.romanizeText(it) }
            romanizedTrack = currentTrack.copy(
                syncedLyrics = romanizedSynced ?: currentTrack.syncedLyrics,
                plainLyrics = romanizedPlain ?: currentTrack.plainLyrics,
                romanizedSyncedLyrics = romanizedSynced,
                romanizedPlainLyrics = romanizedPlain
            )

            val allDone = romanizedSynced?.let(complete) != false && romanizedPlain?.let(complete) != false
            if (!allDone) continue
            // Only a complete result is saved, so one bad fetch can't stick to the track forever.
            if (romanizedSynced != currentTrack.romanizedSyncedLyrics ||
                romanizedPlain != currentTrack.romanizedPlainLyrics
            ) {
                musicViewModel.persistRomanizedLyrics(
                    track = currentTrack,
                    romanizedSyncedLyrics = romanizedSynced,
                    romanizedPlainLyrics = romanizedPlain
                )
            }
            break
        }
    }

    // The romanized copy is built only when the lyrics change, so it carries the offset from back
    // then; the saved offset always comes from the live track.
    val displayTrack = if (romanizeLyrics) romanizedTrack?.copy(lyricsOffsetMs = currentTrack.lyricsOffsetMs) ?: currentTrack else currentTrack

    // The host owns expansion so artwork and player share one coordinate space.
    Box(Modifier.fillMaxSize()) {
        // The player is its own glass world: its glass samples the player's backdrop (artwork and
        // gradient), never the app behind it, and every surface gets the boosted recipe.
        val playerHaze = remember { dev.chrisbanes.haze.HazeState() }
        JUKETheme(darkTheme = true, extractedColors = uiState.extractedColors) {
        androidx.compose.runtime.CompositionLocalProvider(
            com.example.juke.ui.theme.LocalHazeState provides (if (stagePlayer) playerHaze else com.example.juke.ui.theme.LocalHazeState.current),
            com.example.juke.ui.theme.LocalGlassBoost provides stagePlayer,
        ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (stagePlayer) ArtBackdrop(
                uiState.extractedColors, stage,
                // Fade before hazeSource: the player's glass keeps sampling the full backdrop.
                Modifier.playerBackdrop().hazeSource(playerHaze, zIndex = -1f),
                artwork = currentTrack.thumbnailUri
            )
            // Plain black backdrop; the artwork is the only color on the screen.
            else Box(Modifier.fillMaxSize().playerBackdrop().background(GlassBackdrop.color(isGlassDark())))
            // Content — fully responsive, adapts to screen height
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
            ) {
                val screenH = maxHeight
                // Wider than tall: a phone on its side. The portrait column would leave the artwork no height.
                val landscape = maxWidth > maxHeight
                // Scale breakpoints: tight (<640dp), normal (640-800dp), large (>800dp)
                val isCompact = screenH < 640.dp
                val spacerSm = if (isCompact) 8.dp else if (screenH < 800.dp) 16.dp else 24.dp
                val actionIconSize = if (isCompact) 18.dp else 24.dp
                val actionBtnSize = 48.dp
                // Fixed sizes for the bottom bar so they never shrink too small
                val actionBarIconSize = if (isCompact) 26.dp else 32.dp
                val ctrlPlaySize = if (isCompact) 60.dp else if (isTablet) 88.dp else 72.dp
                val ctrlBtnSize = if (isCompact) 48.dp else if (isTablet) 72.dp else 56.dp
                val ctrlIconSize = if (isCompact) 28.dp else if (isTablet) 56.dp else 40.dp
                val ctrlSmallIconSize = if (isCompact) 18.dp else if (isTablet) 32.dp else 24.dp
                val titleStyle =
                    if (isCompact) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium
                val subtitleStyle =
                    if (isCompact) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleMedium
                // Keep a safe bottom padding to avoid nav bar overlap
                val bottomPadding = if (isCompact) 16.dp else 24.dp

                @Composable
                fun Header(title: String = "Now Playing", extraAction: (@Composable () -> Unit)? = null) = PlayerHeader(
                    modifier = Modifier.playerStage(0.55f, 0.8f, 12.dp),
                    title = title,
                    playingFrom = playingFrom.takeIf { title == "Now Playing" },
                    onOpenPlayingFrom = { playingFrom?.let(onOpenPlayingFrom) },
                    extraAction = extraAction,
                    onDismiss = onDismiss,
                    onShowSleepTimer = { showSleepTimerDialog = true },
                    onNavigateToAlbum = {
                        if (currentTrack.albumSpotifyId != null) onNavigateToAlbum(
                            currentTrack.albumSpotifyId
                        )
                    },
                    onRefreshLyrics = { musicViewModel.refreshLyrics(currentTrack) },
                    onRefetchSong = { musicViewModel.refetchTrack(currentTrack) },
                    canRefetchSong = currentTrack.spotifyId != null,
                    onSongVolume = if (normalizationOn) ({ showSongVolume = true }) else null,
                    onToggleRomanizedLyrics = { musicViewModel.toggleRomanizedLyrics() },
                    isRomanizedLyricsEnabled = romanizeLyrics,
                    showMenuOption = true,
                    isAlbumAvailable = currentTrack.albumSpotifyId != null,
                    currentArtist = currentTrack.artist,
                    onShowBlacklistPicker = { showBlacklistPicker = true },
                    playbackSpeed = playbackSpeed,
                    onCycleSpeed = { musicViewModel.cyclePlaybackSpeed() },
                    onSaveQueue = { showSaveQueue = true },
                    onShare = currentTrack.spotifyId?.let { id -> { onShareTrack(id) } }
                )

                // In a Jam the artwork swipes through (and Up next shows) the room's queue, not this phone's
                val jamNow by com.example.juke.jam.JamSession.state.collectAsStateWithLifecycle()
                val roomQueue = remember(jamNow.queue) { jamNow.queue.map { it.toTrack() } }
                val roomIndex = jamNow.playback?.itemId?.let { id -> jamNow.queue.indexOfFirst { it.id == id } }?.takeIf { it >= 0 }
                val showRoom = jamNow.active && roomQueue.isNotEmpty() && roomIndex != null

                val synced = displayTrack.syncedLyrics?.takeIf { it.isNotBlank() }

                @Composable
                fun StageHeader() {
                        Header(
                            title = when (stage) {
                                PlayerStage.Art -> if (jamNow.active) "Jam ${jamNow.code ?: ""}".trim() else "Now Playing"
                                PlayerStage.Lyrics -> "Lyrics"
                                PlayerStage.Queue -> "Up next"
                                PlayerStage.Mix -> "Mix"
                            },
                            extraAction = if (stage == PlayerStage.Lyrics && !displayTrack.syncedLyrics.isNullOrBlank()) {
                                {
                                    IconButton(onClick = { haptic.click(); lyricsSyncOpen = !lyricsSyncOpen }) {
                                        Icon(
                                            JukeIcons.Equalizer,
                                            contentDescription = "Adjust lyrics timing",
                                            tint = if (lyricsSyncOpen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            } else null
                        )
                }

                @Composable
                fun TitleBlock() {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = currentTrack.title,
                                                style = titleStyle.copy(fontWeight = FontWeight.Bold, fontSize = if (isCompact) 20.sp else 24.sp),
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 2,
                                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = currentTrack.artist,
                                                style = subtitleStyle,
                                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                                                maxLines = 1,
                                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                                modifier = Modifier.clickable {
                                                    val ids = currentTrack.artistSpotifyIds
                                                    if (!ids.isNullOrEmpty()) {
                                                        if (ids.size == 1) onNavigateToArtist(ids[0])
                                                        else showArtistSelectionSheet = true
                                                    }
                                                }
                                            )
                                        }
                                        if (currentTrack.isStream) {
                                            IconButton(onClick = { musicViewModel.promoteTrackToDownload(currentTrack) }) {
                                                Icon(JukeIcons.Download, "Download", tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f))
                                            }
                                        }
                                        IconButton(onClick = { showAddToPlaylistDialog = currentTrack }) {
                                            Icon(JukeIcons.AddCircle, "Add to Playlist", tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f))
                                        }
                                        IconButton(onClick = { haptic.confirm(); musicViewModel.toggleFavorite(currentTrack) }) {
                                            Icon(
                                                imageVector = if (currentTrack.isFavourite) JukeIcons.HeartSelected else JukeIcons.Heart,
                                                contentDescription = if (currentTrack.isFavourite) "Unfavorite" else "Favorite",
                                                tint = if (currentTrack.isFavourite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                    }
                }

                /** The stage under the header: artwork (with the title under it in portrait), lyrics, the queue or the mix. */
                @Composable
                fun StageBody(shown: PlayerStage, landscape: Boolean) {
                    if (shown == PlayerStage.Art) {
                        Column(Modifier.fillMaxSize()) {
                                    ArtSlot(
                                        hasTicker = synced != null && !landscape,
                                        modifier = Modifier.weight(1f),
                                        artwork = { m ->
                                            Box(m) {
                                                PlayerArtwork(
                                                    queue = if (showRoom) roomQueue else uiState.queue,
                                                    queueIndex = if (showRoom) roomIndex else uiState.queueIndex,
                                                    currentTrack = displayTrack,
                                                    currentPosition = positionNow,
                                                    showLyrics = false,
                                                    musicViewModel = musicViewModel,
                                                    isTablet = isTablet,
                                                    onToggleLyrics = { stage = PlayerStage.Lyrics }
                                                )
                                            }
                                        },
                                        ticker = { m ->
                                            if (synced != null) LyricTicker(
                                                syncedLyrics = synced,
                                                offsetMs = displayTrack.lyricsOffsetMs,
                                                position = positionNow,
                                                playing = uiState.isPlaying,
                                                onOpen = { haptic.click(); stage = PlayerStage.Lyrics },
                                                modifier = m
                                            )
                                        }
                                    )
                            if (!landscape) {
                                Spacer(Modifier.height(spacerSm))
                                TitleBlock()
                            }
                        }
                    } else {
                                Column(Modifier.fillMaxSize()) {
                                    StageMiniHeader(
                                        track = currentTrack,
                                        onOpenArt = { stage = PlayerStage.Art },
                                        onFavourite = { haptic.confirm(); musicViewModel.toggleFavorite(currentTrack) }
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    Box(Modifier.weight(1f).fillMaxWidth()) {
                                        when (shown) {
                                            PlayerStage.Lyrics -> com.example.juke.ui.components.player.LyricsOverlay(
                                                currentTrack = displayTrack,
                                                currentPosition = positionNow,
                                                musicViewModel = musicViewModel,
                                                isTablet = isTablet,
                                                onDismiss = { stage = PlayerStage.Art },
                                                embedded = true,
                                                syncOpen = lyricsSyncOpen,
                                                onSyncOpenChange = { lyricsSyncOpen = it }
                                            )
                                            PlayerStage.Queue -> QueueContent(currentTrack, uiState, musicViewModel, embedded = true, onClose = { stage = PlayerStage.Art })
                                            PlayerStage.Mix -> {
                                                val preview by musicViewModel.mixPreview.collectAsStateWithLifecycle()
                                                val mixQueueing by musicViewModel.mixQueueing.collectAsStateWithLifecycle()
                                                // Build the mix while the tab is open (and again when the song changes).
                                                LaunchedEffect(currentTrack.uuid, jamNow.active) {
                                                    if (!jamNow.active) musicViewModel.loadMixPreview()
                                                }
                                                MixStage(
                                                    track = currentTrack,
                                                    preview = if (jamNow.active) MusicViewModel.MixPreviewState.Idle else preview,
                                                    onStartMix = {
                                                        haptic.confirm()
                                                        musicViewModel.startMix()
                                                        stage = PlayerStage.Queue
                                                    },
                                                    onPlayPicked = { id ->
                                                        haptic.confirm()
                                                        musicViewModel.startMix(playId = id)
                                                        stage = PlayerStage.Queue
                                                    },
                                                    onQueue = { songs, next ->
                                                        haptic.confirm()
                                                        musicViewModel.queueFeedSongs(songs, next)
                                                    },
                                                    queueing = mixQueueing,
                                                    songMenu = { song, open, close ->
                                                        com.example.juke.ui.components.FeedSongMenu(open, close, song, musicViewModel)
                                                    }
                                                )
                                            }
                                            PlayerStage.Art -> Unit
                                        }
                                    }
                                }
                    }
                }

                if (stagePlayer && landscape) {
                    // Two panes: the artwork (or lyrics, queue, mix) takes the height on the left; the title,
                    // progress, controls and dock sit on the right, so nothing is squeezed into a short column.
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 24.dp)
                            .padding(bottom = 8.dp)
                    ) {
                        StageHeader()
                        Spacer(Modifier.height(spacerSm))
                        Row(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(32.dp)
                        ) {
                            StageSwitcher(stage, Modifier.weight(1f).fillMaxHeight()) { shown -> StageBody(shown, landscape = true) }
                            Column(
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                                verticalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column {
                                    if (stage == PlayerStage.Art) {
                                        TitleBlock()
                                        if (synced != null) {
                                            Spacer(Modifier.height(spacerSm))
                                            LyricTicker(
                                                syncedLyrics = synced,
                                                offsetMs = displayTrack.lyricsOffsetMs,
                                                position = positionNow,
                                                playing = uiState.isPlaying,
                                                onOpen = { haptic.click(); stage = PlayerStage.Lyrics }
                                            )
                                        }
                                    }
                                }
                                Column {
                                    Box(Modifier.playerStage(0.58f, 0.86f)) {
                                        PlayerProgress(
                                            position = positionNow,
                                            uiState = uiState,
                                            musicViewModel = musicViewModel,
                                            showRemaining = true,
                                            thumbSize = 16.dp
                                        )
                                    }
                                    Box(Modifier.playerStage(0.64f, 0.92f)) {
                                        PlayerControls(
                                            uiState = uiState,
                                            musicViewModel = musicViewModel,
                                            isLarge = isTablet,
                                            playButtonSize = ctrlPlaySize,
                                            buttonSize = ctrlBtnSize,
                                            iconSize = ctrlIconSize,
                                            smallIconSize = ctrlSmallIconSize
                                        )
                                    }
                                    Spacer(Modifier.height(spacerSm))
                                    StageDock(
                                        stage = stage,
                                        onSelect = { haptic.click(); lyricsSyncOpen = false; stage = it },
                                        modifier = Modifier.playerStage(0.72f, 1f)
                                    )
                                }
                            }
                        }
                    }
                } else if (stagePlayer) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 24.dp)
                            .padding(bottom = 12.dp)
                    ) {
                        StageHeader()
                        Spacer(Modifier.height(spacerSm))

                        StageSwitcher(stage, Modifier.weight(1f).fillMaxWidth()) { shown -> StageBody(shown, landscape = false) }

                        Spacer(Modifier.height(spacerSm))
                        Box(Modifier.playerStage(0.58f, 0.86f)) {
                            PlayerProgress(
                                position = positionNow,
                                uiState = uiState,
                                musicViewModel = musicViewModel,
                                showRemaining = true,
                                thumbSize = 16.dp
                            )
                        }
                        Box(Modifier.playerStage(0.64f, 0.92f)) {
                            PlayerControls(
                                uiState = uiState,
                                musicViewModel = musicViewModel,
                                isLarge = isTablet,
                                playButtonSize = ctrlPlaySize,
                                buttonSize = ctrlBtnSize,
                                iconSize = ctrlIconSize,
                                smallIconSize = ctrlSmallIconSize
                            )
                        }
                        Spacer(Modifier.height(spacerSm))
                        StageDock(
                            stage = stage,
                            onSelect = { haptic.click(); lyricsSyncOpen = false; stage = it },
                            modifier = Modifier.playerStage(0.72f, 1f)
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        // Header
                        PlayerHeader(
                            modifier = Modifier.playerStage(0.55f, 0.8f, 12.dp),
                            playingFrom = playingFrom,
                            onOpenPlayingFrom = { playingFrom?.let(onOpenPlayingFrom) },
                            onDismiss = onDismiss,
                            onShowSleepTimer = { showSleepTimerDialog = true },
                            onNavigateToAlbum = {
                                if (currentTrack.albumSpotifyId != null) onNavigateToAlbum(
                                    currentTrack.albumSpotifyId
                                )
                            },
                            onRefreshLyrics = { musicViewModel.refreshLyrics(currentTrack) },
                            onRefetchSong = { musicViewModel.refetchTrack(currentTrack) },
                            canRefetchSong = currentTrack.spotifyId != null,
                            onSongVolume = if (normalizationOn) ({ showSongVolume = true }) else null,
                            onToggleRomanizedLyrics = { musicViewModel.toggleRomanizedLyrics() },
                            isRomanizedLyricsEnabled = romanizeLyrics,
                            showMenuOption = true,
                            isAlbumAvailable = currentTrack.albumSpotifyId != null,
                            currentArtist = currentTrack.artist,
                            onShowBlacklistPicker = { showBlacklistPicker = true },
                            playbackSpeed = playbackSpeed,
                            onCycleSpeed = { musicViewModel.cyclePlaybackSpeed() },
                            onSaveQueue = { showSaveQueue = true }
                        )
    
                        Spacer(modifier = Modifier.height(spacerSm))
    
                        // Artwork — fills a portion of screen height. The art is square, so a tall slot
                        // leaves slack. With synced lyrics the art moves up a little and the rest of the
                        // slack, between art and title, carries the current line. Without them (or with
                        // too little room) the art stays centred as before.
                        // 0 = artwork, 1 = lyrics. The card grows into the lyrics and shrinks back to
                        // the artwork over this, so the switch is one motion and nothing jumps.
                        val lyricsShown by androidx.compose.animation.core.animateFloatAsState(
                            targetValue = if (showLyrics) 1f else 0f,
                            animationSpec = androidx.compose.animation.core.tween(320, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                            label = "lyricsShown"
                        )
                        BoxWithConstraints(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .padding(vertical = 8.dp * (1f - lyricsShown))
                        ) {
                            val slack = maxHeight - maxWidth
                            val syncedLyrics = displayTrack.syncedLyrics?.takeIf { it.isNotBlank() }
                            // 40dp fits one line. The old 56dp cut-off hid the strip on phones that landed
                            // just under it (54.6dp of slack at 1080x2400, 378dpi).
                            val lineStrip = !showLyrics && syncedLyrics != null && slack >= 40.dp
                            // The artwork is a square: full width with the line strip under it, else centred.
                            val side = if (lineStrip) maxWidth else minOf(maxWidth, maxHeight)
                            // The strip keeps 48dp (two lines) before the artwork takes any slack above it.
                            val top = if (lineStrip) (slack - 48.dp).coerceIn(0.dp, slack * 0.25f) else (maxHeight - side) / 2
                            val cardWidth = side + (maxWidth - side) * lyricsShown
                            val cardHeight = side + (maxHeight - side) * lyricsShown
                            Column(Modifier.fillMaxSize()) {
                                Spacer(Modifier.height(top * (1f - lyricsShown)))
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.CenterHorizontally)
                                        .size(cardWidth, cardHeight),
                                    contentAlignment = Alignment.Center
                                ) {
                                    // In a Jam the artwork swipes through the room's queue, not this phone's one-song queue
                                    val jamNow by com.example.juke.jam.JamSession.state.collectAsStateWithLifecycle()
                                    val roomQueue = remember(jamNow.queue) { jamNow.queue.map { it.toTrack() } }
                                    val roomIndex = jamNow.playback?.itemId?.let { id -> jamNow.queue.indexOfFirst { it.id == id } }?.takeIf { it >= 0 }
                                    val showRoom = jamNow.active && roomQueue.isNotEmpty() && roomIndex != null
                                    PlayerArtwork(
                                        queue = if (showRoom) roomQueue else uiState.queue,
                                        queueIndex = if (showRoom) roomIndex else uiState.queueIndex,
                                        currentTrack = displayTrack,
                                        currentPosition = positionNow,
                                        showLyrics = showLyrics,
                                        musicViewModel = musicViewModel,
                                        isTablet = isTablet,
                                        onToggleLyrics = { showLyrics = !showLyrics }
                                    )
                                }
                                if (lineStrip) {
                                    CurrentLyricLine(
                                        syncedLyrics = syncedLyrics,
                                        offsetMs = displayTrack.lyricsOffsetMs,
                                        position = positionNow,
                                        playing = uiState.isPlaying,
                                        onOpen = { showLyrics = true },
                                        // comes in as the card shrinks back to the artwork
                                        modifier = Modifier.weight(1f).clipToBounds().graphicsLayer { alpha = 1f - lyricsShown }
                                    )
                                }
                            }
                        }
    
                        Spacer(modifier = Modifier.height(spacerSm))
    
                        // Track Info & Action icons
                        Row(
                            modifier = Modifier.fillMaxWidth().playerStage(0.5f, 0.78f),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = currentTrack.title,
                                    style = titleStyle.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    modifier = Modifier.basicMarquee()
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = currentTrack.artist,
                                    style = subtitleStyle,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                                    maxLines = 1,
                                    modifier = Modifier
                                        .basicMarquee()
                                        .clickable {
                                            val ids = currentTrack.artistSpotifyIds
                                            if (!ids.isNullOrEmpty()) {
                                                if (ids.size == 1) onNavigateToArtist(ids[0])
                                                else showArtistSelectionSheet = true
                                            }
                                        }
                                )
                            }
    
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (currentTrack.isStream) {
                                    IconButton(
                                        onClick = { musicViewModel.promoteTrackToDownload(currentTrack) },
                                        modifier = Modifier.size(actionBtnSize)
                                    ) {
                                        Icon(
                                            imageVector = JukeIcons.Download,
                                            contentDescription = "Download",
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(actionIconSize)
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { showAddToPlaylistDialog = currentTrack },
                                    modifier = Modifier.size(actionBtnSize)
                                ) {
                                    Icon(
                                        imageVector = JukeIcons.AddCircle,
                                        contentDescription = "Add to Playlist",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(actionIconSize)
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        haptic.confirm()
                                        musicViewModel.toggleFavorite(currentTrack)
                                    },
                                    modifier = Modifier.size(actionBtnSize)
                                ) {
                                    Icon(
                                        imageVector = if (currentTrack.isFavourite) JukeIcons.HeartSelected else JukeIcons.Heart,
                                        contentDescription = if (currentTrack.isFavourite) "Unfavorite" else "Favorite",
                                        tint = if (currentTrack.isFavourite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(actionIconSize)
                                    )
                                }
                            }
                        }
    
                        Spacer(modifier = Modifier.height(spacerSm))
    
                        // Progress
                        Box(Modifier.playerStage(0.58f, 0.86f)) {
                            PlayerProgress(
                                position = positionNow,
                                uiState = uiState,
                                musicViewModel = musicViewModel
                            )
                        }
    
                        Spacer(modifier = Modifier.height(spacerSm))
    
                        // Controls
                        Box(Modifier.playerStage(0.64f, 0.92f)) {
                            PlayerControls(
                                uiState = uiState,
                                musicViewModel = musicViewModel,
                                isLarge = isTablet,
                                playButtonSize = ctrlPlaySize,
                                buttonSize = ctrlBtnSize,
                                iconSize = ctrlIconSize,
                                smallIconSize = ctrlSmallIconSize
                            )
                        }
    
                        Spacer(modifier = Modifier.height(spacerSm))
    
                        // Bottom actions: bare icons, no container
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .playerStage(0.72f, 1f)
                                .padding(bottom = bottomPadding)
                                .pointerInput(Unit) {
                                    detectDragGestures { change, dragAmount ->
                                        change.consume()
                                        if (dragAmount.y < -50) showQueue = true
                                    }
                                },
                            horizontalArrangement = Arrangement.SpaceEvenly
                        ) {
                            PlayerAction(
                                icon = rememberVectorPainter(JukeIcons.Lyrics),
                                label = "Lyrics",
                                active = showLyrics,
                                iconSize = actionBarIconSize
                            ) { haptic.click(); showLyrics = !showLyrics }
                            PlayerAction(
                                icon = rememberVectorPainter(JukeIcons.List),
                                label = "Queue",
                                iconSize = actionBarIconSize
                            ) { haptic.click(); showQueue = true }
                            PlayerAction(
                                icon = painterResource(id = R.drawable.baseline_mix),
                                label = "Mix",
                                iconSize = actionBarIconSize
                            ) { haptic.click(); musicViewModel.startRadio() }
                            if (currentTrack.spotifyId != null) {
                                PlayerAction(
                                    icon = rememberVectorPainter(JukeIcons.Share),
                                    label = "Share",
                                    iconSize = actionBarIconSize
                                ) { haptic.click(); onShareTrack(currentTrack.spotifyId) }
                            }
                        }
                    }
                }
            }
        }
        }
        }
    }

    // Save the queue from the player's menu (same dialog as the Up Next header button).
    if (showSaveQueue) {
        val pendingToSave by musicViewModel.pendingSongs.collectAsStateWithLifecycle()
        com.example.juke.ui.components.player.SaveQueueDialog(
            initialName = remember { musicViewModel.suggestedQueuePlaylistName() },
            readyCount = uiState.queue.distinctBy { it.uuid }.size,
            waitingCount = pendingToSave.size,
            onDismiss = { showSaveQueue = false },
            onSave = { name, includeWaiting ->
                showSaveQueue = false
                musicViewModel.saveQueueAsPlaylist(name, includeWaiting)
            }
        )
    }

    // Queue Sheet
    if (showQueue) {
        GlassModalBottomSheet(
            onDismissRequest = { showQueue = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            modifier = Modifier.fillMaxSize(),
            showHandle = false
        ) {
            QueueContent(currentTrack, uiState, musicViewModel, embedded = false, onClose = { showQueue = false })
        }
    }

    // Artist Selection Sheet
    if (showArtistSelectionSheet) {
        GlassModalBottomSheet(
            onDismissRequest = { showArtistSelectionSheet = false },
            sheetState = rememberModalBottomSheetState()
        ) {
            ArtistSelectionContent(
                currentTrack = currentTrack,
                onArtistSelected = { id ->
                    showArtistSelectionSheet = false
                    onNavigateToArtist(id)
                }
            )
        }
    }

    // Sleep Timer Dialog
    if (showSongVolume) {
        val songId = currentTrack.uuid
        var db by remember(songId) { mutableFloatStateOf(musicViewModel.songOffsetDb(songId)) }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showSongVolume = false },
            title = { Text("Song Volume") },
            text = {
                Column {
                    Text(
                        "Adjust this song on top of normalization: %+.1f dB".format(db),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Slider(
                        value = db,
                        onValueChange = { db = kotlin.math.round(it * 2f) / 2f },
                        onValueChangeFinished = { musicViewModel.setSongOffsetDb(songId, db) },
                        valueRange = -6f..6f,
                        steps = 23
                    )
                }
            },
            confirmButton = { TextButton(onClick = { showSongVolume = false }) { Text("Done") } },
            dismissButton = {
                TextButton(onClick = { db = 0f; musicViewModel.setSongOffsetDb(songId, 0f) }) { Text("Reset") }
            }
        )
    }

    if (showSleepTimerDialog) {
        SleepTimerDialog(
            currentTimerRemaining = sleepTimerRemaining,
            onDismiss = { showSleepTimerDialog = false },
            onSetTimer = { minutes ->
                if (minutes > 0) musicViewModel.startSleepTimer(minutes)
                else musicViewModel.cancelSleepTimer()
                showSleepTimerDialog = false
            },
            onCancelTimer = {
                musicViewModel.cancelSleepTimer()
                showSleepTimerDialog = false
            }
        )
    }

    showAddToPlaylistDialog?.let { track ->
        AddToPlaylistDialog(
            playlists = libraryUiState.playlists, // Use playlists from LibraryViewModel state
            tracks = listOf(track),
            trackPlaylists = trackPlaylists,
            onDismiss = {
                showAddToPlaylistDialog = null
                trackPlaylists = emptyList()
            },
            onAddToPlaylist = { playlist ->
                coroutineScope.launch {
                    libraryViewModel.addToPlaylist(playlist, track)
                    // Refresh list of playlists for this track
                    trackPlaylists = libraryViewModel.getPlaylistsForTrack(track.uuid)
                }
            },
            onRemoveFromPlaylist = { playlist ->
                coroutineScope.launch {
                    libraryViewModel.removeFromPlaylist(playlist, track)
                    // Refresh list of playlists for this track
                    trackPlaylists = libraryViewModel.getPlaylistsForTrack(track.uuid)
                }
            },
            onCreatePlaylist = { showNewPlaylistDialog = true }
        )
    }

    if (showNewPlaylistDialog) {
        CreatePlaylistDialog(
            onDismiss = { showNewPlaylistDialog = false },
            onCreate = { name ->
                libraryViewModel.createPlaylist(name)
                showNewPlaylistDialog = false
            }
        )
    }

    // Blacklist Artist Picker Dialog
    if (showBlacklistPicker) {
        BlacklistPickerDialog(
            artistString = currentTrack.artist,
            onDismiss = { showBlacklistPicker = false }
        )
    }
}

/** Up next, in its own sheet (desktop) or in the phone player's stage. In a Jam the queue is the room's. */
@Composable
private fun QueueContent(
    currentTrack: Track,
    uiState: com.example.juke.viewmodels.MusicUiState,
    musicViewModel: MusicViewModel,
    embedded: Boolean,
    onClose: () -> Unit
) {
    val rec by musicViewModel.recStatus.collectAsStateWithLifecycle()
    val pending by musicViewModel.pendingSongs.collectAsStateWithLifecycle()
    val heldNext by musicViewModel.heldNextSongs.collectAsStateWithLifecycle()
    // In a Jam the queue is the room's: shown from it, and every edit goes to it
    val jam by com.example.juke.jam.JamSession.state.collectAsStateWithLifecycle()
    val inJam = jam.active
    val jamQueue = remember(jam.queue) { jam.queue.map { it.toTrack() } }
    val jamIndex = jam.playback?.itemId?.let { id -> jam.queue.indexOfFirst { it.id == id } }?.takeIf { it >= 0 } ?: 0
    QueueBottomSheetContent(
        statusText = when {
            inJam -> "Jam ${jam.code ?: ""} · everyone hears this queue"
            rec.resolving > 0 -> "Loading next songs… (${rec.resolving})"
            else -> null
        },
        pending = if (inJam) emptyList() else pending,
        onPlayPending = { id -> musicViewModel.playPendingSong(id) },
        onRemovePending = { id -> musicViewModel.removePendingSong(id) },
        heldNext = if (inJam) emptyList() else heldNext,
        onPlayNextCopy = { track -> musicViewModel.playNextCopy(track) },
        onPlayNextPending = { id -> musicViewModel.playNextPending(id) },
        currentTrack = currentTrack,
        queue = if (inJam) jamQueue else uiState.queue,
        queueIndex = if (inJam) jamIndex else uiState.queueIndex,
        uiState = uiState,
        onClose = onClose,
        onMoveTrack = { from, to ->
            if (inJam) com.example.juke.jam.JamControls.move(from, to) else musicViewModel.moveInQueue(from, to)
        },
        onRemoveTrack = { id, index ->
            if (inJam) com.example.juke.jam.JamSession.remove(id) else musicViewModel.removeFromQueue(id, index)
        },
        onPlayTrack = { track, index ->
            if (inJam) com.example.juke.jam.JamSession.play(track.uuid) else musicViewModel.playTrackFromQueue(track, index)
        },
        // These rewrite this phone's own queue, which in a Jam is the room's
        onShuffleUpcoming = { if (!inJam) musicViewModel.applyQueueTool(MusicViewModel.QueueTool.SHUFFLE_UPCOMING) },
        onSortUpcoming = { if (!inJam) musicViewModel.applyQueueTool(MusicViewModel.QueueTool.SORT_UPCOMING) },
        onClearPlayed = { if (!inJam) musicViewModel.applyQueueTool(MusicViewModel.QueueTool.CLEAR_PLAYED) },
        onSaveAsPlaylist = { name, includeWaiting -> if (!inJam) musicViewModel.saveQueueAsPlaylist(name, includeWaiting) },
        suggestedPlaylistName = { musicViewModel.suggestedQueuePlaylistName() },
        embedded = embedded
    )
}

@Composable
fun PlayerHeader(
    modifier: Modifier = Modifier,
    onDismiss: () -> Unit,
    onShowSleepTimer: () -> Unit,
    onNavigateToAlbum: () -> Unit,
    onRefreshLyrics: () -> Unit,
    onRefetchSong: () -> Unit = {},
    canRefetchSong: Boolean = false,
    /** Per-song volume (shown while volume normalization is on). */
    onSongVolume: (() -> Unit)? = null,
    onToggleRomanizedLyrics: () -> Unit,
    isRomanizedLyricsEnabled: Boolean,
    showMenuOption: Boolean,
    isAlbumAvailable: Boolean,
    currentArtist: String = "",
    onShowBlacklistPicker: () -> Unit = {},
    playbackSpeed: Float = 1f,
    onCycleSpeed: () -> Unit = {},
    onSaveQueue: () -> Unit = {},
    title: String = "Now Playing",
    /** Shown left of the menu button, e.g. the lyrics timing toggle. */
    extraAction: (@Composable () -> Unit)? = null,
    /** When set, Share moves into the menu. */
    onShare: (() -> Unit)? = null,
    /** Replaces the title with "Playing from <list>", which opens the list. */
    playingFrom: com.example.juke.viewmodels.PlayContext? = null,
    onOpenPlayingFrom: () -> Unit = {}
) {
    val context = LocalContext.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            GlassIconButton(onClick = onDismiss, contentDescription = "Close") {
                Icon(
                    imageVector = JukeIcons.ChevronDown,
                    contentDescription = null,
                    modifier = Modifier.size(28.dp)
                )
            }

            Spacer(Modifier.weight(1f))
            if (extraAction != null) extraAction()
            if (showMenuOption) {
                var showMenu by remember { mutableStateOf(false) }
                Box {
                    GlassIconButton(onClick = { showMenu = true }, contentDescription = "Menu") {
                        Icon(JukeIcons.More, contentDescription = null)
                    }
                    DropdownMenu(
                        expanded = showMenu,
                        onDismissRequest = { showMenu = false },
                        shape = GlassShapes.Control,
                        containerColor = glassSheetColor(),
                        tonalElevation = 0.dp,
                        shadowElevation = 12.dp
                    ) {
                        DropdownMenuItem(
                            text = { Text("Speed ${if (playbackSpeed % 1f == 0f) playbackSpeed.toInt().toString() else playbackSpeed.toString()}×") },
                            leadingIcon = {
                                Icon(Icons.Outlined.Speed, contentDescription = null)
                            },
                            onClick = onCycleSpeed
                        )
                        if (onShare != null) DropdownMenuItem(
                            text = { Text("Share") },
                            leadingIcon = { Icon(JukeIcons.Share, contentDescription = null) },
                            onClick = {
                                showMenu = false
                                onShare()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Sleep Timer") },
                            leadingIcon = {
                                Icon(Icons.Outlined.Timer, contentDescription = null)
                            },
                            onClick = {
                                showMenu = false
                                onShowSleepTimer()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Save queue as playlist") },
                            leadingIcon = {
                                Icon(JukeIcons.PlaylistAdd, contentDescription = null)
                            },
                            onClick = {
                                showMenu = false
                                onSaveQueue()
                            }
                        )
                        if (isAlbumAvailable) {
                            DropdownMenuItem(
                                text = { Text("Go to Album") },
                                leadingIcon = {
                                    Icon(JukeIcons.Album, contentDescription = null)
                                },
                                onClick = {
                                    showMenu = false
                                    onNavigateToAlbum()
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Refresh Lyrics") },
                            leadingIcon = {
                                Icon(JukeIcons.Refresh, contentDescription = null)
                            },
                            onClick = {
                                showMenu = false
                                onRefreshLyrics()
                            }
                        )
                        if (canRefetchSong) {
                            DropdownMenuItem(
                                text = { Text("Wrong song? Refetch") },
                                leadingIcon = {
                                    Icon(JukeIcons.Refresh, contentDescription = null)
                                },
                                onClick = {
                                    showMenu = false
                                    onRefetchSong()
                                }
                            )
                        }
                        if (onSongVolume != null) {
                            DropdownMenuItem(
                                text = { Text("Song Volume") },
                                leadingIcon = {
                                    Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null)
                                },
                                onClick = {
                                    showMenu = false
                                    onSongVolume()
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = {
                                Text(
                                    if (isRomanizedLyricsEnabled) {
                                        "Romanized Lyrics: On"
                                    } else {
                                        "Romanized Lyrics: Off"
                                    }
                                )
                            },
                            leadingIcon = {
                                Icon(Icons.Outlined.Translate, contentDescription = null)
                            },
                            onClick = {
                                showMenu = false
                                onToggleRomanizedLyrics()
                            }
                        )
                        // Artist Blacklist option
                        if (currentArtist.isNotBlank()) {
                            val hasBlacklisted = remember(currentArtist, showMenu) {
                                BlacklistManager.containsBlacklistedArtist(context, currentArtist)
                            }
                            DropdownMenuItem(
                                text = { Text(if (hasBlacklisted) "Manage Blocked Artists" else "Block Artist") },
                                leadingIcon = {
                                    Icon(
                                        Icons.Outlined.Block,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                },
                                onClick = {
                                    showMenu = false
                                    onShowBlacklistPicker()
                                }
                            )
                        }
                    }
                }
            } else {
                Spacer(modifier = Modifier.size(48.dp))
            }
        }
        if (playingFrom != null) {
            Column(
                Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 56.dp)
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                    .clickable(onClickLabel = "Open ${playingFrom.name}", onClick = onOpenPlayingFrom)
                    .padding(vertical = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    "Playing from ${playingFrom.kind.label}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                    maxLines = 1
                )
                Text(
                    playingFrom.name,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
            }
        } else Text(
            title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f),
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.align(Alignment.Center).padding(horizontal = 56.dp)
        )
    }
}

@Composable
fun ArtistSelectionContent(
    currentTrack: Track,
    onArtistSelected: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 32.dp)
    ) {
        Text(
            text = "Select Artist",
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp)
        )

        val artistNames =
            remember(currentTrack.artist) { currentTrack.artist.split(", ").map { it.trim() } }
        val ids = currentTrack.artistSpotifyIds ?: emptyList()

        ids.forEachIndexed { index, id ->
            val name = artistNames.getOrElse(index) { "Artist ${index + 1}" }
            ListItem(
                headlineContent = { Text(name) },
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onArtistSelected(id) }
            )
        }
    }
}

@Composable
fun SleepTimerDialog(
    currentTimerRemaining: Long?,
    onDismiss: () -> Unit,
    onSetTimer: (Int) -> Unit,
    onCancelTimer: () -> Unit
) {
    var sliderValue by remember {
        mutableFloatStateOf(currentTimerRemaining?.let { it / 60000f } ?: 0f)
    }

    GlassAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sleep Timer") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (currentTimerRemaining != null) {
                    val minutes = (currentTimerRemaining / 1000 / 60).toInt()
                    val seconds = ((currentTimerRemaining / 1000) % 60).toInt()

                    GlassCard(
                        modifier = Modifier.fillMaxWidth(),
        accent = MaterialTheme.colorScheme.primaryContainer) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                "Playback will pause in:",
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                String.format(
                                    LocalLocale.current.platformLocale,
                                    "%02d:%02d",
                                    minutes,
                                    seconds
                                ),
                                style = MaterialTheme.typography.headlineMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                } else {
                    Text(
                        if (sliderValue > 0) "${sliderValue.toInt()} minutes" else "Timer off",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center
                    )
                    Slider(
                        value = sliderValue,
                        onValueChange = { sliderValue = it },
                        valueRange = 0f..180f,
                        steps = 179,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            if (currentTimerRemaining != null) {
                TextButton(onClick = onCancelTimer) { Text("Cancel Timer") }
            } else {
                TextButton(
                    onClick = { onSetTimer(sliderValue.toInt()) },
                    enabled = sliderValue > 0
                ) { Text("Set Timer") }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(if (currentTimerRemaining != null) "Close" else "Cancel")
            }
        }
    )
}

@Composable
fun BlacklistPickerDialog(
    artistString: String,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current

    // Parse individual artist names
    val artists = remember(artistString) {
        artistString
            .replace(" feat. ", ", ")
            .replace(" ft. ", ", ")
            .replace(" & ", ", ")
            .replace(" and ", ", ")
            .replace(";", ",")
            .split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    }

    // Track blocked state per artist
    var blockedMap by remember(artistString) {
        mutableStateOf(
            artists.associateWith { name ->
                BlacklistManager.containsBlacklistedArtist(context, name)
            }
        )
    }

    GlassAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Block Artists") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "Blocked artists won't appear in recommendations.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))
                artists.forEach { name ->
                    val isBlocked = blockedMap[name] == true
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 10.dp, horizontal = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = name,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f)
                        )
                        androidx.compose.material3.Switch(
                            checked = isBlocked,
                            onCheckedChange = { checked ->
                                if (checked) {
                                    BlacklistManager.addArtist(context, name)
                                    Toast.makeText(context, "$name blocked", Toast.LENGTH_SHORT)
                                        .show()
                                } else {
                                    BlacklistManager.removeArtist(context, name)
                                    Toast.makeText(context, "$name unblocked", Toast.LENGTH_SHORT)
                                        .show()
                                }
                                blockedMap = blockedMap.toMutableMap().apply {
                                    put(name, checked)
                                }
                            }
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done")
            }
        }
    )
}

@Composable
private fun PlayerAction(
    icon: androidx.compose.ui.graphics.painter.Painter,
    label: String,
    iconSize: androidx.compose.ui.unit.Dp,
    active: Boolean = false,
    onClick: () -> Unit
) {
    val tint = if (active) MaterialTheme.colorScheme.primary
    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .heightIn(min = 48.dp)
            .widthIn(min = 64.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp)
    ) {
        Icon(icon, label, tint = tint, modifier = Modifier.size(iconSize))
        Spacer(Modifier.height(2.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = tint, maxLines = 1)
    }
}
