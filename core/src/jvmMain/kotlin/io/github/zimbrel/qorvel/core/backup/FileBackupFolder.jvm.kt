package io.github.zimbrel.qorvel.core.backup

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

// Not File.renameTo: on Windows it takes the place of no file that is there.
internal actual fun File.replace(other: File) {
    Files.move(toPath(), other.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
}
