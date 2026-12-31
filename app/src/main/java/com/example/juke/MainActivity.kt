package com.example.juke

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.ReportDrawnWhen
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.example.juke.network.JukesApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.juke.analytics.AnalyticsManager
import com.example.juke.models.GithubRelease
import com.example.juke.network.SpotifyApi
import com.example.juke.services.UpdateDownloadState
import com.example.juke.services.UpdateManager
import com.example.juke.ui.components.GlassNavBar
import com.example.juke.ui.components.GlassNavItem
import com.example.juke.ui.components.GlassNavRail
import com.example.juke.ui.components.MiniPlayer
import com.example.juke.ui.components.UpdateSheet
import com.example.juke.ui.icons.JukeIcons
import com.example.juke.ui.screens.AlbumDetailScreen
import com.example.juke.ui.screens.ArtistDetailScreen
import com.example.juke.ui.screens.AudioSettingsScreen
import com.example.juke.ui.screens.HomeScreen
import com.example.juke.ui.screens.LibraryScreen
import com.example.juke.ui.screens.PlayerScreen
import com.example.juke.ui.screens.PlaylistDetailScreen
import com.example.juke.ui.screens.SearchScreen
import com.example.juke.ui.components.hiddenUnderPlayer
import com.example.juke.ui.theme.JUKETheme
import com.example.juke.ui.theme.LocalHazeState
import com.example.juke.utils.rememberJukeHaptics
import com.example.juke.viewmodels.AlbumDetailViewModel
import com.example.juke.viewmodels.HomeViewModel
import com.example.juke.viewmodels.MusicViewModel
import com.example.juke.viewmodels.PlaylistDetailViewModel
import com.example.juke.viewmodels.SearchViewModel
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

sealed class Screen(
    val route: String,
    val title: String,
    val filledIcon: @Composable () -> Unit,
    val outlinedIcon: @Composable () -> Unit
) {
    object Home : Screen(
        "home",
        "Home",
        { Icon(JukeIcons.HomeSelected, contentDescription = "Home") },
        { Icon(JukeIcons.Home, contentDescription = "Home") })

    object Search : Screen(
        "search",
        "Search",
        { Icon(JukeIcons.Search, contentDescription = "Search") },
        { Icon(JukeIcons.Search, contentDescription = "Search") })

    object Library : Screen(
        "library",
        "Library",
        {
            Icon(
                imageVector = JukeIcons.LibrarySelected,
                contentDescription = "Library"
            )
        },
        { Icon(imageVector = JukeIcons.Library, contentDescription = "Library") })
}

class MainActivity : ComponentActivity() {

    private val showPlayerOnLaunch = mutableStateOf(false)
    private val resumeOnLaunch = mutableStateOf(false) // opened as "the music app": pick up where playback left off
    private val pendingSpotifyLink = mutableStateOf<String?>(null)
    private val pendingShareId = mutableStateOf<String?>(null)
    private val pendingJamCode = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.example.juke.push.Push.askPermissionOnce(this)

        enableEdgeToEdge()
        ViewModelProvider(this)[HomeViewModel::class.java].preload()
        com.example.juke.ui.theme.GlassPrefs.solid =
            getSharedPreferences("ui_prefs", MODE_PRIVATE).getBoolean("solid_surfaces", false)
        com.example.juke.ambient.AmbientPrefs.enabled =
            getSharedPreferences("ui_prefs", MODE_PRIVATE).getBoolean("ambient_waves", true)

        // Check intent immediately
        handlePlayerIntent(intent)

        // Back into the Jam this phone was in when the app was closed, if it didn't leave it
        com.example.juke.jam.JamSession.resume(applicationContext)

        setContent {
            val musicViewModel: MusicViewModel = viewModel()
            val uiState by musicViewModel.uiState.collectAsStateWithLifecycle()

            JUKETheme(
                extractedColors = uiState.extractedColors
            ) {
                val navController = rememberNavController()
                val activityViewModelProvider = remember(this@MainActivity) {
                    ViewModelProvider(this@MainActivity)
                }

                // Initialize SpotifyApi with saved market code
                LaunchedEffect(Unit) {
                    val savedMarket = musicViewModel.marketCode.value
                    SpotifyApi.setDefaultMarket(savedMarket)
                }
                val context = LocalContext.current
                // Saved, so turning the phone does not close an open player
                var showPlayerModal by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
                var searchFocusTrigger by remember { mutableIntStateOf(0) }
                // No keyboard while the full player is open: drop the search field's focus too, so
                // the IME can't come back over the player.
                val keyboard = LocalSoftwareKeyboardController.current
                val focusManager = LocalFocusManager.current
                LaunchedEffect(showPlayerModal) {
                    if (showPlayerModal) {
                        keyboard?.hide()
                        focusManager.clearFocus(force = true)
                    }
                }

                // --- UPDATE CHECK LOGIC ---
                var updateAvailable by remember { mutableStateOf<GithubRelease?>(null) }
                // Which invitation is up: "account" (not registered), "youtube" (registered, no YouTube Music linked), or none.
                var nudge by remember { mutableStateOf<String?>(null) }
                val updateDownloadState by UpdateManager.downloadState.collectAsStateWithLifecycle()

                LaunchedEffect(Unit) {
                    // Yield the first frame before optional launch work.
                    withFrameNanos { }
                    musicViewModel.startDeferredStartupWork()
                    // PostHog setup is ~90 ms of main-thread work: keep it out of the startup window.
                    launch {
                        delay(1_500.milliseconds)
                        AnalyticsManager.getInstance(context).trackAppOpened()
                        com.example.juke.analytics.DailyReports.uploadPending(context)
                        com.example.juke.report.CrashReporter.sendPending(context.applicationContext)
                    }
                    updateAvailable = UpdateManager.checkForUpdates(context)
                    // Answers to this user's requests: fetched quietly, the lightbulb on Home shows a dot.
                    com.example.juke.report.SupportReplies.refresh(context)
                    // One invitation at most every 3 days, never over an update: register first, then link YouTube Music.
                    val which = when {
                        com.example.juke.account.Account.email.value == null -> "account"
                        com.example.juke.network.JukesApi.session.value == com.example.juke.network.JukesApi.Session.OFF -> "youtube"
                        else -> null
                    }
                    if (updateAvailable == null && which != null && com.example.juke.ui.components.AccountNudge.due(context)) {
                        delay(2_000.milliseconds)
                        if (updateAvailable == null) nudge = which
                    }
                }

                val manualRelease by UpdateManager.manualRelease.collectAsStateWithLifecycle()
                LaunchedEffect(manualRelease) {
                    manualRelease?.let {
                        updateAvailable = it
                        UpdateManager.manualRelease.value = null
                    }
                }

                LaunchedEffect(updateDownloadState) {
                    val errorMessage =
                        (updateDownloadState as? UpdateDownloadState.Error)?.message ?: return@LaunchedEffect
                    Toast.makeText(context, errorMessage, Toast.LENGTH_LONG).show()
                    UpdateManager.clearDownloadState()
                }

                if (updateAvailable != null || updateDownloadState is UpdateDownloadState.Ready) {
                    UpdateSheet(
                        release = updateAvailable,
                        state = updateDownloadState,
                        onStart = { release -> UpdateManager.startUpdateDownload(context, release) },
                        onDismiss = {
                            updateAvailable?.let { if (!it.isCritical) UpdateManager.snooze(context, it) }
                            updateAvailable = null
                            UpdateManager.clearDownloadState()
                        }
                    )
                }
                if (nudge == "account" && com.example.juke.account.Account.email.value == null) {
                    com.example.juke.ui.components.AccountNudgeSheet(
                        onCreate = {
                            com.example.juke.ui.components.AccountNudge.markShown(context)
                            nudge = null
                            navController.navigate("settings") // the account form is its first card
                        },
                        onDismiss = {
                            com.example.juke.ui.components.AccountNudge.markShown(context)
                            nudge = null
                        }
                    )
                }
                if (nudge == "youtube") {
                    com.example.juke.ui.components.YoutubeNudgeSheet(
                        onConnect = {
                            com.example.juke.ui.components.AccountNudge.markShown(context)
                            nudge = null
                            navController.navigate("settings/youtube")
                        },
                        onDismiss = {
                            com.example.juke.ui.components.AccountNudge.markShown(context)
                            nudge = null
                        }
                    )
                }
                // --- END UPDATE CHECK LOGIC ---

                LaunchedEffect(resumeOnLaunch.value) {
                    if (!resumeOnLaunch.value) return@LaunchedEffect
                    resumeOnLaunch.value = false
                    delay(800.milliseconds) // the saved queue loads first
                    val s = musicViewModel.uiState.value
                    if (!s.isPlaying && s.currentTrack != null) musicViewModel.togglePlayPause()
                }
                // Listen for changes to showPlayerOnLaunch
                LaunchedEffect(showPlayerOnLaunch.value) {
                    if (showPlayerOnLaunch.value) {
                        showPlayerModal = true
                        showPlayerOnLaunch.value = false
                    }
                }

                // Spotify link shared to / opened with JUKES: show it in Search
                LaunchedEffect(pendingSpotifyLink.value) {
                    val link = pendingSpotifyLink.value ?: return@LaunchedEffect
                    pendingSpotifyLink.value = null
                    navController.navigate(Screen.Search.route) {
                        popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                        launchSingleTop = true
                    }
                    activityViewModelProvider[SearchViewModel::class.java].search(link)
                }

                pendingShareId.value?.let { id ->
                    SharedPlaylistDialog(id, onDismiss = { pendingShareId.value = null })
                }
                pendingJamCode.value?.let { code ->
                    JoinJamDialog(code, onDismiss = { pendingJamCode.value = null })
                }
                val jamActive by com.example.juke.jam.JamSession.state.collectAsStateWithLifecycle()
                LaunchedEffect(jamActive.active) { // follow the room's playback while in a Jam
                    if (jamActive.active) com.example.juke.jam.JamFollower.run(musicViewModel)
                }
                LaunchedEffect(jamActive.active) { // the host's radio keeps the shared queue topped up
                    if (jamActive.active) com.example.juke.jam.JamRadio.run(musicViewModel)
                }
                LaunchedEffect(Unit) { // leaving a Jam keeps what was coming up as this phone's own queue
                    for (items in com.example.juke.jam.JamSession.leftWithQueue) {
                        val songs = items.map { com.example.juke.jam.Connect.Song(it.title, it.artist, it.durationSec, it.thumb, it.spotifyId) }
                        val tracks = com.example.juke.jam.Connect.playable(musicViewModel.getApplication(), songs)
                        if (tracks.isNotEmpty()) musicViewModel.addToQueue(tracks) // one step, in order; the playing song carries on

                    }
                }
                androidx.compose.runtime.LaunchedEffect(Unit) { com.example.juke.jam.Handoff.run(musicViewModel) }
                androidx.compose.runtime.LaunchedEffect(Unit) { com.example.juke.jam.Connect.run(musicViewModel) }
                com.example.juke.ui.components.PlaylistAdder.PlaylistAdderHost(viewModel())
                val jamSheetOpen by com.example.juke.jam.JamSession.sheetOpen.collectAsStateWithLifecycle()
                if (jamSheetOpen) {
                    com.example.juke.ui.components.JamSheet(
                        musicViewModel = musicViewModel,
                        onDismiss = { com.example.juke.jam.JamSession.sheetOpen.value = false }
                    )
                }

                val items = listOf(
                    Screen.Home,
                    Screen.Search,
                    Screen.Library
                )

                val navBackStackEntry by navController.currentBackStackEntryAsState()
                val currentRoute = navBackStackEntry?.destination?.route
                val radioSession by JukesApi.session.collectAsStateWithLifecycle()
                LaunchedEffect(Unit) { JukesApi.checkRadioSession() }
                var declined by androidx.compose.runtime.saveable.rememberSaveable(radioSession) {
                    mutableStateOf(false)
                }
                if (radioSession == JukesApi.Session.RECONNECT && !declined &&
                    currentRoute != null && currentRoute != "settings/youtube" &&
                    nudge == null && updateAvailable == null && JukesApi.personalisedRadio
                ) {
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = { declined = true },
                        title = { Text("Reconnect Google for personalised radio?") },
                        text = { Text("Your YouTube Music session expired. Radio will use anonymous recommendations until you sign in again.") },
                        confirmButton = {
                            androidx.compose.material3.TextButton(onClick = {
                                declined = true
                                navController.navigate("settings/youtube")
                            }) { Text("Reconnect Google") }
                        },
                        dismissButton = {
                            androidx.compose.material3.TextButton(onClick = { declined = true }) { Text("Later") }
                        }
                    )
                }


                var currentMainTab by remember { mutableStateOf(Screen.Home.route) }

                LaunchedEffect(currentRoute) { // which screens people actually use
                    com.example.juke.viewmodels.PlayContext.screen = currentRoute
                    currentRoute?.let { com.example.juke.report.Breadcrumbs.screen(it); AnalyticsManager.log(com.example.juke.analytics.EventType.SCREEN_VIEWED, mapOf(com.example.juke.analytics.EventProperty.SCREEN to it)) }
                }
                LaunchedEffect(currentRoute) {
                    if (
                        currentRoute == Screen.Home.route ||
                        currentRoute == Screen.Search.route ||
                        currentRoute == Screen.Library.route
                    ) {
                        currentMainTab = currentRoute
                    }
                }

                val windowWidth = with(LocalDensity.current) {
                    LocalWindowInfo.current.containerSize.width.toDp()
                }
                val isExpanded = windowWidth >= 600.dp
                // Scrolling down a list folds the tab bar into one button beside the mini player.
                val chromeThresholdPx = with(LocalDensity.current) { 40.dp.toPx() }
                val chrome = remember(chromeThresholdPx) { com.example.juke.ui.components.CollapsingChrome(chromeThresholdPx) }
                LaunchedEffect(currentRoute) { chrome.expand() } // a new screen starts unfolded
                val hasMiniPlayer = musicViewModel.uiState.collectAsStateWithLifecycle().value.currentTrack != null
                // Settings pages keep the mini player (the equalizer and volume are heard live) but not the tab bar.
                val inSettings = currentRoute?.startsWith("settings") == true
                val merged = chrome.collapsed && !isExpanded && hasMiniPlayer && !inSettings
                // Artist/album/playlist are child screens: they can be opened on top of any tab
                // (and on top of each other), so a tab tap must first dispose of all of them.
                fun isDetailRoute(route: String?) =
                    route != null && (route.startsWith("artist/") ||
                        route.startsWith("album/") || route.startsWith("playlist/"))

                val onNavigate: (Screen) -> Unit = { screen ->
                    val wasDetail = isDetailRoute(currentRoute)
                    if (wasDetail) {
                        activityViewModelProvider[SearchViewModel::class.java].clearArtistDetail()
                        activityViewModelProvider[AlbumDetailViewModel::class.java].clearAlbumDetail()
                        activityViewModelProvider[PlaylistDetailViewModel::class.java].clearPlaylistDetail()
                        // Pop before navigating so saveState never captures a child screen.
                        while (isDetailRoute(navController.currentDestination?.route) &&
                            navController.popBackStack()
                        ) { /* keep popping */ }
                    }

                    if (navController.currentDestination?.route == screen.route) {
                        // Already on Search: select the query and open the keyboard for typing.
                        if (!wasDetail && screen == Screen.Search) searchFocusTrigger++
                    } else {
                        navController.navigate(screen.route) {
                            popUpTo(navController.graph.findStartDestination().id) {
                                saveState = true
                            }
                            launchSingleTop = true
                            restoreState = true
                        }
                    }

                }

                val hazeState = remember { HazeState() }
                com.example.juke.ui.theme.GlassTiltLight()
                val haptic = rememberJukeHaptics()
                val navItems = items.map { screen ->
                    GlassNavItem(
                        label = screen.title,
                        selected = currentMainTab == screen.route,
                        onClick = { haptic.nav(); onNavigate(screen) },
                        icon = { if (currentMainTab == screen.route) screen.filledIcon() else screen.outlinedIcon() }
                    )
                }

                // Menus are drawn in this window (GlassSheetLayer below) so their glass can refract the app.
                val sheetHost = remember { com.example.juke.ui.components.GlassSheetHost() }
                CompositionLocalProvider(com.example.juke.ui.components.LocalGlassSheetHost provides sheetHost) {
                com.example.juke.ui.components.PlayerTransitionHost(expanded = showPlayerModal, musicViewModel = musicViewModel) {
                val openMedia = remember(navController) {
                    com.example.juke.ui.components.OpenMedia(
                        album = { id ->
                            activityViewModelProvider[AlbumDetailViewModel::class.java].loadAlbumDetailsById(id)
                            navController.navigate("album/$id")
                        },
                        artist = { id ->
                            activityViewModelProvider[SearchViewModel::class.java].loadArtistDetailsById(id)
                            navController.navigate("artist/$id")
                        }
                    )
                }
                val share = remember(context) {
                    com.example.juke.ui.components.Share { url ->
                        val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, url) }
                        context.startActivity(Intent.createChooser(send, null))
                    }
                }
                CompositionLocalProvider(
                    LocalHazeState provides hazeState,
                    dev.chrisbanes.haze.LocalHazePerformanceMode provides com.example.juke.ui.theme.glassPerformanceMode(),
                    com.example.juke.ui.components.LocalOpenMedia provides openMedia,
                    com.example.juke.ui.components.LocalShare provides share
                ) {
                Scaffold(
                    modifier = Modifier.fillMaxSize().hiddenUnderPlayer(),
                    containerColor = Color.Transparent,
                    contentColor = MaterialTheme.colorScheme.onBackground,
                    bottomBar = {
                        if (!inSettings || hasMiniPlayer) {
                            // One progress value (0 = two rows, 1 = merged) drives every part of the
                            // fold, read only in layout/draw: the tab button's width, scale and fade and
                            // the tab bar's height (gap included) and fade move together and land on the
                            // same frame. Nothing is clipped and no gap appears or vanishes in one frame.
                            val foldProgress = androidx.compose.animation.core.animateFloatAsState(
                                targetValue = if (merged) 1f else 0f,
                                animationSpec = androidx.compose.animation.core.spring(
                                    dampingRatio = 1f, // no overshoot: sizes never go negative
                                    stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow
                                ),
                                label = "chromeFold"
                            )
                            val showTabButton by remember { derivedStateOf { foldProgress.value > 0f } }
                            val showTabBar by remember { derivedStateOf { foldProgress.value < 1f } }
                            Column(
                                modifier = Modifier
                                    .navigationBarsPadding()
                                    .padding(horizontal = 12.dp)
                                    .padding(bottom = 8.dp)
                            ) {
                                // The backend is downloading the tapped song before it can play.
                                val preparing by com.example.juke.network.JukesApi.preparing.collectAsStateWithLifecycle()
                                androidx.compose.animation.AnimatedVisibility(visible = preparing != null) {
                                    // The gap travels with the pill, so it never pops in or out.
                                    Box(Modifier.padding(bottom = 8.dp)) { PreparingPill(title = preparing.orEmpty()) }
                                }
                                // One composable slot for the mini player in both layouts, so its state
                                // (live lyric, swipe) carries through the fold.
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (showTabButton) {
                                        val tab = items.firstOrNull { it.route == currentMainTab } ?: items.first()
                                        Box(
                                            Modifier.layout { measurable, _ ->
                                                // Full size always (never squeezed or clipped); only the
                                                // space it takes grows, button + 8 dp gap.
                                                val size = 56.dp.roundToPx()
                                                val placeable = measurable.measure(
                                                    androidx.compose.ui.unit.Constraints.fixed(size, size)
                                                )
                                                val width = ((size + 8.dp.roundToPx()) * foldProgress.value).roundToInt()
                                                layout(width, size) {
                                                    placeable.placeRelativeWithLayer(0, 0) {
                                                        val t = foldProgress.value
                                                        // Grows from its left edge at the slot's rate,
                                                        // so it always fits the space it is opening.
                                                        alpha = t
                                                        scaleX = t
                                                        scaleY = t
                                                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f)
                                                    }
                                                }
                                            }
                                        ) {
                                            com.example.juke.ui.components.CollapsedTabButton(
                                                label = tab.title,
                                                onClick = { chrome.expand() },
                                                icon = { tab.filledIcon() }
                                            )
                                        }
                                    }
                                    MiniPlayer(
                                        musicViewModel = musicViewModel,
                                        onExpand = { showPlayerModal = true },
                                        covered = showPlayerModal,
                                        modifier = Modifier.weight(1f),
                                        compact = merged
                                    )
                                }
                                if (!isExpanded && showTabBar && !inSettings) {
                                    Box(
                                        Modifier.layout { measurable, constraints ->
                                            // The bar keeps its size and sinks while its slot (8 dp gap +
                                            // bar) shrinks to nothing.
                                            val gap = 8.dp.roundToPx()
                                            val placeable = measurable.measure(constraints.copy(minHeight = 0))
                                            val keep = 1f - foldProgress.value
                                            val height = ((gap + placeable.height) * keep).roundToInt()
                                            layout(placeable.width, height) {
                                                placeable.placeRelativeWithLayer(0, gap) { alpha = keep }
                                            }
                                        }
                                    ) {
                                        GlassNavBar(items = navItems)
                                    }
                                }
                            }
                        }
                    }
                ) { innerPadding ->
                    val layoutDirection = LocalLayoutDirection.current
                    // While the chrome is folded, lists keep the unfolded padding: shrinking it would
                    // resize every list mid-scroll (and could fold/unfold it back and forth).
                    val barPadding = innerPadding.calculateBottomPadding()
                    val unfolded = remember { arrayOf(barPadding) } // plain holder: no extra recomposition
                    if (!merged) unfolded[0] = barPadding
                    val bottomPadding = if (merged) maxOf(barPadding, unfolded[0]) else barPadding
                    val contentPadding = PaddingValues(
                        start = innerPadding.calculateStartPadding(layoutDirection),
                        top = 0.dp,
                        end = innerPadding.calculateEndPadding(layoutDirection),
                        bottom = 0.dp
                    )

                    Box(modifier = Modifier.fillMaxSize()) {
                    // Backdrop source: the ambient light field and every screen scroll inside it,
                    // so the floating glass (tab bar, mini player) blurs what is really behind it.
                    // Ambient layer below the page source: cards inside the page refract it.
                    val art = uiState.extractedColors
                    val ambientPlaying = uiState.isPlaying && !showPlayerModal
                    val ambientColors = art?.let { listOf(it.primary, it.secondary, it.tertiary) }.orEmpty()
                    val ambientDark = com.example.juke.ui.theme.isGlassDark()
                    com.example.juke.ui.theme.GlassAmbient(Modifier.hazeSource(hazeState, zIndex = -1f)) {
                        // Still glow in the same colours: the glass tints with the song but only
                        // re-renders when the song or play state changes.
                        com.example.juke.ambient.AmbientGlow(ambientPlaying, ambientColors, ambientDark)
                    }
                    // Waves that move with the music, in the artwork's colours. The player has its
                    // own backdrop, so they settle while it's open. Kept out of the haze source: as a
                    // source, every wave frame re-blurred every glass surface (GPU pinned, issue #41).
                    com.example.juke.ambient.AmbientWaves(ambientPlaying, ambientColors, ambientDark)
                    @OptIn(dev.chrisbanes.haze.ExperimentalHazeApi::class)
                    val pageSource = Modifier.hazeSource(hazeState, inputSharing = dev.chrisbanes.haze.HazeInputSharing.Auto)
                    Box(modifier = Modifier.fillMaxSize().then(pageSource)) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        if (isExpanded && currentRoute != "settings") {
                            GlassNavRail(items = navItems, modifier = Modifier.statusBarsPadding())
                        }
                        NavHost(
                            navController = navController,
                            startDestination = Screen.Home.route,
                            modifier = Modifier
                                .weight(1f)
                                .padding(contentPadding)
                                .nestedScroll(chrome.connection),
                            enterTransition = { with(com.example.juke.ui.theme.Motion) { enter() } },
                            exitTransition = { with(com.example.juke.ui.theme.Motion) { exit() } },
                            popEnterTransition = { with(com.example.juke.ui.theme.Motion) { popEnter() } },
                            popExitTransition = { with(com.example.juke.ui.theme.Motion) { popExit() } }
                        ) {
                            composable(Screen.Home.route) {
                                HomeScreen(
                                    musicViewModel = musicViewModel,
                                    homeViewModel = activityViewModelProvider[HomeViewModel::class.java],
                                    reportFullyDrawn = { ready -> ReportDrawnWhen { ready } },
                                    onSettingsClick = { navController.navigate("settings") },
                                    onSearchClick = { query ->
                                        if (query != null) activityViewModelProvider[SearchViewModel::class.java].apply {
                                            updateQuery(query)
                                            search(query)
                                        }
                                        onNavigate(Screen.Search)
                                    },
                                    onSeeAllClick = {
                                        navController.navigate(Screen.Library.route) {
                                            popUpTo(navController.graph.findStartDestination().id) {
                                                saveState = true
                                            }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    },
                                    onAlbumClick = { album ->
                                        activityViewModelProvider[AlbumDetailViewModel::class.java]
                                            .loadAlbumDetails(album)
                                        navController.navigate("album/${album.id}")
                                    },
                                    onOpenMix = { title, songs ->
                                        com.example.juke.ui.screens.home.MixPreview.title = title
                                        com.example.juke.ui.screens.home.MixPreview.songs = songs
                                        navController.navigate("mix")
                                    },
                                    bottomPadding = bottomPadding
                                )
                            }
                            composable("mix") {
                                com.example.juke.ui.screens.home.MixPreviewScreen(
                                    musicViewModel = musicViewModel,
                                    onNavigateBack = { navController.popBackStack() },
                                    bottomPadding = bottomPadding
                                )
                            }
                            composable(Screen.Search.route) {
                                val searchViewModel =
                                    activityViewModelProvider[SearchViewModel::class.java]
                                SearchScreen(
                                    musicViewModel = musicViewModel,
                                    searchViewModel = searchViewModel,
                                    searchFocusTrigger = searchFocusTrigger,
                                    playerOpen = showPlayerModal,
                                    onNavigateToArtist = { artist ->
                                        searchViewModel.loadArtistDetails(artist)
                                        navController.navigate("artist/${artist.id}")
                                    },
                                    onNavigateToPlaylist = { playlist ->
                                        activityViewModelProvider[PlaylistDetailViewModel::class.java]
                                            .loadPlaylistDetails(playlist)
                                        navController.navigate("playlist/${playlist.id}")
                                    },
                                    onNavigateToAlbum = { album ->
                                        activityViewModelProvider[AlbumDetailViewModel::class.java]
                                            .loadAlbumDetails(album)
                                        navController.navigate("album/${album.id}")
                                    },
                                    bottomPadding = bottomPadding
                                )
                            }
                            composable(Screen.Library.route) {
                                LibraryScreen(
                                    musicViewModel = musicViewModel,
                                    bottomPadding = bottomPadding,
                                    floatingBottomPadding = barPadding,
                                    onAlbumClick = { album ->
                                        activityViewModelProvider[AlbumDetailViewModel::class.java].loadAlbumDetails(album)
                                        navController.navigate("album/${album.id}")
                                    }
                                )
                            }
                            composable("settings") {
                                AudioSettingsScreen(
                                    musicViewModel = musicViewModel,
                                    onNavigateBack = {
                                        navController.popBackStack()
                                    },
                                    onNavigateToPurge = {
                                        navController.navigate("settings/purge")
                                    },
                                    onNavigateToPowerTools = {
                                        navController.navigate("settings/power")
                                    },
                                    onNavigateToYoutubeSignIn = {
                                        navController.navigate("settings/youtube")
                                    }
                                )
                            }
                            composable("settings/youtube") {
                                com.example.juke.ui.screens.YoutubeSignInScreen(
                                    onDone = { navController.popBackStack() }
                                )
                            }
                            composable("settings/power") {
                                com.example.juke.ui.screens.PowerToolsScreen(
                                    onNavigateBack = { navController.popBackStack() },
                                    bottomPadding = bottomPadding
                                )
                            }
                            composable("settings/purge") {
                                com.example.juke.ui.screens.PurgeSelectionScreen(
                                    musicViewModel = musicViewModel,
                                    onNavigateBack = {
                                        navController.popBackStack()
                                    }
                                )
                            }
                            composable("artist/{artistId}") { entry ->
                                val searchViewModel =
                                    activityViewModelProvider[SearchViewModel::class.java]
                                // The artist state is one shared copy: opening artist B from A overwrites A's.
                                // When this route enters composition (also on back from B or an album), make
                                // sure the state belongs to this route's artist, else load it again.
                                val routeArtistId = entry.arguments?.getString("artistId")
                                LaunchedEffect(routeArtistId) {
                                    val shown = searchViewModel.artistDetailState.value
                                    if (routeArtistId != null && shown.artist?.id != routeArtistId && !shown.isLoading) {
                                        searchViewModel.loadArtistDetailsById(routeArtistId)
                                    }
                                }
                                ArtistDetailScreen(
                                    searchViewModel = searchViewModel,
                                    musicViewModel = musicViewModel,
                                    onNavigateBack = {
                                        searchViewModel.clearArtistDetail()
                                        navController.popBackStack()
                                    },
                                    onNavigateToAlbum = { album ->
                                        activityViewModelProvider[AlbumDetailViewModel::class.java]
                                            .loadAlbumDetails(album)
                                        navController.navigate("album/${album.id}")
                                    },
                                    bottomPadding = bottomPadding
                                )
                            }
                            composable("playlist/{playlistId}") {
                                val playlistDetailViewModel =
                                    activityViewModelProvider[PlaylistDetailViewModel::class.java]
                                PlaylistDetailScreen(
                                    playlistDetailViewModel = playlistDetailViewModel,
                                    musicViewModel = musicViewModel,
                                    onNavigateBack = {
                                        playlistDetailViewModel.clearPlaylistDetail()
                                        navController.popBackStack()
                                    },
                                    bottomPadding = bottomPadding
                                )
                            }
                            composable("album/{albumId}") {
                                val albumDetailViewModel =
                                    activityViewModelProvider[AlbumDetailViewModel::class.java]
                                AlbumDetailScreen(
                                    albumDetailViewModel = albumDetailViewModel,
                                    musicViewModel = musicViewModel,
                                    onNavigateBack = {
                                        albumDetailViewModel.clearAlbumDetail()
                                        navController.popBackStack()
                                    },
                                    bottomPadding = bottomPadding
                                )
                            }
                        }
                    }
                    }
                    }
                }
                }

                // Player Modal
                com.example.juke.ui.components.PlayerTransitionContent(onDismiss = { showPlayerModal = false }, frostSource = hazeState) {
                    PlayerScreen(
                        musicViewModel = musicViewModel,
                        onDismiss = { showPlayerModal = false },
                        onNavigateToArtist = { artistId ->
                            showPlayerModal = false
                            activityViewModelProvider[SearchViewModel::class.java]
                                .loadArtistDetailsById(artistId)
                            navController.navigate("artist/$artistId")
                        },
                        onNavigateToAlbum = { albumId ->
                            showPlayerModal = false
                            activityViewModelProvider[AlbumDetailViewModel::class.java]
                                .loadAlbumDetailsById(albumId)
                            navController.navigate("album/$albumId")
                        },
                        onShareTrack = { spotifyId ->
                            val sendIntent: Intent = Intent().apply {
                                action = Intent.ACTION_SEND
                                putExtra(
                                    Intent.EXTRA_TEXT,
                                    "https://open.spotify.com/track/$spotifyId"
                                )
                                type = "text/plain"
                            }
                            val shareIntent = Intent.createChooser(sendIntent, null)
                            context.startActivity(shareIntent)
                        },
                        onOpenPlayingFrom = { from ->
                            showPlayerModal = false
                            when (from.kind) {
                                com.example.juke.viewmodels.PlayContext.Kind.LIBRARY_PLAYLIST -> {
                                    com.example.juke.viewmodels.PlayContext.openLibraryPlaylist.value = from.id
                                    onNavigate(Screen.Library)
                                }
                                com.example.juke.viewmodels.PlayContext.Kind.LIBRARY -> onNavigate(Screen.Library)
                                com.example.juke.viewmodels.PlayContext.Kind.PLAYLIST -> from.playlist?.let { playlist ->
                                    activityViewModelProvider[PlaylistDetailViewModel::class.java].loadPlaylistDetails(playlist)
                                    navController.navigate("playlist/${playlist.id}")
                                }
                                com.example.juke.viewmodels.PlayContext.Kind.ALBUM -> {
                                    activityViewModelProvider[AlbumDetailViewModel::class.java].loadAlbumDetailsById(from.id)
                                    navController.navigate("album/${from.id}")
                                }
                                com.example.juke.viewmodels.PlayContext.Kind.ARTIST -> {
                                    activityViewModelProvider[SearchViewModel::class.java].loadArtistDetailsById(from.id)
                                    navController.navigate("artist/${from.id}")
                                }
                            }
                        }
                    )
                }
                // Above the pages and the player: open menus.
                com.example.juke.ui.components.GlassSheetLayer(sheetHost)
                }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handlePlayerIntent(intent)
    }

    private fun handlePlayerIntent(intent: Intent?) {
        val text = intent?.dataString ?: intent?.getStringExtra(Intent.EXTRA_TEXT)
        val jamCode = text?.let { com.example.juke.jam.JamSession.parseCode(it) }
        val shareId = text?.let { com.example.juke.repositories.ShareRepository.parsePlaylistId(it) }
        if (jamCode != null) {
            pendingJamCode.value = jamCode
        } else if (shareId != null) {
            pendingShareId.value = shareId
        } else if (text != null && Regex("""open\.spotify\.com/(intl-\w+/)?(track|album|artist|playlist)/|spotify:(track|album|artist|playlist):|spotify(\.app)?\.link/\w|youtube\.com/watch|youtu\.be/""").containsMatchIn(text)) {
            pendingSpotifyLink.value = text
        }
        if (intent != null && (intent.action == "android.intent.action.MUSIC_PLAYER" || intent.hasCategory("android.intent.category.APP_MUSIC"))) {
            resumeOnLaunch.value = true
        }
        if (intent?.getBooleanExtra("open_player", false) == true) {
            showPlayerOnLaunch.value = true
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        // Track app closed and end session
        AnalyticsManager.getIfInitialized()?.let { analytics ->
            analytics.trackAppClosed()
            analytics.endSession()
        }
    }
}

/** Preview of a playlist someone shared by link, with a button to save a copy to the library. */
@Composable
private fun SharedPlaylistDialog(id: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val repo = remember { com.example.juke.repositories.ShareRepository(com.example.juke.database.MusicDatabase.getDatabase(context).playlistDao()) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var loading by remember { mutableStateOf(true) }
    var shared by remember { mutableStateOf<com.example.juke.repositories.SharedPlaylist?>(null) }
    LaunchedEffect(id) {
        shared = try {
            repo.fetchPlaylist(id)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        loading = false
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(shared?.name ?: if (loading) "Loading playlist…" else "Link unavailable") },
        text = {
            Text(
                shared?.let { "${it.tracks.size} songs" }
                    ?: if (loading) "" else "This link expired or the playlist is no longer shared."
            )
        },
        confirmButton = {
            shared?.let { playlist ->
                androidx.compose.material3.TextButton(onClick = {
                    scope.launch {
                        repo.savePlaylist(playlist, com.example.juke.services.PlaylistImportManager.get(context))
                        Toast.makeText(context, "Saved to your library", Toast.LENGTH_SHORT).show()
                        onDismiss()
                    }
                }) { Text("Save to library") }
            }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

/** Asked when someone opens a Jam link: who is in it, and a button to join. */
@Composable
private fun JoinJamDialog(code: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var info by remember { mutableStateOf<com.example.juke.jam.JamSession.Info?>(null) }
    var checked by remember { mutableStateOf(false) }
    LaunchedEffect(code) {
        info = com.example.juke.jam.JamSession.info(code)
        checked = true
    }
    val live = info?.exists == true
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (checked && info?.exists == false) "Jam ended" else "Join this Jam?") },
        text = {
            Text(
                when {
                    !checked -> "Checking $code…"
                    info == null -> "Couldn't reach the Jam. Check your connection and try again."
                    live -> "Code $code · ${info!!.members} listening · ${info!!.queue} songs queued"
                    else -> "This Jam has ended or the code is wrong."
                }
            )
        },
        confirmButton = {
            if (live) androidx.compose.material3.TextButton(onClick = {
                com.example.juke.jam.JamSession.join(context, code, com.example.juke.jam.JamSession.savedName(context), via = "link")
                com.example.juke.jam.JamSession.sheetOpen.value = true
                onDismiss()
            }) { Text("Join") }
        },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

@Composable
private fun PreparingPill(title: String) {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            androidx.compose.material3.CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp
            )
            Text(
                text = "Preparing $title…",
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
        }
    }
}
