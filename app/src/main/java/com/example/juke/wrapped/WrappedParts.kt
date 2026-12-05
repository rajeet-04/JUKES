package com.example.juke.wrapped

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage

private fun styled(style: TextStyle, size: TextUnit, weight: FontWeight?, color: Color, line: Float?, tracking: Float?, align: TextAlign?) =
    style.merge(
        TextStyle(
            fontSize = size,
            fontWeight = weight,
            color = color,
            lineHeight = line?.let { (size.value * it).sp } ?: TextUnit.Unspecified,
            letterSpacing = tracking?.em ?: TextUnit.Unspecified,
            textAlign = align ?: TextAlign.Unspecified,
        )
    )

@Composable
internal fun Txt(
    text: String, size: TextUnit, modifier: Modifier = Modifier, style: TextStyle = W.Body, weight: FontWeight? = null,
    color: Color = W.Paper, line: Float? = null, tracking: Float? = null, maxLines: Int = Int.MAX_VALUE, align: TextAlign? = null,
) = Text(text, modifier, style = styled(style, size, weight, color, line, tracking, align), maxLines = maxLines, overflow = TextOverflow.Ellipsis)

@Composable
internal fun Txt(
    text: AnnotatedString, size: TextUnit, modifier: Modifier = Modifier, style: TextStyle = W.Body, weight: FontWeight? = null,
    color: Color = W.Paper, line: Float? = null,
) = Text(text, modifier, style = styled(style, size, weight, color, line, null, null))

/** One line that shrinks from [size] until it fits the width. For display numbers and names of any length. */
@Composable
internal fun FitTxt(text: String, size: TextUnit, modifier: Modifier = Modifier, style: TextStyle = W.Wide, color: Color = W.Paper, line: Float = 1f) {
    BoxWithConstraints(modifier) {
        val measurer = rememberTextMeasurer()
        val max = constraints.maxWidth
        val fitted = remember(text, size, max, style) {
            val w = measurer.measure(text, styled(style, size, null, color, null, null, null), softWrap = false, maxLines = 1).size.width
            if (w <= max || w == 0) size else (size.value * max / w * 0.98f).sp
        }
        Txt(text, fitted, style = style, color = color, line = line, maxLines = 1)
    }
}

@Composable
internal fun Btn(text: String, primary: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(999.dp))
            .background(if (primary) W.Paper else W.Paper.copy(alpha = 0.12f))
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Txt(text, 16.sp, weight = FontWeight.Bold, color = if (primary) W.Ink else W.Paper)
    }
}

@Composable
internal fun Pill(text: String, modifier: Modifier = Modifier) {
    Box(modifier.height(36.dp).clip(RoundedCornerShape(999.dp)).background(W.Paper.copy(alpha = 0.1f)).padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
        Txt(text, 13.sp, weight = FontWeight.SemiBold)
    }
}

/** Artwork, or a tinted tile with the first letter while it loads or when there is none. */
@Composable
internal fun Art(url: String?, size: Dp, accent: Color, label: String, modifier: Modifier = Modifier, radius: Dp = 8.dp, description: String? = null) {
    val shape = RoundedCornerShape(radius)
    val fallback = @Composable {
        Box(
            Modifier.size(size).clip(shape).background(Brush.linearGradient(listOf(accent.copy(alpha = 0.55f), W.Ink))),
            contentAlignment = Alignment.Center,
        ) {
            Txt(label.trim().take(1).uppercase(), (size.value * 0.42f).sp, style = W.Wide, color = W.Paper.copy(alpha = 0.9f))
        }
    }
    if (url == null) Box(modifier) { fallback() }
    else SubcomposeAsyncImage(
        model = url, contentDescription = description, contentScale = ContentScale.Crop,
        modifier = modifier.size(size).clip(shape),
        loading = { fallback() }, error = { fallback() },
    )
}

@Composable
internal fun dpOf(px: Int): Dp = with(LocalDensity.current) { px.toDp() }
