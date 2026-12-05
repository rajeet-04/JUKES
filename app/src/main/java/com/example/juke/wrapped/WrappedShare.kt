package com.example.juke.wrapped

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.palette.graphics.Palette
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/* ---- 12 Share poster ---- */

@Composable
internal fun ColumnScope.ShareCard(r: WrappedReport, c: Clock, accent: Color, actions: CardActions) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val layer = rememberGraphicsLayer()
    var busy by remember { mutableStateOf(false) }
    val persona = remember(r) { personaFor(r) }

    Box(
        Modifier.padding(top = 4.dp).fillMaxWidth().float(4f, 7f).sway(0.6f, 9f).pop(c)
            .drawWithContent { layer.record { this@drawWithContent.drawContent() }; drawLayer(layer) }
    ) { Poster(r, persona, accent) }

    Spacer(Modifier.weight(1f))
    Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Btn(if (busy) "Preparing…" else "Share", primary = true, modifier = Modifier.weight(1f), onClick = {
            if (busy) return@Btn
            busy = true
            scope.launch {
                runCatching { sharePng(context, layer.toImageBitmap().asAndroidBitmap(), r.year) }
                busy = false
            }
        })
        Btn("Watch again", primary = false, onClick = actions.restart, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun Poster(r: WrappedReport, persona: Persona, accent: Color) {
    val since = shortDate(r.estimatedBefore ?: r.firstDay)
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Color(0xFF141417))) {
        Backdrop(r.topSongs.firstNotNullOfOrNull { it.image }, accent, Modifier.matchParentSize()) { }
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val top = r.topSongs.firstOrNull()
                Art(top?.image, 92.dp, accent, top?.title ?: "J")
                Column(Modifier.padding(start = 14.dp)) {
                    Txt("Your ${r.year} so far", 13.sp, weight = FontWeight.SemiBold, color = Color(0xFFE4E4E7))
                    Txt("${persona.first}\n${persona.second}", 30.sp, style = W.Wide, color = accent, line = 0.95f, modifier = Modifier.padding(top = 4.dp))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                PosterList("Top songs", r.topSongs.map { it.title }, Modifier.weight(1f))
                PosterList("Top artists", r.topArtists.mapNotNull { it.name }, Modifier.weight(1f))
            }
            Row(
                Modifier.fillMaxWidth().drawWithCache { onDrawBehind { drawLine(W.Rule, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx()) } }.padding(top = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                PosterStat("Minutes", count(r.minutes), Modifier.weight(1f))
                val genre = r.topGenres.firstOrNull()?.genre
                if (genre != null) PosterStat("Top genre", genreName(genre), Modifier.weight(1f))
                else PosterStat("Days", count(r.activeDays), Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth()) {
                Txt("Spun by JUKES", 12.sp, weight = FontWeight.Bold, color = Color(0xFFE4E4E7))
                Spacer(Modifier.weight(1f))
                if (since != null) Txt(if (r.estimatedBefore != null) "Measured since $since" else "Counted from $since", 12.sp, color = W.Muted)
            }
        }
    }
}

@Composable
private fun PosterList(head: String, items: List<String>, modifier: Modifier) = Column(modifier) {
    Txt(head, 12.sp, weight = FontWeight.Bold, color = W.Muted)
    items.take(5).forEachIndexed { i, t -> Txt("${i + 1}  $t", 14.sp, weight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.padding(top = 6.dp)) }
}

@Composable
private fun PosterStat(label: String, value: String, modifier: Modifier) = Column(modifier) {
    Txt(label, 12.sp, weight = FontWeight.Bold, color = W.Muted)
    FitTxt(value, 40.sp, style = W.Narrow, line = 1f)
}

/** Writes the poster to the app cache and opens the share sheet. */
private suspend fun sharePng(context: Context, bitmap: Bitmap, year: Int) {
    val file = withContext(Dispatchers.IO) {
        val soft = if (bitmap.config == Bitmap.Config.HARDWARE) bitmap.copy(Bitmap.Config.ARGB_8888, false) else bitmap
        File(context.cacheDir, "shared").apply { mkdirs() }.resolve("jukes-spun-$year.png").also { f ->
            f.outputStream().use { soft.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val send = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        .apply { clipData = android.content.ClipData.newRawUri(null, uri) } // lets the share sheet show a preview
    context.startActivity(Intent.createChooser(send, "Share your Spun").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** One vivid colour per artwork, for the genre fallback; [fallback] until (or unless) the art loads. */
@Composable
internal fun rememberSwatches(urls: List<String?>, fallback: List<Color>): List<Color> {
    val context = LocalContext.current
    var colors by remember(urls) { mutableStateOf(urls.indices.map { fallback[it % fallback.size] }) }
    LaunchedEffect(urls) {
        val found = urls.mapIndexed { i, url ->
            val base = fallback[i % fallback.size]
            if (url == null) return@mapIndexed base
            val result = context.imageLoader.execute(ImageRequest.Builder(context).data(url).size(64).allowHardware(false).build())
            val bmp = (result as? SuccessResult)?.drawable?.let { (it as? android.graphics.drawable.BitmapDrawable)?.bitmap } ?: return@mapIndexed base
            val p = withContext(Dispatchers.Default) { Palette.from(bmp).generate() }
            val argb = p.vibrantSwatch?.rgb ?: p.lightVibrantSwatch?.rgb ?: p.dominantSwatch?.rgb
            argb?.let { Color(it) } ?: base
        }
        colors = found
    }
    return colors
}
