package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.epg.StoredGuideChannel
import io.github.zimbrel.qorvel.core.epg.StoredProgramme
import io.github.zimbrel.qorvel.core.epg.StoredText
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What a batch of programmes writes, several rows at a time. Fictive values only. */
class GuideBatchTest {

    private val driver = RecordingDriver(inMemoryDriver())
    private val database = createDatabase(driver)
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private val vault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io)
    private val guides = GuideStore(database, vault, EpgMatchStore(database, io), FixedClock(FIXED_INSTANT), io)
    private val content = GuideContentStore(database, io)

    private lateinit var staged: GuideImport
    private var channel = 0L

    @AfterTest
    fun closeDriver() = driver.close()

    private fun test(body: suspend TestScope.() -> Unit) = testScope.runTest {
        val guideId = guides.add("http://example.invalid/guide.xml")
        staged = GuideImport(guideId, database.epgSourceQueries.selectById(guideId).executeAsOne().url_cipher, offsetMinutes = 0)
        content.stageChannels(staged, listOf(StoredGuideChannel("one", "One")))
        channel = content.channelIds(staged).getValue("one")
        body()
    }

    private fun programme(start: Int, vararg titles: String?) = StagedProgramme(
        channel,
        StoredProgramme(
            start.toLong(), start + 1L, "Category $start", "CSA\t$start",
            titles.mapIndexed { index, title -> StoredText("l$index", title, "Subtitle $start", "Description $start $index") },
        ),
    )

    private suspend fun stage(vararg batch: StagedProgramme) = content.stageProgrammes(staged, batch.toList())

    /** The start of each programme with its titles in their order; every other column is checked on the way. */
    private fun stored(): List<Pair<Int, List<String?>>> {
        val texts = driver.rows("SELECT programme_id, lang, title, sub_title, description FROM programme_text ORDER BY rowid").groupBy { it[0] }
        return driver.rows("SELECT id, start, stop, categories, ratings, epg_channel_id FROM programme ORDER BY start").map { row ->
            val start = row[1]!!.toInt()
            assertEquals(listOf("${start + 1}", "Category $start", "CSA\t$start", "$channel"), row.drop(2))
            val own = texts[row[0]].orEmpty()
            own.forEachIndexed { index, text -> assertEquals(listOf("l$index", "Subtitle $start", "Description $start $index"), listOf(text[1], text[3], text[4])) }
            start to own.map { it[2] }
        }
    }

    /** The words that find each programme, by its start. */
    private fun indexed(): Map<Int, String?> =
        driver.rows("SELECT start, titles FROM programme_fts JOIN programme ON programme.id = docid").associate { it[0]!!.toInt() to it[1] }

    @Test
    fun everyProgrammeHasItsOwnRowsWhateverTheSizeOfTheBatch() = test {
        var start = 0
        val given = mutableListOf<Int>()
        for (size in 1..11) {
            val batch = List(size) { programme(start, "Titre $start", "Title $start").also { given += start++ } }
            assertEquals(size, stage(*batch.toTypedArray()))
        }

        assertEquals(given.map { it to listOf<String?>("Titre $it", "Title $it") }, stored())
        assertEquals(given.associateWith { "titre $it title $it" }, indexed())
    }

    @Test
    fun aProgrammeGivenTwiceKeepsItsFirstRowsAndLeavesNoneOnAnother() = test {
        assertEquals(6, stage(programme(0, "A"), programme(1, "B"), programme(0, "Twice"), programme(2, "C", "D"), programme(3, "E"), programme(1, "Again", "More"), programme(4, "F"), programme(5, "G")))
        assertEquals(1, stage(programme(5, "Late"), programme(6, "H")))
        assertEquals(0, stage(programme(6, "Alone")))

        assertEquals(listOf(0 to listOf("A"), 1 to listOf("B"), 2 to listOf("C", "D"), 3 to listOf("E"), 4 to listOf("F"), 5 to listOf("G"), 6 to listOf("H")), stored())
        assertEquals(mapOf(0 to "a", 1 to "b", 2 to "c d", 3 to "e", 4 to "f", 5 to "g", 6 to "h"), indexed())
        assertEquals("8", driver.rows("SELECT count(*) FROM programme_text").single().single())
    }

    @Test
    fun aProgrammeWithoutAWordIsInNoIndexAndMovesNoOther() = test {
        stage(programme(0), programme(1, null), programme(2, "Été\nà l’Opéra"), programme(3, "…"), programme(4, "Ça", null, "ça"), programme(5, ""))

        assertEquals(mapOf(2 to "ete a l opera", 4 to "ca"), indexed())
        assertEquals(listOf(emptyList(), listOf(null), listOf("Été\nà l’Opéra"), listOf("…"), listOf("Ça", null, "ça"), listOf("")), stored().map { it.second })
    }

    /** Otherwise the index is written piece by piece, and put together again all along an import. */
    @Test
    fun aBatchWritesOneSegmentOfTheIndexInFewStatements() = test {
        driver.statements.clear()
        stage(*Array(100) { programme(it, "Title $it") })

        assertEquals("1", driver.rows("SELECT count(*) FROM programme_fts_segdir").single().single())
        val writes = driver.statements.count { it.startsWith("INSERT") }
        assertTrue(writes <= 41, "$writes statements")
    }
}
