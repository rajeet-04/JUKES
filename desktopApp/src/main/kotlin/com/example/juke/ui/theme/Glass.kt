package com.example.juke.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState

/**
 * Desktop twin of the Android glass design system: same API, flat surfaces. A desktop window redraws
 * whole for every frame, so backdrop blur, refraction and layered shadows cost GPU all the time while
 * a song plays. Surfaces here are a fill and a hairline border.
 */
enum class GlassLevel { Thin, Regular, Thick }

/** Glass follows the active color scheme, so a screen can force dark (the player does) without the system flag. */
@Composable
fun isGlassDark(): Boolean = MaterialTheme.colorScheme.background.luminance() < 0.5f

/** Shared backdrop source for floating glass. Provided by the root layout. */
val LocalHazeState = compositionLocalOf<HazeState?> { null }

/** The accent the ambient field and glass tint pick up (album art when available). */
val LocalGlassAccent = compositionLocalOf { Color(0xFF8E7CFF) }

/** The player and sheets ask for a stronger lens; Android scales its refraction by this. */
val LocalGlassBoost = compositionLocalOf { false }

/** Live (blurred, refracting) glass is never drawn on desktop; shared screens use this to skip their own. */
@Composable
fun glassIsLive(): Boolean = false

object GlassShapes {
    val Pill = RoundedCornerShape(percent = 50)
    val Control = RoundedCornerShape(18.dp)
    val Card = RoundedCornerShape(24.dp)
    val Sheet = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)
    val Bar = RoundedCornerShape(28.dp)
}

private data class GlassSpec(val fill: Float, val border: Float)

private fun GlassLevel.spec(dark: Boolean) = when (this) {
    GlassLevel.Thin -> GlassSpec(if (dark) 0.07f else 0.62f, 0.08f)
    GlassLevel.Regular -> GlassSpec(if (dark) 0.11f else 0.78f, 0.10f)
    GlassLevel.Thick -> GlassSpec(if (dark) 0.16f else 0.90f, 0.12f)
}

@Composable
private fun glassBase(accent: Color, dark: Boolean): Color =
    if (dark) lerp(Color.White, accent, 0.08f) else Color.White

/** Panel color for surfaces that float over scrolling content. */
private fun solidBase(glass: Color, accent: Color, dark: Boolean): Color =
    if (dark) lerp(Color(0xFF1C1C22), accent, 0.10f) else glass

private fun Modifier.flat(shape: Shape, fill: Color, border: Float, dark: Boolean): Modifier =
    clip(shape).background(fill).border(1.dp, (if (dark) Color.White else Color.Black).copy(alpha = border), shape)

/** In-flow surface: a light tint over the app backdrop. */
@Composable
fun Modifier.glassPane(
    shape: Shape = GlassShapes.Card,
    level: GlassLevel = GlassLevel.Regular,
    tint: Color? = null,
): Modifier {
    val dark = isGlassDark()
    val spec = level.spec(dark)
    return flat(shape, glassBase(tint ?: LocalGlassAccent.current, dark).copy(alpha = spec.fill), spec.border, dark)
}

/** Surface that floats over scrolling content: near-opaque, so it stays legible without blur. */
@Composable
fun Modifier.glassFloat(
    shape: Shape = GlassShapes.Bar,
    level: GlassLevel = GlassLevel.Regular,
    tint: Color? = null,
    source: HazeState? = null,
): Modifier {
    val dark = isGlassDark()
    val accent = tint ?: LocalGlassAccent.current
    return flat(shape, solidBase(glassBase(accent, dark), accent, dark).copy(alpha = 0.96f), level.spec(dark).border, dark)
}

/** Android's liquid pane, flat here. The optics parameters are kept so shared screens compile unchanged. */
@Composable
fun Modifier.liquidGlass(
    shape: Shape,
    fill: Color,
    blur: Dp = 8.dp,
    shadow: Dp = 0.dp,
    rimAlpha: Float = 0.5f,
    source: HazeState? = null,
    strength: () -> Float = { 0f },
    displacement: Dp = 64.dp,
    edge: Dp = 30.dp,
    fold: Float = 0.4f,
    clear: Boolean = true,
    detail: Float = 0.45f,
): Modifier {
    val dark = isGlassDark()
    // A smoke in the theme's own tone is a bar floating over content: near-opaque. A light tint (a chip) stays as given.
    val floating = (fill.luminance() < 0.5f) == dark && fill.alpha > 0f
    return flat(shape, if (floating) fill.copy(alpha = (fill.alpha + 0.6f).coerceAtMost(0.96f)) else fill, 0.12f, dark)
}

/** The moving selection bubble inside a bar: a light tint. */
@Composable
fun Modifier.glassLens(
    shape: Shape = GlassShapes.Pill,
    tint: Color? = null,
    source: HazeState? = null,
    strength: () -> Float = { 0f },
): Modifier {
    val dark = isGlassDark()
    val base = glassBase(tint ?: LocalGlassAccent.current, dark)
    return flat(shape, base.copy(alpha = if (dark) 0.13f else 0.5f), 0.10f, dark)
}

/** Always solid on desktop; the Settings switch shows it and is disabled. */
object GlassPrefs {
    val supported: Boolean = false
    var solid by androidx.compose.runtime.mutableStateOf(true)
}

/** The one app backdrop: true black in dark, a soft off-white in light. No gradients, no motion. */
object GlassBackdrop {
    val Dark = Color.Black
    val Light = Color(0xFFF2F2F7)
    fun color(dark: Boolean): Color = if (dark) Dark else Light
}

/** Android blurs the window behind sheets; desktop does not. */
@Composable
fun GlassWindowBlur(radius: Dp = 28.dp, dim: Float = 0.28f) {}

/** Container color for sheets and dialogs. */
@Composable
fun glassSheetColor(): Color {
    val dark = isGlassDark()
    return lerp(MaterialTheme.colorScheme.surface, glassBase(LocalGlassAccent.current, dark), 0.10f)
}

/**
 * Drop-in for Material `Card`: a column of pane glass. `accent` pours a semantic color
 * (error, primary, secondary container) into the glass without losing the material.
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = GlassShapes.Card,
    level: GlassLevel = GlassLevel.Regular,
    accent: Color? = null,
    onClick: (() -> Unit)? = null,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
        androidx.compose.foundation.layout.Column(
            modifier = modifier
                .glassPane(shape, level)
                .then(if (accent != null) Modifier.background(accent.copy(alpha = 0.30f)) else Modifier)
                .then(
                    if (onClick != null) Modifier.clickable(
                        role = androidx.compose.ui.semantics.Role.Button,
                        onClick = onClick
                    ) else Modifier
                ),
            content = content
        )
    }
}
