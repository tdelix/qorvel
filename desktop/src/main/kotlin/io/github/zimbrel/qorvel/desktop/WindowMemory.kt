package io.github.zimbrel.qorvel.desktop

import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties

/** What the window had when it was closed, in dp. */
data class WindowSize(val width: Int, val height: Int)

/**
 * The size of the window, kept in the data folder between two runs. What was kept and is not a size a window can have (edited, or from a
 * screen that is gone) is not used: the window opens at [DEFAULT].
 */
class WindowMemory(private val file: Path) {

    fun load(): WindowSize {
        val read = try {
            if (!Files.exists(file)) return DEFAULT
            Files.newInputStream(file).use { Properties().apply { load(it) } }
        } catch (_: java.io.IOException) {
            return DEFAULT
        }
        val width = read.getProperty("width")?.toIntOrNull()
        val height = read.getProperty("height")?.toIntOrNull()
        return if (width != null && height != null && width in WIDTHS && height in HEIGHTS) WindowSize(width, height) else DEFAULT
    }

    /** A size out of bounds is not kept. Nothing fails the app if the folder cannot be written. */
    fun save(size: WindowSize) {
        if (size.width !in WIDTHS || size.height !in HEIGHTS) return
        try {
            Files.createDirectories(file.parent)
            Files.newOutputStream(file).use { Properties().apply { setProperty("width", "${size.width}"); setProperty("height", "${size.height}") }.store(it, null) }
        } catch (_: java.io.IOException) {
        }
    }

    companion object {
        val DEFAULT = WindowSize(900, 700)
        const val MIN_WIDTH = 360
        const val MIN_HEIGHT = 480
        val WIDTHS = MIN_WIDTH..10_000
        val HEIGHTS = MIN_HEIGHT..10_000
    }
}
