package io.github.zimbrel.qorvel.tv.crash

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the apps write of themselves goes in the crash reports, and nothing there can tell a name or a key from any other word. So each line is a text of
 * the code, with no other value in it than the class of a failure, the HTTP status beside it, and the name of a task, which is a text of the code as well.
 */
class JournalLinesTest {

    private val sources = listOf(
        "src/main", "../app-mobile/src/main", "../desktop/src/main", "../ui-app/src/commonMain", "../ui-app/src/jvmAndAndroidMain", "../ui-app/src/androidMain",
        "../core/src/jvmAndAndroidMain/kotlin/io/github/zimbrel/qorvel/tv",
    ).flatMap { root -> File(root).walkTopDown().filter { it.isFile && it.extension == "kt" }.toList() }.associate { it.path to it.readText() }

    /** The calls of the sources that write something else. */
    private fun unforeseen(sources: Map<String, String>): List<String> =
        sources.flatMap { (file, text) -> WRITING.findAll(text).filterNot { LINE.matchesAt(text, it.range.last + 1) }.map { "$file: ${text.lineAt(it)}" } } +
            named(sources).flatMap { (name, files) ->
                val call = Regex("""(?<!fun )(?<![^-]> )(?<!class )\b$name\(\s*""")
                files.flatMap { (file, text) -> call.findAll(text).filterNot { NAME.matchesAt(text, it.range.last + 1) }.map { "$file: ${text.lineAt(it)}" } }
            }

    /** What is given the name of a task for the journal, each with the files that may call it. */
    private fun named(sources: Map<String, String>): List<Pair<String, Map<String, String>>> =
        sources.filterValues { WRITER in it }.flatMap { (file, text) ->
            NAMED.findAll(text).map { it.groupValues[2] to if ("private" in it.groupValues[1]) mapOf(file to text) else sources }
        }

    private fun String.lineAt(match: MatchResult) = substring(match.range.first).lineSequence().first()

    @Test
    fun noLineHoldsAValueThatIsNotForeseen() {
        assertTrue(sources.values.sumOf { WRITING.findAll(it).count() } >= 15)
        assertTrue(named(sources).map { it.first }.containsAll(listOf("orElse", "retried", "logFailure", "TitleCatalogue", "changing")))
        assertEquals(emptyList<String>(), unforeseen(sources))
    }

    @Test
    fun aLineMadeOfAnotherValueIsRefused() {
        listOf(
            """warn("no source: #{e.message}")""", """warn("#name is gone")""", """warn(name)""", """warn("gone: " + name)""", """journal.add("graph", "#url")""",
            """orElse(warn, "profile #name", null) { read() }""", """orElse(name, null) { read() }""",
        ).map { it.replace('#', '$') }.forEach { call ->
            val text = "suspend fun <T> orElse(warn: (String) -> Unit, what: String, onFailure: T, read: suspend () -> T): T = read()\nval it = $call\n"
            assertEquals(listOf("Made.kt: $call"), unforeseen(mapOf("Made.kt" to text)))
        }
    }

    private companion object {
        /** A text, and in it the values that are foreseen alone. */
        const val TEXT = """"(?:[^"\\$]|\$\{\w+(?:::class\.simpleName|\.logged\(\))}|\${'$'}what\b|\${'$'}why\b)*""""
        val WRITING = Regex("""(?<!fun )\b(?:warn|journal\.add)\(""")
        val LINE = Regex("""(?:"\w+", )?$TEXT\)""")
        val WRITER = Regex("""\b(?:warn|journal\.add|orElse)\(""")
        val NAMED = Regex("""((?:\w+ )*)(?:fun|class) (?:<[^>]*> )?(\w+)\(\s*(?:warn: \(String\) -> Unit, )?(?:private val )?what: String""")
        val NAME = Regex("""(?:warn, )?(?:$TEXT|what)\s*[,)]""")
    }
}
