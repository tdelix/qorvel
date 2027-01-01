package io.github.zimbrel.qorvel.tv.logo

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import coil3.Image
import coil3.ImageLoader
import coil3.request.allowRgb565
import coil3.toBitmap

internal actual fun Image.asImageBitmap(): ImageBitmap = toBitmap().asImageBitmap()

internal actual fun ImageLoader.Builder.inFewerColours(isHalf: Boolean): ImageLoader.Builder = allowRgb565(isHalf)

internal actual fun isImage(bytes: ByteArray): Boolean {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    return bounds.outWidth > 0 && bounds.outHeight > 0
}
