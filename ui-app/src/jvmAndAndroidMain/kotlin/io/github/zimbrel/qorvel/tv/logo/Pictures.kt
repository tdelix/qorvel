package io.github.zimbrel.qorvel.tv.logo

import androidx.compose.ui.graphics.ImageBitmap
import coil3.Image
import coil3.ImageLoader

/** What Coil read, as Compose draws it. */
internal expect fun Image.asImageBitmap(): ImageBitmap

/** Whether a picture that hides all that is behind it takes [isHalf] the memory, where the system can. */
internal expect fun ImageLoader.Builder.inFewerColours(isHalf: Boolean): ImageLoader.Builder

/** Whether the system can read a picture in [bytes]: told by their beginning, nothing being decoded. */
internal expect fun isImage(bytes: ByteArray): Boolean
