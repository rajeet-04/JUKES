package com.example.juke.wrapped

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/*
 * The counting number and the milestone badge it unlocks on the way up. The count runs to each milestone, eases
 * to a stop, holds a second while the badge pops in, then eases off to the next (stagedCount). Everything reads the
 * card's clock, so it replays with the card; the number is drawn, not composed, so it costs no recomposition.
 */

/** One staged count on a card: [target] climbing through [list]'s milestones, starting [delayMs] into the card. */
internal class Count(val target: Int, val list: List<Milestone>, private val c: Clock, val delayMs: Int) {
    private val marks = list.map { it.at }
    /** When the count lands on [target], in card time. */
    val endMs = delayMs + stagedDuration(target, marks)
    fun value(): Float = stagedCount(target, marks, c() - delayMs)
    fun stage(): Stage = stageAt(target, marks, c() - delayMs)
}

@Composable
internal fun rememberCount(target: Int, list: List<Milestone>, c: Clock, delayMs: Int) =
    remember(target, list, delayMs) { Count(target, list, c, delayMs) }

/** The count with tabular digits, so the number doesn't jitter; shrinks to fit the width. */
@Composable
internal fun Ticker(count: Count, fontSize: TextUnit, color: Color, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val style = W.Narrow.merge(TextStyle(fontSize = fontSize, color = color, fontFeatureSettings = "tnum"))
    val full = remember(count.target, style) { measurer.measure(count(count.target), style) }
    val height = with(LocalDensity.current) { full.size.height.toDp() }
    Box(modifier.fillMaxWidth().height(height).drawWithCache {
        val fit = minOf(1f, size.width / full.size.width)
        onDrawBehind {
            val now = measurer.measure(count(count.value().roundToInt()), style)
            scale(fit, pivot = Offset.Zero) { drawText(now, topLeft = Offset.Zero) }
        }
    })
}

/**
 * The milestone the count has reached, popping in at each stop (with a light tick), then a line with the next one
 * to reach once the count has landed. [unit] is the plural the gap is counted in ("songs", "minutes").
 */
@Composable
internal fun MilestoneBadge(count: Count, unit: String, c: Clock, accent: Color, modifier: Modifier = Modifier) {
    val haptics = LocalHapticFeedback.current
    val now by remember(count) { derivedStateOf { reached(count.list, count.value().roundToInt()) } }
    LaunchedEffect(now) { if (now != null) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
    Column(modifier) {
        AnimatedContent(
            targetState = now,
            transitionSpec = {
                (scaleIn(spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium), initialScale = 0.7f) + fadeIn(tween(120))) togetherWith
                    fadeOut(tween(90))
            },
            contentAlignment = Alignment.CenterStart,
            label = "milestone",
        ) { m ->
            if (m == null) Spacer(Modifier.height(40.dp))
            else Row(
                Modifier.shimmer(4f, phase = 0.5f, strength = 0.25f).clip(RoundedCornerShape(50)).background(accent.copy(alpha = 0.16f))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Txt("UNLOCKED", 10.sp, weight = FontWeight.Bold, color = W.Muted, tracking = 0.08f)
                Txt(m.name, 17.sp, style = W.Wide, color = accent, modifier = Modifier.padding(start = 10.dp))
            }
        }
        val next = remember(count) { nextMilestone(count.list, count.target) }
        Txt(
            if (next == null) "Top of the ladder."
            else "Next: ${next.name} at ${count(next.at)}, ${count(next.at - count.target)} $unit to go.",
            13.sp, color = W.Muted, modifier = Modifier.padding(top = 8.dp).rise(c, count.endMs),
        )
    }
}
