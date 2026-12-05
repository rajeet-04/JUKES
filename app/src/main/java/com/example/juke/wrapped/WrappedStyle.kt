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
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.draw.drawBehind
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.Canvas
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
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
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

    /** Cold to hot, one colour per minutes level: ice blue below the first mark up to white heat at the top. */
    val Heat = listOf(
        Color(0xFF5B8CFF), Color(0xFF4FC3F7), Color(0xFF4FE3C9), Color(0xFF9BE870), Color(0xFFF2DE5C),
        Color(0xFFF7B04A), Color(0xFFFF8040), Color(0xFFFF4D4D), Color(0xFFFF3D8B), Color(0xFFFFE6D9),
    )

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

/**
 * Paints the paper grain over everything drawn before it in this box. With [time], the grain jumps to a new
 * spot twelve times a second, like film grain; the size and strength stay the same.
 */
internal fun Modifier.grain(alpha: Float = 0.55f, time: Ambient? = null) = drawWithCache {
    val shader = ImageShader(grainTile, TileMode.Repeated, TileMode.Repeated)
    // One tile spans 220 dp, as in the canvas, so each grain is about a device pixel and a half.
    val scale = 220.dp.toPx() / GRAIN_PX
    shader.setLocalMatrix(android.graphics.Matrix().apply { setScale(scale, scale) })
    val brush = ShaderBrush(shader)
    onDrawWithContent {
        drawContent()
        val step = time?.invoke()?.let { (it * 12).toInt() } ?: 0
        if (step == 0) { drawRect(brush, alpha = alpha); return@onDrawWithContent }
        val dx = (step * 73 % GRAIN_PX) * scale
        val dy = (step * 151 % GRAIN_PX) * scale
        translate(dx, dy) { drawRect(brush, topLeft = Offset(-dx, -dy), size = size, alpha = alpha) }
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
    val t = LocalAmbient.current
    Box(modifier.graphicsLayer(clip = true)) {
        Box(Modifier.fillMaxSize().drawWithCache {
            val glow = Brush.radialGradient(listOf(accent.copy(alpha = 0.42f), Color.Transparent), center = Offset(size.width * 0.25f, 0f), radius = size.width * 1.1f)
            onDrawBehind { drawRect(W.Ink); drawRect(glow) }
        })
        if (request != null) {
            AsyncImage(
                model = request, contentDescription = null, contentScale = ContentScale.Crop, filterQuality = FilterQuality.High,
                modifier = Modifier.align(Alignment.TopCenter).offset(y = (-110).dp).fillMaxWidth(1.45f).aspectRatio(1f)
                    .graphicsLayer {
                        alpha = 0.6f; compositingStrategy = CompositingStrategy.Offscreen
                        // Slow Ken Burns drift: the art breathes in and out and pans, about once every 20 s.
                        val s = t()
                        val zoom = 1.04f + 0.04f * sin(s * TAU / 20f)
                        scaleX = zoom; scaleY = zoom
                        translationX = sin(s * TAU / 26f) * 14.dp.toPx()
                    }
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
        }.grain(time = t))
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

/* ---- Ambient motion: keeps moving while a card is on screen ------------------------------------------------ */

/** Seconds since the story opened, for idle motion; always 0 when the system has animations turned off. */
internal typealias Ambient = () -> Float

internal val LocalAmbient = staticCompositionLocalOf<Ambient> { { 0f } }

private const val TAU = (2 * PI).toFloat()

/** One wave of [period] seconds at the ambient time, -1..1; [phase] (0..1) shifts it. 0 when motion is off. */
private fun wave(t: Ambient, period: Float, phase: Float = 0f): Float {
    val s = t()
    return if (s == 0f) 0f else sin((s / period + phase) * TAU)
}

/** Bobs up and down by [amp] dp. */
@Composable
internal fun Modifier.float(amp: Float = 4f, period: Float = 6f, phase: Float = 0f): Modifier {
    val t = LocalAmbient.current
    return graphicsLayer { translationY = wave(t, period, phase) * amp.dp.toPx() }
}

/** Drifts sideways by [amp] dp (negative to start the other way). */
@Composable
internal fun Modifier.drift(amp: Float = 24f, period: Float = 11f, phase: Float = 0f): Modifier {
    val t = LocalAmbient.current
    return graphicsLayer { translationX = wave(t, period, phase) * amp.dp.toPx() }
}

/** Tilts back and forth by [deg] degrees. */
@Composable
internal fun Modifier.sway(deg: Float = 1f, period: Float = 7f, phase: Float = 0f): Modifier {
    val t = LocalAmbient.current
    return graphicsLayer { rotationZ = wave(t, period, phase) * deg }
}

/** Grows and shrinks by [amount] (0.02 = 2%) around its centre. */
@Composable
internal fun Modifier.breathe(amount: Float = 0.02f, period: Float = 5f, phase: Float = 0f): Modifier {
    val t = LocalAmbient.current
    return graphicsLayer { val k = 1f + amount * (wave(t, period, phase) + 1f) / 2f; scaleX = k; scaleY = k }
}

/** A band of light that sweeps across the content once every [period] seconds, then rests. */
@Composable
internal fun Modifier.shimmer(period: Float = 5f, phase: Float = 0f, strength: Float = 0.35f): Modifier {
    val t = LocalAmbient.current
    return graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        val s = t()
        if (s == 0f) return@drawWithContent
        val cycle = ((s / period + phase) % 1f + 1f) % 1f
        if (cycle > 0.3f) return@drawWithContent // sweep for 30% of the period, rest for the rest
        val band = maxOf(size.width * 0.22f, 48.dp.toPx())
        val x = cycle / 0.3f * (size.width + 2 * band) - band
        drawRect(
            Brush.linearGradient(
                listOf(Color.Transparent, Color.White.copy(alpha = strength), Color.Transparent),
                start = Offset(x - band, 0f), end = Offset(x + band, size.height * 0.4f),
            ),
            blendMode = BlendMode.SrcAtop,
        )
    }
}

/** A ring that ripples out from the edge and fades, once every [period] seconds (for round art or a dot). */
@Composable
internal fun Modifier.pulseRing(color: Color, period: Float = 2.6f, reach: Float = 16f): Modifier {
    val t = LocalAmbient.current
    return drawBehind {
        val s = t()
        if (s == 0f) return@drawBehind
        val p = (s / period) % 1f
        drawCircle(color.copy(alpha = (1f - p) * 0.55f), radius = size.minDimension / 2 + p * reach.dp.toPx(), style = Stroke(2.dp.toPx()))
    }
}

/** Four bouncing bars: the "now playing" sign. Still bars at half height when motion is off. */
@Composable
internal fun Equalizer(color: Color, modifier: Modifier = Modifier) {
    val t = LocalAmbient.current
    Canvas(modifier.size(16.dp, 13.dp)) {
        val n = 4
        val w = size.width / (n * 2 - 1)
        repeat(n) { i ->
            val s = t()
            val h = if (s == 0f) 0.5f else 0.25f + 0.75f * abs(sin(s * (3.1f + i * 1.7f) + i * 1.3f))
            drawRoundRect(color, topLeft = Offset(i * 2 * w, size.height * (1 - h)), size = Size(w, size.height * h), cornerRadius = CornerRadius(w / 2))
        }
    }
}
