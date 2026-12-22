package io.github.zimbrel.qorvel.tv.player

import java.io.File

/**
 * Finds what ties the sources of this module to an app: a package declared outside tv.player, or any name of
 * app-tv's package (import, star import, fully qualified reference) that is not tv.player or one of its
 * subpackages. Read by PlayerPackageIsolationTest.
 */
object PlayerPackageIsolation {
    /** The source sets that ship, relative to the module directory, the working directory of its JVM tests. */
    val SOURCE_DIRS = listOf("commonMain", "jvmAndAndroidMain", "androidMain").map { "src/$it/kotlin" }

    private const val APP_PACKAGE = "io.github.zimbrel.qorvel.tv"
    private const val PLAYER_PACKAGE = "$APP_PACKAGE.player"

    /** What plays a channel and holds its state, which keeps its package where the TV found it: it too names nothing of a screen. */
    private const val LIVE_PACKAGE = "$APP_PACKAGE.live"
    private val packageLine = Regex("""^\s*package\s+([\w.]+)""", RegexOption.MULTILINE)

    // A name of app-tv's package followed by a dot and more, or by `.*` in a star import.
    private val appName = Regex("""\b${Regex.escape(APP_PACKAGE)}(\.(?:\*|[\w.]*\w))""")

    /** One message per violation, naming the file (relative to [root]) and the offending name. */
    fun violations(root: File): List<String> =
        root.walk()
            .filter { it.isFile && it.extension == "kt" }
            .sortedBy { it.path }
            .flatMap { file -> violationsIn(file.relativeTo(root).invariantSeparatorsPath, file.readText()) }
            .toList()

    private fun violationsIn(path: String, text: String): List<String> {
        val declared = packageLine.find(text)?.groupValues?.get(1)
        val packageViolation = declared
            ?.takeUnless { isPlayer(it) }
            ?.let { "$path: declares package $it, outside $PLAYER_PACKAGE" }
        val body = packageLine.replaceFirst(text, "")
        val nameViolations = appName.findAll(body)
            .map { it.value }
            .filterNot { isPlayer(it) }
            .distinct()
            .map { "$path: uses $it, outside $PLAYER_PACKAGE" }
        return listOfNotNull(packageViolation) + nameViolations
    }

    private fun isPlayer(name: String) = listOf(PLAYER_PACKAGE, LIVE_PACKAGE).any { name == it || name.startsWith("$it.") }
}
