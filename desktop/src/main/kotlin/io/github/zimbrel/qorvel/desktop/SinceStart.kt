package io.github.zimbrel.qorvel.desktop

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The time since this PC started, its sleep included, which the clock of Java leaves out on Linux; never its hour, which may go back. Where the system
 * does not tell it in [uptime], the clock of Java alone.
 */
internal fun sinceStart(uptime: Path = Path.of("/proc/uptime")): Duration = try {
    Files.readString(uptime).substringBefore(' ').toDouble().seconds
} catch (_: IOException) {
    System.nanoTime().nanoseconds
} catch (_: NumberFormatException) {
    System.nanoTime().nanoseconds
}
