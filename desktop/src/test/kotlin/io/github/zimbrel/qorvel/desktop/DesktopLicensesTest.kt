package io.github.zimbrel.qorvel.desktop

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The packages give the license of every library they hold, at the version they hold it: a library that comes in, or changes version, is looked
 * up in its archive, its POM or the repository of its author, then written in `packaging/licenses/libraries.tsv`. `:desktop:test` reads what goes
 * into the packages, `:desktop:packageTest` what the image holds.
 */
class DesktopLicensesTest {
    private val folder = File(System.getProperty("qorvel.licenses"))
    private val packaged = System.getProperty("qorvel.libraries").split(',')
    private val rows = folder.resolve("libraries.tsv").readLines().filterNot { it.startsWith("#") }.map { it.split('\t') }

    @Test
    fun everyLibraryOfThePackagesHasAKnownLicenseAtItsVersion() {
        assertTrue(packaged.size > 50, "the libraries of the packages are not told: $packaged")
        val known = rows.map { (name, version) -> "$name:$version" }
        assertEquals(emptyList(), packaged - known.toSet(), "no known license: look it up at this version, then write it in packaging/licenses/libraries.tsv")
        assertEquals(emptyList(), known - packaged.toSet(), "no longer in the packages")
        assertEquals(known.distinct(), known)
    }

    @Test
    fun everyLicenseIsNamedAndItsTextsAreThere() {
        rows.forEach { row ->
            assertEquals(4, row.size, "$row")
            assertTrue(row[2].isNotBlank(), "${row[0]} names no license")
            row[3].split(' ').forEach { assertTrue(folder.resolve(it).isWrittenIn(), "${row[0]}: $it") }
        }
    }

    @Test
    fun theNoticeTellsOfEveryTextAndEveryTextItTellsOfIsThere() {
        val told = Regex("""[\w.-]+\.txt""").findAll(folder.resolve("NOTICE.txt").readText()).map { it.value }.toSet() - "NOTICE.txt"
        // Those of what is no library: the app, its font, its channels.
        (told + listOf("qorvel.txt", "archivo-ofl.txt", "unlicense.txt")).forEach { assertTrue(folder.resolve(it).isWrittenIn(), it) }
        val texts = folder.list().orEmpty().filter { it.endsWith(".txt") }.toSet() - "NOTICE.txt"
        assertEquals(emptySet(), texts - told - rows.flatMap { it[3].split(' ') }.toSet(), "of nothing that is packaged")
    }

    private fun File.isWrittenIn() = isFile && readText().isNotBlank()
}
