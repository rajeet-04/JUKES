package com.example.juke.wrapped

import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat

/** Full screen, over the whole app (player included), with its own back handling. */
@Composable
internal fun WrappedDialog(year: Int, onClose: () -> Unit) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false),
    ) {
        val view = LocalView.current
        SideEffect {
            (view.parent as? DialogWindowProvider)?.window?.let { w ->
                @Suppress("DEPRECATION")
                run { w.statusBarColor = android.graphics.Color.TRANSPARENT; w.navigationBarColor = W.Ink.toArgb() }
                WindowCompat.getInsetsController(w, w.decorView).apply {
                    isAppearanceLightStatusBars = false
                    isAppearanceLightNavigationBars = false
                }
            }
        }
        WrappedStory(year, onClose)
    }
}

private sealed interface Load {
    data object Loading : Load
    data class Ready(val report: WrappedReport) : Load
    data class Failed(val message: String, val canRetry: Boolean) : Load
}

/** Ease-out for the card slide: quick off the mark, gentle landing. */
private val SlideEase = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)

/** Per-card time on screen before the story moves on by itself. The last card stays. */
private fun durationOf(card: Card, r: WrappedReport) = when (card) {
    // The staged counts stop at every milestone: stay until they land, then a few seconds to read.
    Card.Minutes -> maxOf(7_000, 300 + stagedDuration(r.minutes, MinuteMilestones.map { it.at }) + 2_500)
    Card.Songs -> maxOf(7_000, 150 + stagedDuration(r.distinctSongs, SongMilestones.map { it.at }) + 2_500)
    // The name comes with the hook, 3 s in (7 s at most), then the hook is sung.
    Card.Rank3, Card.Rank2, Card.Rank1 -> 12_000
    Card.TopSongs, Card.Days, Card.When -> 9_000
    Card.Share -> 12_000
    else -> 7_000
}

@Composable
private fun WrappedStory(year: Int, onClose: () -> Unit) {
    var attempt by remember { mutableIntStateOf(0) }
    var load by remember { mutableStateOf<Load>(Load.Loading) }
    var onOpener by remember { mutableStateOf(true) }
    LaunchedEffect(attempt) {
        load = Load.Loading
        load = when (val r = WrappedApi.load(year)) {
            is WrappedApi.Result.Ready -> Load.Ready(r.report)
            is WrappedApi.Result.Failed -> Load.Failed(r.message, r.canRetry)
        }
    }
    // A background recount swaps in only while the opener (which shows no numbers) is up; later it waits for the next open.
    LaunchedEffect(Unit) {
        WrappedApi.fresh.collect { r -> if (r.year == year && onOpener && load is Load.Ready) load = Load.Ready(r) }
    }
    Box(Modifier.fillMaxSize().background(W.Ink)) {
        when (val l = load) {
            Load.Loading -> Waiting(year, onClose)
            is Load.Failed -> Problem(l.message, l.canRetry, onRetry = { attempt++ }, onClose = onClose)
            is Load.Ready -> Story(l.report, onClose, onPage = { onOpener = it == 0 })
        }
    }
}

@Composable
private fun Story(r: WrappedReport, onClose: () -> Unit, onPage: (Int) -> Unit) {
    val cards = remember(r) { cardsFor(r) }
    var page by rememberSaveable { mutableIntStateOf(0) }
    var held by remember { mutableStateOf(false) }
    val last = cards.lastIndex
    val card = cards[page.coerceIn(0, last)]
    val context = LocalContext.current
    val still = remember { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }

    fun go(to: Int) { page = to.coerceIn(0, last) }
    LaunchedEffect(page) { onPage(page) }

    val hasMusic = remember(r) { soundtrack(r).isNotEmpty() }
    var muted by remember { mutableStateOf(loadMuted(context)) }
    val plan = remember(r) { soundPlan(r) }
    // A genre tapped on the genres card: (that page, its song). It plays on until the story reaches a new song.
    var picked by remember(r) { mutableStateOf<Pair<Int, SongRef>?>(null) }
    val chosen = picked?.takeIf { plan.getOrNull(it.first) == plan.getOrNull(page) }?.second
    val playing = chosen ?: plan.getOrNull(page)
    val exploring = picked?.first == page // after a tap the card waits, so the other genres can be tried
    val playback = remember(r) { WrappedPlayback() }
    if (hasMusic) Soundtrack(r, page, muted, chosen, playback, still)
    BackHandler(enabled = page > 0) { go(page - 1) }

    // One progress value per card; previous cards read as full, later ones as empty.
    val progress = remember(page) { Animatable(0f) }
    LaunchedEffect(page, held, exploring) {
        if (page == last) progress.snapTo(1f) // the last card stays; its segment reads as reached
        if (held || exploring || card == Card.Empty || page == last) return@LaunchedEffect
        val left = ((1f - progress.value) * durationOf(card, r)).toInt()
        progress.animateTo(1f, tween(left, easing = LinearEasing))
        go(page + 1)
    }

    // Idle motion for every card: one clock for the story, read only while drawing. Off with system animations.
    val ambientT = if (still) null else rememberInfiniteTransition(label = "ambient")
        .animateFloat(0.001f, 3600f, infiniteRepeatable(tween(3_600_000, easing = LinearEasing)), label = "t")
    val ambient: Ambient = remember(ambientT) { if (ambientT == null) ({ 0f }) else ({ ambientT.value }) }

    CompositionLocalProvider(LocalAmbient provides ambient, LocalPlayback provides playback.takeIf { hasMusic }) {
    Backdrop(image = artFor(card, r), accent = accentFor(card), modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            if (card != Card.Empty) Segments(count = cards.size, page = page, progress = { progress.value })
            Header(r.year, onClose, muted = muted.takeIf { hasMusic }, onMute = { muted = !muted; saveMuted(context, muted) })
            Box(
                Modifier.weight(1f).fillMaxWidth().pointerInput(last) {
                    detectTapGestures(
                        onPress = { held = true; tryAwaitRelease(); held = false },
                        onLongPress = { },
                        onTap = { if (it.x < size.width * 0.3f) go(page - 1) else go(page + 1) },
                    )
                }
            ) {
                AnimatedContent(
                    targetState = page,
                    // Direction-aware: forward comes in from the right and leaves left, back the other way.
                    transitionSpec = {
                        val dir = if (targetState > initialState) 1 else -1
                        (slideInHorizontally(tween(360, easing = SlideEase)) { w -> dir * w / 3 } + fadeIn(tween(260))) togetherWith
                            (slideOutHorizontally(tween(360, easing = SlideEase)) { w -> -dir * w / 3 } + fadeOut(tween(180)))
                    },
                    label = "wrapped-card",
                ) { shown ->
                    key(shown) {
                        // Card time in ms; 30 s covers the longest staged count.
                        val clock = remember { Animatable(if (still) 30_000f else 0f) }
                        LaunchedEffect(Unit) { clock.animateTo(30_000f, tween(30_000, easing = LinearEasing)) }
                        CardBody(
                            card = cards[shown.coerceIn(0, last)], r = r, clock = { clock.value },
                            actions = CardActions(
                                close = onClose,
                                restart = { go(0) },
                                howCounted = { go(cards.indexOf(Card.HowCounted)) },
                                playing = playing.takeIf { hasMusic && !muted },
                                play = if (hasMusic && !muted) { song -> picked = shown to song } else null,
                            ),
                            modifier = Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 28.dp),
                        )
                    }
                }
            }
        }
    }
    }
}

internal class CardActions(
    val close: () -> Unit,
    val restart: () -> Unit,
    val howCounted: () -> Unit,
    /** The song heard now, when the music is on. */
    val playing: SongRef? = null,
    /** Plays a song the user picked (a genre), or null when the music is off. */
    val play: ((SongRef) -> Unit)? = null,
)

@Composable
private fun Segments(count: Int, page: Int, progress: () -> Float) {
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp).semantics { contentDescription = "Card ${page + 1} of $count" },
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        repeat(count) { i ->
            Box(
                Modifier.weight(1f).height(3.dp).clip(RoundedCornerShape(2.dp)).drawBehind {
                    drawRect(W.Paper.copy(alpha = 0.28f))
                    val f = when { i < page -> 1f; i > page -> 0f; else -> progress() }
                    if (f > 0f) drawRoundRect(W.Paper, size = size.copy(width = size.width * f), cornerRadius = CornerRadius(2.dp.toPx()))
                }
            )
        }
    }
}

@Composable
private fun Header(year: Int, onClose: () -> Unit, muted: Boolean? = null, onMute: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Txt("Wrapped $year", 13.sp, weight = FontWeight.SemiBold, color = W.Soft)
        Spacer(Modifier.weight(1f))
        if (muted != null) IconButton(onClick = onMute, modifier = Modifier.size(44.dp)) {
            Icon(
                if (muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                contentDescription = if (muted) "Turn Wrapped music on" else "Turn Wrapped music off", tint = W.Paper,
            )
        }
        IconButton(onClick = onClose, modifier = Modifier.size(44.dp)) {
            Icon(Icons.Rounded.Close, contentDescription = "Close Wrapped", tint = W.Paper)
        }
    }
}

@Composable
private fun Waiting(year: Int, onClose: () -> Unit) {
    val pulse = remember { Animatable(0f) }
    LaunchedEffect(Unit) { while (true) { pulse.animateTo(1f, tween(900)); pulse.animateTo(0f, tween(900)) } }
    Backdrop(image = null, accent = W.Coral, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Header(year, onClose)
            Column(Modifier.weight(1f).padding(horizontal = 24.dp, vertical = 28.dp), verticalArrangement = Arrangement.Bottom) {
                Txt("Counting\nyour $year", 46.sp, style = W.Wide, line = 0.95f,
                    modifier = Modifier.semantics { contentDescription = "Loading your Wrapped" })
                Box(Modifier.padding(top = 18.dp).fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).drawBehind {
                    drawRect(W.Paper.copy(alpha = 0.16f))
                    val w = size.width * 0.35f
                    drawRect(W.Coral, topLeft = androidx.compose.ui.geometry.Offset((size.width - w) * pulse.value, 0f), size = size.copy(width = w))
                })
                Txt("The first count of the day can take a few seconds.", 15.sp, color = W.Muted, line = 1.45f, modifier = Modifier.padding(top = 14.dp))
            }
        }
    }
}

@Composable
private fun Problem(message: String, canRetry: Boolean, onRetry: () -> Unit, onClose: () -> Unit) {
    Backdrop(image = null, accent = W.Steel, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Header(java.time.LocalDate.now().year, onClose)
            Column(Modifier.weight(1f).padding(horizontal = 24.dp, vertical = 28.dp), verticalArrangement = Arrangement.Bottom) {
                Txt("Not just\nyet", 46.sp, style = W.Wide, line = 0.95f)
                Txt(message, 17.sp, color = W.Soft, line = 1.5f, modifier = Modifier.padding(top = 18.dp, bottom = 28.dp))
                if (canRetry) Btn("Try again", primary = true, onClick = onRetry)
                Btn("Close", primary = false, onClick = onClose, modifier = Modifier.padding(top = 10.dp))
            }
        }
    }
}
