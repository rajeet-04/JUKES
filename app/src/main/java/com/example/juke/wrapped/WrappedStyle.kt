package com.example.juke.wrapped

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.juke.R
import com.example.juke.ui.theme.Figtree
import kotlin.math.abs
import kotlin.random.Random

internal object W {
    val Ink = Color(0xFF0B0B0D)
    val Paper = Color(0xFFF5F5F6)
    val Soft = Color(0xFFD4D4D8)
    val Muted = Color(0xFFB4B4BB)
    val Panel = Color(0xD918181B)
    val Rule = Color(0x24F5F5F6)

    val Coral = Color(0xFFFF8A66)
    val Sky = Color(0xFF7CC6FE)
    val Mint = Color(0xFF6EE7B0)
    val Pink = Color(0xFFFF8FC4)
    val Gold = Color(0xFFF5D76E)
    val Amber = Color(0xFFF7B955)
    val Steel = Color(0xFFB8C4D0)

    private fun archivo(width: Float) = FontFamily(
        Font(
            R.font.wrapped_archivo, FontWeight.Black,
            variationSettings = FontVariation.Settings(FontVariation.weight(900), FontVariation.width(width)),
        )
    )

    /** Archivo at its widest: headlines and the year. */
    val Wide = TextStyle(fontFamily = archivo(125f), fontWeight = FontWeight.Black, letterSpacing = (-0.03).em, color = Paper)
    /** Archivo at its narrowest: the big numbers. */
    val Narrow = TextStyle(fontFamily = archivo(62f), fontWeight = FontWeight.Black, letterSpacing = (-0.01).em, color = Paper)
    /** Archivo between the two: genre names. */
    val Medium = TextStyle(fontFamily = archivo(112f), fontWeight = FontWeight.Black, color = Paper)
    val Body = TextStyle(fontFamily = Figtree, color = Paper)
}

/* ---- Paper grain ------------------------------------------------------------------------------------------- */

private const val GRAIN_PX = 256

/** Gaussian noise, transparent near mid-grey: the same tile the design canvas used. Built once per process. */
private val grainTile: ImageBitmap by lazy {
    val rnd = Random(7)
    val px = IntArray(GRAIN_PX * GRAIN_PX) {
        // Sum of uniforms approximates a Gaussian; spread matches sigma 90 around 128.
        val g = (((rnd.nextFloat() + rnd.nextFloat() + rnd.nextFloat()) / 3f - 0.5f) * 2f * 156f + 128f).toInt().coerceIn(0, 255)
        val a = (abs(g - 128) * 0.35f).toInt().coerceIn(0, 255)
        (a shl 24) or (g shl 16) or (g shl 8) or g
    }
    Bitmap.createBitmap(px, GRAIN_PX, GRAIN_PX, Bitmap.Config.ARGB_8888).asImageBitmap()
}

/** Paints the paper grain over everything drawn before it in this box. */
internal fun Modifier.grain(alpha: Float = 0.55f) = drawWithCache {
    val shader = ImageShader(grainTile, TileMode.Repeated, TileMode.Repeated)
    // One tile spans 220 dp, as in the canvas, so each grain is about a device pixel and a half.
    val scale = 220.dp.toPx() / GRAIN_PX
    shader.setLocalMatrix(android.graphics.Matrix().apply { setScale(scale, scale) })
    val brush = ShaderBrush(shader)
    onDrawWithContent {
        drawContent()
        drawRect(brush, alpha = alpha)
    }
}

/**
 * The card background: the subject's artwork blown up and blurred into the top of the card, fading to ink, then grain.
 * The art is decoded at 24 px so upscaling blurs it on every Android version; API 31+ smooths it further.
 */
@Composable
internal fun Backdrop(image: String?, accent: Color, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val context = LocalContext.current
    val request = remember(image) { image?.let { ImageRequest.Builder(context).data(it).size(24).allowHardware(true).build() } }
    Box(modifier.graphicsLayer(clip = true)) {
        Box(Modifier.fillMaxSize().drawWithCache {
            val glow = Brush.radialGradient(listOf(accent.copy(alpha = 0.42f), Color.Transparent), center = Offset(size.width * 0.25f, 0f), radius = size.width * 1.1f)
            onDrawBehind { drawRect(W.Ink); drawRect(glow) }
        })
        if (request != null) {
            AsyncImage(
                model = request, contentDescription = null, contentScale = ContentScale.Crop, filterQuality = FilterQuality.High,
                modifier = Modifier.align(Alignment.TopCenter).offset(y = (-110).dp).fillMaxWidth(1.45f).aspectRatio(1f)
                    .graphicsLayer { alpha = 0.6f; compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        // Fade the art out towards its bottom so it never shows an edge, blurred or not.
                        drawRect(Brush.verticalGradient(0.35f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
                    }
                    .then(if (Build.VERSION.SDK_INT >= 31) Modifier.blur(40.dp, BlurredEdgeTreatment.Unbounded) else Modifier),
            )
        }
        Box(Modifier.fillMaxSize().drawWithCache {
            val fade = Brush.verticalGradient(0f to W.Ink.copy(alpha = 0.15f), 0.38f to W.Ink.copy(alpha = 0.72f), 0.64f to W.Ink, 1f to W.Ink)
            onDrawBehind { drawRect(fade) }
        }.grain())
        content()
    }
}

/* ---- Motion ------------------------------------------------------------------------------------------------ */

private val Out = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)

/** Milliseconds since the card appeared; read only inside draw/layer blocks so it never recomposes the card. */
internal typealias Clock = () -> Float

private fun phase(clock: Clock, delayMs: Int, durMs: Int): Float = ((clock() - delayMs) / durMs).coerceIn(0f, 1f)

/** Fades in while rising 18 dp (600 ms). */
internal fun Modifier.rise(clock: Clock, delayMs: Int = 0, fromX: Float = 0f) = graphicsLayer {
    val p = Out.transform(phase(clock, delayMs, 600))
    alpha = p
    translationY = (1 - p) * 18.dp.toPx()
    translationX = (1 - p) * fromX.dp.toPx()
}

/** Scales in from 86% with one small overshoot (700 ms). */
internal fun Modifier.pop(clock: Clock, delayMs: Int = 0) = graphicsLayer {
    val t = phase(clock, delayMs, 700)
    val s = if (t < 0.7f) 0.86f + (1.03f - 0.86f) * Out.transform(t / 0.7f) else 1.03f - 0.03f * ((t - 0.7f) / 0.3f)
    alpha = (t / 0.7f).coerceAtMost(1f)
    scaleX = s; scaleY = s
}

/** Grows up from its bottom edge (700 ms). */
internal fun Modifier.grow(clock: Clock, delayMs: Int = 0) = graphicsLayer {
    transformOrigin = TransformOrigin(0.5f, 1f)
    scaleY = Out.transform(phase(clock, delayMs, 700))
}

/** 0 to 1 over [durMs] after [delayMs], eased; for values drawn in Canvas blocks. */
internal fun eased(clock: Clock, delayMs: Int, durMs: Int) = Out.transform(phase(clock, delayMs, durMs))
