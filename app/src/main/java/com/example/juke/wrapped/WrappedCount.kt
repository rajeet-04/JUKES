package com.example.juke.wrapped

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/*
 * The counting number and the tag it earns on the way up. The count runs to each milestone, coasts to rest on it,
 * and moves on (stagedCount); the tag above it crossfades as the count slows into the mark, and the number's colour
 * shifts with each level. When it lands for good, a soft glow comes up behind it. Everything reads the card's clock,
 * so it replays with the card; the number is drawn, not composed, so it costs no recomposition.
 */

/** One staged count on a card: [target] climbing through [list]'s milestones, starting [delayMs] into the card. */
internal class Count(val target: Int, val list: List<Milestone>, private val c: Clock, val delayMs: Int, private val colors: List<Color>) {
    private val marks = list.map { it.at }
    /** When the count lands on [target], in card time. */
    val endMs = delayMs + stagedDuration(target, marks)
    fun value(): Float = stagedCount(target, marks, c() - delayMs)
    fun stage(): Stage = stageAt(target, marks, c() - delayMs)
    fun tag(): Milestone? = tagAt(list, stage())
    fun colorOf(level: Int): Color = colors[level % colors.size]
    /** 0..1, how far up its colours the count is: blends along each run like [color]. */
    fun heat(): Float = stage().let { levelOf(list, it.from) + (levelOf(list, it.to) - levelOf(list, it.from)) * it.progress } / colors.lastIndex
    /** A flare at each mark it lands on: 1 at the moment of impact, gone after [FLARE_MS]. */
    fun flare(): Float = landed().lastOrNull()?.second?.let { (1f - it / FLARE_MS).coerceIn(0f, 1f) } ?: 0f
    /** The number's colour: blending from the level it left to the one it is running to, along the run. */
    fun color(): Color = stage().let { lerp(colorOf(levelOf(list, it.from)), colorOf(levelOf(list, it.to)), it.progress) }
    private val lands = landings(target, marks)
    fun ms(): Float = c() - delayMs
    /** How fast the count is running, 0..1 (0 while it rests on a mark). */
    fun speed(): Float = runSpeed(target, marks, ms())
    /** Each landing so far with how long ago it was (ms) and the level it reached, most recent last. */
    fun landed(): List<Triple<Int, Float, Int>> {
        val now = ms()
        val stops = countStops(target, marks)
        return lands.indices.filter { now >= lands[it] }.map { Triple(it, now - lands[it], levelOf(list, stops[it])) }
    }
    /** The glow behind the landed number, 0..1: comes up over a second, a beat after the count lands. */
    fun glow(): Float = ((c() - endMs - 300) / 900f).coerceIn(0f, 1f)
}

@Composable
internal fun rememberCount(target: Int, list: List<Milestone>, c: Clock, delayMs: Int, colors: List<Color>) =
    remember(target, list, delayMs, colors) { Count(target, list, c, delayMs, colors) }

/** One colour per level: the card's own below the first milestone, then a new one at each. */
internal fun levelColors(accent: Color): List<Color> = listOf(accent) + listOf(W.Mint, W.Gold, W.Coral, W.Pink, W.Sky).filter { it != accent }

/**
 * Tints the whole screen with the count's colour, behind everything on the card: a wash plus a glow round the
 * number, both stronger the hotter the count runs, flaring briefly at each mark. Drawn well past the card's own
 * bounds; the backdrop clips it to the screen.
 */
internal fun Modifier.heatTint(count: Count) = drawBehind {
    val color = count.color()
    val heat = count.heat()
    val flare = count.flare()
    val big = 4_000f
    val all = Size(size.width + 2 * big, size.height + 2 * big)
    val corner = Offset(-big, -big)
    drawRect(color.copy(alpha = 0.06f + 0.10f * heat + 0.08f * flare), topLeft = corner, size = all)
    drawRect(
        Brush.radialGradient(
            listOf(color.copy(alpha = (0.22f + 0.22f * heat + 0.18f * flare).coerceAtMost(0.7f)), Color.Transparent),
            center = Offset(size.width / 2, size.height * 0.34f), radius = size.width * (1.0f + 0.25f * flare),
        ),
        topLeft = corner, size = all,
    )
}

/** Draws [text] in the count's colour, with its landing glow. */
internal fun DrawScope.drawCount(count: Count, text: TextLayoutResult, topLeft: Offset) {
    val color = count.color()
    val glow = count.glow()
    drawText(
        text, color = color, topLeft = topLeft,
        shadow = if (glow > 0f) Shadow(color.copy(alpha = 0.55f * glow), blurRadius = 26.dp.toPx()) else null,
    )
}

/** The count with tabular digits, so the number doesn't jitter; shrinks to fit the width. */
@Composable
internal fun Ticker(count: Count, fontSize: TextUnit, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val style = W.Narrow.merge(TextStyle(fontSize = fontSize, fontFeatureSettings = "tnum"))
    val full = remember(count.target, style) { measurer.measure(count(count.target), style) }
    val height = with(LocalDensity.current) { full.size.height.toDp() }
    Box(modifier.fillMaxWidth().height(height).drawWithCache {
        val fit = minOf(1f, size.width / full.size.width)
        onDrawBehind {
            val now = measurer.measure(count(count.value().roundToInt()), style)
            scale(fit, pivot = Offset.Zero) { drawCount(count, now, Offset.Zero) }
        }
    })
}

/**
 * The tag the count has earned: plain words above the number, in its level's colour, crossfading in place as the
 * count slows into each mark (with a light tick). Room is kept for it before the first, so nothing shifts.
 */
@Composable
internal fun CountTag(count: Count, modifier: Modifier = Modifier) {
    val haptics = LocalHapticFeedback.current
    val now by remember(count) { derivedStateOf { count.tag() } }
    LaunchedEffect(now) { if (now != null) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
    Crossfade(now, modifier.height(26.dp), animationSpec = tween(160), label = "tag") { m ->
        Box(contentAlignment = Alignment.CenterStart) {
            if (m != null) Txt(m.name, 18.sp, style = W.Wide, color = count.colorOf(levelOf(count.list, m.at)))
        }
    }
}

/** Once the count has landed: the next milestone to reach and how far off it is. [unit] is the plural ("songs"). */
@Composable
internal fun NextMilestone(count: Count, unit: String, c: Clock, modifier: Modifier = Modifier) {
    val next = remember(count) { nextMilestone(count.list, count.target) }
    Txt(
        if (next == null) "Top of the ladder."
        else "Next: ${next.name} at ${count(next.at)}, ${count(next.at - count.target)} $unit to go.",
        13.sp, color = W.Muted, modifier = modifier.padding(top = 8.dp).rise(c, count.endMs + 500),
    )
}

/** Rattles side to side while the count runs, harder the faster it goes, still while it rests: up to [reach] dp. */
internal fun Modifier.rattle(count: Count, reach: Float) = graphicsLayer {
    val speed = count.speed()
    translationX = if (speed > 0f) reach.dp.toPx() * speed * rattle((count.ms() / 33f).toInt()) else 0f
}

/** A knock at each mark the count lands on: a sharp sideways jolt and a slight drop, gone in [JOLT_MS]. */
internal fun Modifier.jolt(count: Count, reach: Float = 9f) = graphicsLayer {
    val ago = count.landed().lastOrNull()?.second ?: return@graphicsLayer
    val k = jolt(ago)
    translationX = reach.dp.toPx() * k
    translationY = reach.dp.toPx() * 0.35f * kotlin.math.abs(k)
}
