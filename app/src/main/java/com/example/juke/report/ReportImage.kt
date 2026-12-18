package com.example.juke.report

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/** Turns a picked photo or screenshot into a small JPEG for a request or report. The Worker takes up to 600 KB. */
object ReportImage {
    const val MAX_SIDE = 1280
    const val MAX_BYTES = 500 * 1024

    /** Size after scaling so the longer side is at most [max]; unchanged when already smaller. */
    fun scaledSize(w: Int, h: Int, max: Int = MAX_SIDE): Pair<Int, Int> {
        val longest = maxOf(w, h)
        if (longest <= max) return w to h
        val f = max.toFloat() / longest
        return maxOf(1, (w * f).toInt()) to maxOf(1, (h * f).toInt())
    }

    /** Power-of-two decode factor that keeps the longer side at or above [max], so decoding stays cheap on big photos. */
    fun sampleSize(w: Int, h: Int, max: Int = MAX_SIDE): Int {
        var s = 1
        while (maxOf(w, h) / (s * 2) >= max) s *= 2
        return s
    }

    /** JPEG bytes within [MAX_BYTES], or null if the file can't be read as an image. */
    suspend fun prepare(context: Context, uri: Uri): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
            val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight) }
            var bmp = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return@runCatching null
            val turn = resolver.openInputStream(uri)?.use {
                when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
            if (turn != 0f) bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(turn) }, true)
            var side = MAX_SIDE
            repeat(4) {
                val (w, h) = scaledSize(bmp.width, bmp.height, side)
                val scaled = if (w == bmp.width && h == bmp.height) bmp else Bitmap.createScaledBitmap(bmp, w, h, true)
                for (quality in intArrayOf(80, 65, 50)) {
                    val out = ByteArrayOutputStream()
                    scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
                    if (out.size() <= MAX_BYTES) return@runCatching out.toByteArray()
                }
                side = (side * 0.75f).toInt()
            }
            null
        }.getOrNull()
    }
}
