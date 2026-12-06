package com.example.juke.ui.screens.home.remote

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.juke.home.layout.Action
import com.example.juke.ui.theme.GlassLevel
import com.example.juke.ui.theme.GlassShapes
import com.example.juke.ui.theme.glassPane

/** What a tap on a server card does; HomeSectionView provides the app's router. Default: nothing. */
internal val LocalCardActions = staticCompositionLocalOf<(Action) -> Unit> { {} }

/** Token to theme value (visual spec section 1). Every function is total: an unknown or missing token gives the default. */
internal object Tok {
    fun space(t: String?): Dp? = when (t) { "xs" -> 4.dp; "s" -> 8.dp; "m" -> 12.dp; "l" -> 16.dp; "xl" -> 24.dp; else -> null }

    @Composable fun textStyle(t: String?, default: String): TextStyle = with(MaterialTheme.typography) {
        when (t ?: default) {
            "display" -> headlineLarge
            "title.lg" -> titleLarge
            "title.md" -> titleMedium.copy(fontWeight = FontWeight.Bold)
            "caption" -> labelMedium
            "label" -> labelLarge
            else -> bodyMedium
        }
    }

    /** `accent` is only for a text button's label (the caller passes [allowAccent]); anywhere else it falls back to `on_surface`. */
    @Composable fun color(t: String?, default: String, allowAccent: Boolean = false): Color = with(MaterialTheme.colorScheme) {
        when (t ?: default) {
            "muted" -> onSurfaceVariant
            "accent" -> if (allowAccent) primary else onSurface
            else -> onSurface
        }
    }

    /** The click label's verb: songs and mixes play, everything else opens. */
    fun verb(a: Action?): String = if (a is Action.Play || a is Action.Queue || a is Action.Mix) "Play" else "Open"

    fun weight(t: String?): FontWeight? = when (t) { "semibold" -> FontWeight.SemiBold; "bold" -> FontWeight.Bold; else -> null }

    fun level(t: String?): GlassLevel = when (t) { "glass.thin" -> GlassLevel.Thin; "glass.raised" -> GlassLevel.Thick; else -> GlassLevel.Regular }

    fun align(t: String?): Alignment.Horizontal = when (t) { "center" -> Alignment.CenterHorizontally; "end" -> Alignment.End; else -> Alignment.Start }
}

/** The card chain of BannerCard (visual spec 3.3): inset 16, full width, one glass pane, then the tap. */
@Composable
internal fun GlassCardRoot(surface: String?, action: Action?, label: String, content: @Composable () -> Unit) {
    val run = LocalCardActions.current
    val tap = if (action != null) Modifier.clickable(role = Role.Button, onClickLabel = label) { run(action) } else Modifier
    Box(Modifier.padding(horizontal = 16.dp).fillMaxWidth().glassPane(GlassShapes.Card, Tok.level(surface)).then(tap), content = { content() })
}
