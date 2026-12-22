package android.graphics

import androidx.compose.ui.graphics.toComposeImageBitmap

object BitmapFactory {
    fun decodeByteArray(data: ByteArray, offset: Int, length: Int): Bitmap? =
        runCatching { Bitmap(org.jetbrains.skia.Image.makeFromEncoded(data.copyOfRange(offset, offset + length)).toComposeImageBitmap()) }.getOrNull()
}
