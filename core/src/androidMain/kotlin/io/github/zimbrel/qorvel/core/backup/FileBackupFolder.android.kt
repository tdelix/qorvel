package io.github.zimbrel.qorvel.core.backup

import java.io.File
import java.io.IOException

// It takes the place of the file that is there; java.nio.file comes with Android 8 alone.
internal actual fun File.replace(other: File) {
    if (!renameTo(other)) throw IOException("a file could not be put in its place")
}
