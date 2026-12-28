package io.github.zimbrel.qorvel.desktop

import java.awt.Rectangle
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties

/** What the window had when it was closed, in dp; [x] and [y] are where its corner was, null when that is not known. */
data class WindowSize(val width: Int, val height: Int, val x: Int? = null, val y: Int? = null)

/**
 * This window where it can be seen, on one of [screens], each without what the system keeps of it: the one it had most of, else the first,
 * in the middle of it. No larger than that screen, and whole in it.
 */
internal fun WindowSize.seenOn(screens: List<Rectangle>): WindowSize {
    val first = screens.firstOrNull() ?: return copy(x = null, y = null)
    val own = if (x == null || y == null) null else Rectangle(x, y, width, height).let { window ->
        screens.map { it to it.intersection(window) }.filter { !it.second.isEmpty }.maxByOrNull { it.second.width.toLong() * it.second.height }?.first
    }
    val screen = own ?: first
    val width = minOf(width, screen.width)
    val height = minOf(height, screen.height)
    if (x == null || y == null) return WindowSize(width, height)
    if (own == null) return WindowSize(width, height, screen.x + (screen.width - width) / 2, screen.y + (screen.height - height) / 2)
    return WindowSize(width, height, x.coerceIn(screen.x, screen.x + screen.width - width), y.coerceIn(screen.y, screen.y + screen.height - height))
}

/**
 * The size and the place of the window, kept in the data folder between two runs. What was kept and is not a size a window can have (edited, or from a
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
        return if (width != null && height != null && width in WIDTHS && height in HEIGHTS) WindowSize(width, height, read.getProperty("x")?.toIntOrNull(), read.getProperty("y")?.toIntOrNull()) else DEFAULT
    }

    /** A size out of bounds is not kept. Nothing fails the app if the folder cannot be written. */
    fun save(size: WindowSize) {
        if (size.width !in WIDTHS || size.height !in HEIGHTS) return
        try {
            Files.createDirectories(file.parent)
            val kept = listOf("width" to size.width, "height" to size.height, "x" to size.x, "y" to size.y)
            Files.newOutputStream(file).use { Properties().apply { kept.forEach { (name, value) -> if (value != null) setProperty(name, "$value") } }.store(it, null) }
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
