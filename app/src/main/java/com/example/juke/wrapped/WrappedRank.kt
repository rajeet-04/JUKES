package com.example.juke.wrapped

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.first
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * The countdown (#3, #2, #1) and the wallbox after it. Each rank card plays its song muffled, as if through a wall,
 * while the card shows only when it was played; the song opens up on its hook, and at that moment the jukebox title
 * strip stamps the name in. Then the hook's words light up as they are sung.
 */

internal val LocalPlayback = staticCompositionLocalOf<WrappedPlayback?> { null }

/** A jukebox title strip: cream card, red selection tab. */
private val StripCream = Color(0xFFF3ECDC)
private val StripRed = Color(0xFFC8352B)
private val StripInk = Color(0xFF15151A)

/** How hot each rank runs: #3 warm, #2 red, #1 white-hot. */
internal fun rankHeat(rank: Int): Color = when (rank) { 3 -> W.Heat[6]; 2 -> W.Heat[7]; else -> W.Heat[9] }

/** A still wash of [color] over the whole screen, like the minutes card's heat once it has settled. */
internal fun Modifier.rankTint(color: Color) = drawBehind {
    val big = 4_000f
    val all = Size(size.width + 2 * big, size.height + 2 * big)
    val corner = Offset(-big, -big)
    drawRect(color.copy(alpha = 0.10f), topLeft = corner, size = all)
    drawRect(
        Brush.radialGradient(listOf(color.copy(alpha = 0.34f), Color.Transparent), center = Offset(size.width / 2, size.height * 0.5f), radius = size.width * 1.1f),
        topLeft = corner, size = all,
    )
}

/** Swings down into place from its top edge, like a strip dropped into a wallbox. */
private fun Modifier.flipIn(c: Clock, delayMs: Int) = graphicsLayer {
    val p = eased(c, delayMs, 560)
    transformOrigin = TransformOrigin(0.5f, 0f)
    cameraDistance = 14f * density
    rotationX = (1 - p) * -100f
    alpha = (p * 2.5f).coerceAtMost(1f)
}

/** One jukebox title strip. A null [title] is a blank strip: a song not yet named. */
@Composable
private fun TitleStrip(
    code: String, title: String?, artist: String?, modifier: Modifier = Modifier, big: Boolean = true,
    trailing: String? = null, stamp: () -> Float = { 1f },
) {
    Row(
        modifier.fillMaxWidth().height(if (big) 96.dp else 60.dp).clip(RoundedCornerShape(3.dp)).background(StripCream),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.fillMaxHeight().width(if (big) 60.dp else 46.dp).background(StripRed), contentAlignment = Alignment.Center) {
            Txt(code, if (big) 26.sp else 18.sp, style = W.Narrow, color = StripCream)
        }
        Column(Modifier.weight(1f).padding(horizontal = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (title == null) {
                // Unprinted: the two ruled lines a strip has before anything is typed on it.
                Box(Modifier.fillMaxWidth(0.78f).height(2.dp).background(StripRed.copy(alpha = 0.32f)))
                Box(Modifier.padding(top = 22.dp).fillMaxWidth(0.5f).height(2.dp).background(StripRed.copy(alpha = 0.22f)))
            } else {
                Box(Modifier.graphicsLayer { val s = stamp(); alpha = s; scaleX = 1.16f - 0.16f * s; scaleY = scaleX }) {
                    Txt(title, if (big) 21.sp else 15.sp, style = W.Wide, color = StripInk, maxLines = 1, align = TextAlign.Center)
                }
                Box(Modifier.padding(vertical = if (big) 6.dp else 4.dp).fillMaxWidth(0.86f).height(1.5.dp).background(StripRed.copy(alpha = 0.7f)))
                if (artist != null) Box(Modifier.graphicsLayer { alpha = stamp() }) {
                    Txt(artist, if (big) 14.sp else 12.sp, weight = FontWeight.SemiBold, color = StripInk.copy(alpha = 0.72f), maxLines = 1, align = TextAlign.Center)
                }
            }
        }
        if (trailing != null) Txt(trailing, 12.sp, weight = FontWeight.SemiBold, color = StripInk.copy(alpha = 0.55f), modifier = Modifier.padding(end = 12.dp))
    }
}

/* ---- #3, #2, #1 ---- */

@Composable
internal fun ColumnScope.RankCard(rank: Int, r: WrappedReport, c: Clock) {
    val song = r.topSongs.getOrNull(rank - 1) ?: return
    val ref = remember(song) { song.ref() }
    val playback = LocalPlayback.current
    val heat = rankHeat(rank)
    // Reduced motion: the card clock starts at its end, so everything shows at once and nothing is muffled.
    val still = remember { Snapshot.withoutReadObservation { c() } >= 29_000f }
    var revealAt by remember { mutableFloatStateOf(if (still) 0f else -1f) }
    val revealed = revealAt >= 0f
    val since: () -> Float = { if (revealAt < 0f) -1f else c() - revealAt }
    val haptics = LocalHapticFeedback.current

    // The name comes when the music opens up on the hook. With the song playing but no hook, after a short listen;
    // in silence, after a moment to read the clue; and never later than 7 s in.
    LaunchedEffect(Unit) {
        if (revealAt >= 0f) return@LaunchedEffect
        revealAt = snapshotFlow { c() }.first { now ->
            val clip = playback?.clipOf(ref)
            val at = playback?.clipMs(ref)
            val looking = playback != null && clip == null && !playback.hooks.containsKey(ref) && playback.decks.isNotEmpty()
            when {
                now >= 7_000f -> true
                at != null && clip?.openAtMs != null -> at >= clip.openAtMs
                at != null -> now >= 1_800f
                looking -> false
                else -> now >= 2_600f
            }
        }
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
    }

    Kicker(if (rank == 1) "Your number one" else "Your number $rank", c)
    // The clue first: when it was played, before what it is.
    if (song.days.isNotEmpty()) DaysRibbon(song.days, r.year, heat, c, Modifier.padding(top = 18.dp).fillMaxWidth().height(58.dp))
    Txt(factLine(song, r.year), 17.sp, color = W.Soft, line = 1.45f, modifier = Modifier.padding(top = 12.dp).rise(c, 450))

    Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
        Crossfade(revealed, animationSpec = tween(if (still) 0 else 220), label = "rank-art") { open ->
            if (!open) Numeral(rank, heat, c) { playback?.level(ref) ?: 0f }
            else Cover(song, rank, heat, since) { playback?.level(ref) ?: 0f }
        }
    }

    TitleStrip(
        code = "A$rank", title = song.title.takeIf { revealed }, artist = song.artist,
        stamp = { if (still) 1f else eased({ since() }, 0, 200) },
        modifier = Modifier.flipIn(c, 250).graphicsLayer {
            val k = jolt(since())
            translationX = 8.dp.toPx() * k
            translationY = 3.dp.toPx() * abs(k)
            val kick = if (revealAt >= 0f && !still) playback?.kick(ref) ?: 0f else 0f
            scaleX = 1f + 0.03f * kick; scaleY = scaleX
        }.semantics { contentDescription = if (revealed) "Number $rank: ${song.title} by ${song.artist}" else "Number $rank, not yet named" },
    )
    val hook = playback?.hooks?.get(ref)
    Box(Modifier.padding(top = 18.dp).fillMaxWidth().height(64.dp)) {
        if (revealed && hook != null) HookLine(hook, ref, playback, heat, c, Modifier.fillMaxWidth().height(64.dp).rise({ since() }, 150))
        else if (revealed) Txt("${count(song.plays)} plays this year", 15.sp, color = W.Muted, modifier = Modifier.rise({ since() }, 150))
    }
}

/** The big rank number while the song is still muffled, swelling with its (low, thudding) level. */
@Composable
private fun Numeral(rank: Int, heat: Color, c: Clock, level: () -> Float) {
    Txt(
        "$rank", 230.sp, style = W.Narrow, color = heat, line = 1f,
        modifier = Modifier.pop(c, 150).graphicsLayer {
            c() // redraw every frame while the card runs
            val s = 1f + 0.10f * level()
            scaleX = s; scaleY = s
        },
    )
}

@Composable
private fun Cover(song: TopSong, rank: Int, heat: Color, since: () -> Float, level: () -> Float) {
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val side = minOf(maxWidth, maxHeight, 300.dp)
        if (rank == 1) Slices(song, side, heat, since, level)
        else Art(
            song.image, side, heat, song.title, description = "Album art of ${song.title}",
            modifier = Modifier.graphicsLayer {
                val p = eased({ since() }, 0, 520)
                val s = (0.88f + 0.12f * p) * (1f + 0.025f * level())
                alpha = p; scaleX = s; scaleY = s
            },
        )
    }
}

/** #1's cover, cut into strips that drop in one after another and then shift with the music. */
@Composable
private fun Slices(song: TopSong, side: Dp, heat: Color, since: () -> Float, level: () -> Float) {
    val n = 7
    val t = LocalAmbient.current
    val w = side / n
    Row(Modifier.size(side).semantics { contentDescription = "Album art of ${song.title}" }) {
        repeat(n) { i ->
            Box(
                Modifier.width(w).height(side).graphicsLayer {
                    val p = eased({ since() }, i * 70, 560)
                    val drop = (1 - p) * -60.dp.toPx()
                    val sway = 10.dp.toPx() * level() * sin(t() * 5.3f + i * 1.9f)
                    translationY = drop + sway
                    alpha = p
                    clip = true
                },
            ) {
                Art(
                    song.image, side, heat, song.title, radius = 0.dp,
                    modifier = Modifier.requiredSize(side).offset(x = w * ((n - 1) / 2f - i)),
                )
            }
        }
    }
}

/** When the song was played this year: one mark per day, taller for more plays, drawn left to right. */
@Composable
private fun DaysRibbon(days: List<List<Int>>, year: Int, color: Color, c: Clock, modifier: Modifier) {
    val plays = remember(days) { days.filter { it.size >= 2 && it[1] > 0 }.associate { it[0] to it[1] } }
    val most = plays.values.maxOrNull() ?: 1
    val total = if (java.time.Year.isLeap(year.toLong())) 366 else 365
    val measurer = rememberTextMeasurer()
    val label = TextStyle(fontFamily = W.Body.fontFamily, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = W.Muted)
    Canvas(modifier.semantics { contentDescription = "Played on ${plays.size} days this year" }) {
        val jan = measurer.measure("Jan", label)
        val dec = measurer.measure("Dec", label)
        val base = size.height - jan.size.height - 4.dp.toPx()
        val step = size.width / total
        val sweep = eased(c, 150, 1300) * total
        drawRect(W.Paper.copy(alpha = 0.14f), Offset(0f, base), Size(size.width * sweep / total, 1.dp.toPx()))
        for ((d, p) in plays) {
            if (d > sweep) continue
            val h = (0.22f + 0.78f * (ln(1f + p) / ln(1f + most))) * base
            drawRect(color, Offset(d * step, base - h), Size(maxOf(step * 0.8f, 1.5f), h))
        }
        drawText(jan, topLeft = Offset(0f, base + 4.dp.toPx()))
        drawText(dec, topLeft = Offset(size.width - dec.size.width, base + 4.dp.toPx()))
    }
}

/** The lyric being sung, lit from the left as it is sung; from the hook on, following the song. */
@Composable
private fun HookLine(hook: Hook, ref: SongRef, playback: WrappedPlayback, color: Color, c: Clock, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    val style = W.Body.merge(TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, lineHeight = 28.sp))
    Box(modifier.semantics { contentDescription = hook.lines[hook.index].text }.drawWithCache {
        val laid = HashMap<Int, TextLayoutResult>()
        fun layout(i: Int) = laid.getOrPut(i) {
            measurer.measure(hook.lines[i].text, style, overflow = TextOverflow.Ellipsis, maxLines = 2, constraints = Constraints(maxWidth = size.width.roundToInt()))
        }
        onDrawBehind {
            c() // follow the song every frame
            val clip = playback.clipOf(ref)
            val pos = playback.clipMs(ref)?.let { (clip?.startMs ?: 0L) + it }
            val i = if (pos == null) hook.index else hook.lines.indexOfLast { it.ms <= pos }.coerceAtLeast(hook.index)
            val line = hook.lines[i]
            val end = hook.lines.getOrNull(i + 1)?.ms?.coerceAtMost(line.ms + 6_000) ?: (line.ms + 4_000)
            val f = if (pos == null) 1f else ((pos - line.ms).toFloat() / (end - line.ms).coerceAtLeast(1)).coerceIn(0f, 1f)
            val text = layout(i)
            drawText(text, color = W.Paper.copy(alpha = 0.32f))
            val chars = (f * text.layoutInput.text.length).roundToInt()
            if (chars > 0) clipPath(text.getPathForRange(0, chars)) { drawText(text, color = color) }
        }
    })
}

/* ---- The wallbox: the top five as strips ---- */

@Composable
internal fun ColumnScope.Wallbox(r: WrappedReport, c: Clock, accent: Color, actions: CardActions) {
    val songs = r.topSongs.filter { it.title.isNotBlank() }.take(5)
    Kicker(if (songs.size >= 5) "Your top 5 songs" else "Your top songs", c)
    Column(Modifier.padding(top = 22.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        songs.forEachIndexed { i, s ->
            TitleStrip(
                code = "A${i + 1}", title = s.title, artist = s.artist, big = i == 0,
                trailing = "${count(s.plays)}", modifier = Modifier.flipIn(c, 150 + i * 150),
            )
        }
    }
    Txt("Plays this year on the right.", 13.sp, color = W.Muted, modifier = Modifier.padding(top = 10.dp).rise(c, 150 + songs.size * 150))
    Spacer(Modifier.weight(1f))
    val top = songs.first()
    Row(Modifier.rise(c, 300 + songs.size * 150), verticalAlignment = Alignment.CenterVertically) {
        Art(top.image, 64.dp, accent, top.title, radius = 6.dp, description = "Album art of your number one song")
        Column(Modifier.padding(start = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (actions.playing != null) Equalizer(accent, Modifier.padding(end = 8.dp))
                Txt(top.title, 17.sp, weight = FontWeight.Bold, maxLines = 1)
            }
            Txt("${top.artist}, ${count(top.minutes)} minutes", 14.sp, color = W.Soft, maxLines = 1, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

@Composable
private fun Kicker(text: String, clock: Clock) =
    Txt(text, 18.sp, weight = FontWeight.SemiBold, color = W.Soft, modifier = Modifier.padding(top = 8.dp).rise(clock))
