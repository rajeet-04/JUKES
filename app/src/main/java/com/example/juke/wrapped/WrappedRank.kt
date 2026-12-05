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
import androidx.compose.foundation.layout.fillMaxSize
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
 * The countdown (#3, #2, #1) and the top five after it. Each rank card plays its song muffled, as if through a wall,
 * while the card shows only how it was played; the song opens up on its hook, and at that moment the name stamps in
 * over the cover. Then the hook's words light up as they are sung.
 */

internal val LocalPlayback = staticCompositionLocalOf<WrappedPlayback?> { null }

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
    val since: Clock = { if (revealAt < 0f) -1f else c() - revealAt }
    val level: () -> Float = { playback?.level(ref) ?: 0f }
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
    // The clue first: how it was played, before what it is.
    Txt(factLine(song, r.year), 17.sp, color = W.Soft, line = 1.45f, modifier = Modifier.padding(top = 10.dp).rise(c, 250))
    if (song.days.isNotEmpty()) DaysRibbon(song.days, r.year, heat, c, Modifier.padding(top = 16.dp).fillMaxWidth().height(56.dp))

    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(top = 20.dp), contentAlignment = Alignment.BottomStart) {
        val side = minOf(maxWidth - 50.dp, maxHeight - 124.dp, 280.dp).coerceAtLeast(96.dp)
        Crossfade(revealed, animationSpec = tween(if (still) 0 else 240), label = "rank") { open ->
            if (!open) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomStart) { Numeral(rank, heat, c, level) }
            else Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Bottom) {
                Box {
                    Cover(song, rank, heat, side, since, level, Modifier.padding(start = 50.dp))
                    Txt("$rank", 96.sp, style = W.Narrow, color = heat, line = 1f, modifier = Modifier.offset((-6).dp, (-30).dp))
                }
                // The name stamps in with a knock as the hook opens.
                Column(
                    Modifier.padding(start = 50.dp, top = 16.dp).graphicsLayer {
                        val t = since()
                        val p = if (still) 1f else eased({ t }, 0, 220)
                        val k = jolt(t)
                        alpha = p
                        scaleX = 1.12f - 0.12f * p; scaleY = scaleX
                        transformOrigin = TransformOrigin(0f, 0.5f)
                        translationX = 8.dp.toPx() * k
                        translationY = 3.dp.toPx() * abs(k)
                    }.semantics { contentDescription = "Number $rank: ${song.title} by ${song.artist}" }
                ) {
                    Txt(song.title, 30.sp, style = W.Wide, line = 1.02f, maxLines = 2)
                    Txt(song.artist, 16.sp, color = W.Soft, maxLines = 1, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
    }

    // Under a rule: the hook as it is sung, or (before the name, or with no lyrics) the song's numbers.
    val hook = playback?.hooks?.get(ref)
    Box(
        Modifier.padding(top = 22.dp).fillMaxWidth().height(92.dp).rise(c, 500).drawWithCache {
            onDrawBehind { drawLine(W.Rule, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx()) }
        }.padding(top = 16.dp)
    ) {
        Crossfade(revealed && hook != null, animationSpec = tween(if (still) 0 else 300), label = "rank-foot") { sung ->
            if (sung && hook != null && playback != null) Column {
                Txt("A$rank  ·  THE HOOK", 12.sp, weight = FontWeight.Bold, color = W.Muted, tracking = 0.06f)
                HookLine(hook, ref, playback, heat, c, Modifier.padding(top = 8.dp).fillMaxWidth().height(56.dp))
            } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val stats = listOfNotNull(
                    "Minutes" to count(song.minutes), "Plays" to count(song.plays),
                    songFacts(song.days)?.let { "Days" to count(it.daysPlayed) },
                )
                for ((k, v) in stats) Column(Modifier.weight(1f)) {
                    Txt(k, 12.sp, weight = FontWeight.SemiBold, color = W.Muted)
                    FitTxt(v, 34.sp, style = W.Narrow, line = 1.05f, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
    }
}

/** The big rank number while the song is still muffled, swelling with its (low, thudding) level. */
@Composable
private fun Numeral(rank: Int, heat: Color, c: Clock, level: () -> Float) {
    Txt(
        "$rank", 240.sp, style = W.Narrow, color = heat, line = 0.86f,
        modifier = Modifier.offset(x = (-8).dp).pop(c, 150).graphicsLayer {
            c() // redraw every frame while the card runs
            val s = 1f + 0.08f * level()
            transformOrigin = TransformOrigin(0f, 1f)
            scaleX = s; scaleY = s
        },
    )
}

@Composable
private fun Cover(song: TopSong, rank: Int, heat: Color, side: Dp, since: Clock, level: () -> Float, modifier: Modifier) {
    if (rank == 1) Slices(song, side, heat, since, level, modifier)
    else Art(
        song.image, side, heat, song.title, description = "Album art of ${song.title}",
        modifier = modifier.graphicsLayer {
            val p = eased(since, 0, 520)
            val s = (0.9f + 0.1f * p) * (1f + 0.02f * level())
            alpha = p; scaleX = s; scaleY = s
        },
    )
}

/** #1's cover, cut into strips that drop in one after another and then shift with the music. */
@Composable
private fun Slices(song: TopSong, side: Dp, heat: Color, since: Clock, level: () -> Float, modifier: Modifier) {
    val n = 7
    val t = LocalAmbient.current
    val w = side / n
    Row(modifier.size(side).clip(RoundedCornerShape(8.dp)).semantics { contentDescription = "Album art of ${song.title}" }) {
        repeat(n) { i ->
            Box(
                Modifier.width(w).height(side).graphicsLayer {
                    val p = eased(since, i * 70, 560)
                    val drop = (1 - p) * -60.dp.toPx()
                    val sway = 8.dp.toPx() * level() * sin(t() * 5.3f + i * 1.9f)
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

/* ---- The top five ---- */

/** #1 large, with its number over the cover, then 2 to 5 as rows; minutes on the right, as the list is ranked. */
@Composable
internal fun ColumnScope.TopFive(r: WrappedReport, c: Clock, accent: Color, actions: CardActions) {
    val songs = r.topSongs.filter { it.title.isNotBlank() }.take(5)
    val top = songs.first()
    Kicker(if (songs.size >= 5) "Your top 5 songs" else "Your top songs", c)
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(top = 34.dp)) {
        val art = minOf(250.dp, maxWidth - 50.dp, maxHeight - 100.dp).coerceAtLeast(96.dp)
        Column {
            Box(Modifier.pop(c, 100)) {
                Art(top.image, art, accent, top.title, modifier = Modifier.padding(start = 50.dp), description = "Album art of your number one song")
                Txt("1", 96.sp, style = W.Narrow, color = accent, line = 1f, modifier = Modifier.offset((-6).dp, (-30).dp))
            }
            Column(Modifier.padding(start = 50.dp, top = 14.dp).rise(c, 300)) {
                Txt(top.title, 26.sp, style = W.Wide, line = 1.05f, maxLines = 2)
                Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (actions.playing != null) Equalizer(accent, Modifier.padding(end = 8.dp))
                    Txt("${top.artist} · ${count(top.minutes)} min", 15.sp, color = W.Soft, maxLines = 1)
                }
            }
        }
    }
    Column(Modifier.padding(top = 14.dp)) {
        songs.drop(1).forEachIndexed { i, s ->
            Row(
                Modifier.fillMaxWidth().rise(c, 450 + i * 90).drawWithCache {
                    onDrawBehind { drawLine(W.Rule, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx()) }
                }.padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Txt("${i + 2}", 24.sp, style = W.Narrow, color = W.Muted, modifier = Modifier.width(26.dp))
                Art(s.image, 42.dp, accent, s.title, radius = 6.dp, modifier = Modifier.padding(start = 8.dp))
                Column(Modifier.weight(1f).padding(start = 12.dp, end = 12.dp)) {
                    Txt(s.title, 15.sp, weight = FontWeight.SemiBold, maxLines = 1)
                    Txt(s.artist, 13.sp, color = W.Muted, maxLines = 1)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Txt(count(s.minutes), 20.sp, style = W.Narrow, line = 1f)
                    Txt("min", 11.sp, weight = FontWeight.SemiBold, color = W.Muted)
                }
            }
        }
    }
}

@Composable
private fun Kicker(text: String, clock: Clock) =
    Txt(text, 18.sp, weight = FontWeight.SemiBold, color = W.Soft, modifier = Modifier.padding(top = 8.dp).rise(clock))
