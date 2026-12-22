package com.example.juke.report

import android.content.Context
import android.net.Uri
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Desktop twin of the phone's ReportImage: a picked image becomes a small JPEG (the Worker takes up to 600 KB). */
object ReportImage {
    const val MAX_SIDE = 1280
    const val MAX_BYTES = 500 * 1024

    suspend fun prepare(context: Context, uri: Uri): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            val src = context.contentResolver.openInputStream(uri)?.use { ImageIO.read(it) } ?: return@runCatching null
            var side = MAX_SIDE
            repeat(4) {
                val f = minOf(1f, side.toFloat() / maxOf(src.width, src.height))
                val w = maxOf(1, (src.width * f).toInt()); val h = maxOf(1, (src.height * f).toInt())
                val rgb = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB) // JPEG has no alpha
                rgb.createGraphics().apply {
                    setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                    drawImage(src, 0, 0, w, h, null); dispose()
                }
                for (q in floatArrayOf(.8f, .65f, .5f)) {
                    val out = ByteArrayOutputStream()
                    val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
                    val param = writer.defaultWriteParam.apply { compressionMode = ImageWriteParam.MODE_EXPLICIT; compressionQuality = q }
                    ImageIO.createImageOutputStream(out).use { writer.output = it; writer.write(null, IIOImage(rgb, null, null), param) }
                    writer.dispose()
                    if (out.size() <= MAX_BYTES) return@runCatching out.toByteArray()
                }
                side = (side * 0.75f).toInt()
            }
            null
        }.getOrNull()
    }
}
