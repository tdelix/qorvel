package io.github.zimbrel.qorvel.desktop.trial

import java.net.InetAddress
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.Locale

/** What one stream gave with one engine. Null: the engine does not say it. */
class Measure(
    val stream: String,
    val firstPictureMs: Long?,
    /** Of one processor: 100 is one of them busy. */
    val processor: Double,
    val allProcessors: Double?,
    /** The pictures the stream has in that time, those the window showed and those the engine says it lost. */
    val expected: Long,
    val shown: Long?,
    val lost: Long?,
    val memoryMb: Long?,
    val decoding: String,
    val connections: Int,
)

/** The file to send back: written line by line, for a trial that ends badly to leave what it measured. */
class Report(private val file: Path) {
    fun line(text: String = "") {
        Files.writeString(file, clean(text) + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND)
    }

    fun title(text: String) {
        line()
        line("== $text ==")
    }

    fun head() = line(COLUMNS.joinToString(" | ") { (name, width) -> name.padEnd(width) })

    fun measure(measure: Measure) = with(measure) {
        val values = listOf(
            stream, firstPictureMs?.toString() ?: "aucune", decimal(processor), decimal(allProcessors), expected.toString(),
            shown?.toString() ?: NOT_SAID, lost?.toString() ?: NOT_SAID, memoryMb?.toString() ?: NOT_SAID, decoding, connections.toString(),
        )
        line(COLUMNS.zip(values).joinToString(" | ") { (column, value) -> value.padEnd(column.second) })
    }

    private fun decimal(value: Double?) = value?.let { String.format(Locale.ROOT, "%.0f", it) } ?: NOT_SAID

    companion object {
        private const val NOT_SAID = "-"
        private const val HIDDEN = "(masqué)"
        private val COLUMNS = listOf(
            "Flux" to 22, "1re image ms" to 12, "Proc. %" to 7, "Tout proc. %" to 12, "Attendues" to 9, "Affichées" to 9, "Perdues" to 7,
            "Mém. Mo" to 7, "Décodage" to 14, "Connexions" to 10,
        )
        private val ADDRESS = Regex("""\b[a-z][a-z0-9+.-]*://\S+""", RegexOption.IGNORE_CASE)
        private val FOLDER = Regex("""(?<![\w.])/(?:[\w.+@-]+/)*[\w.+@-]+""")
        private val names: List<String> by lazy {
            listOfNotNull(System.getProperty("user.name"), System.getenv("HOSTNAME"), runCatching { InetAddress.getLocalHost().hostName }.getOrNull())
        }

        /** [text] without an address, a folder, nor any of the [names] of the user and the computer: a library may put one in what it says. */
        fun clean(text: String, names: List<String> = Companion.names): String =
            names.filter { it.length > 1 }.fold(text.replace(ADDRESS, HIDDEN).replace(FOLDER, HIDDEN)) { cleaned, name ->
                cleaned.replace(Regex("""(?<!\w)${Regex.escape(name)}(?!\w)""", RegexOption.IGNORE_CASE), HIDDEN)
            }
    }
}
