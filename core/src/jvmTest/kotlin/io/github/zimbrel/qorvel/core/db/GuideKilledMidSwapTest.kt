package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.epg.StoredGuideChannel
import io.github.zimbrel.qorvel.core.epg.StoredProgramme
import io.github.zimbrel.qorvel.core.epg.StoredText
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.net.Validators
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.StreamRef
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What a process killed in the middle of the swap of a guide leaves: the files of the database and of its journal as they were at that
 * instant, opened again. The old guide must be there whole, and nothing of the new one. Fictive values only.
 */
class GuideKilledMidSwapTest {

    private val folder = createTempDirectory("guide-killed").toFile()
    private val live = File(folder, "live.db")
    private val killed = File(folder, "killed")

    @AfterTest
    fun tearDown() {
        folder.deleteRecursively()
    }

    private fun programme(title: String, at: Int) = StoredProgramme(
        start = FIXED_INSTANT.toEpochMilliseconds() + at * HOUR_MS,
        stop = FIXED_INSTANT.toEpochMilliseconds() + (at + 1) * HOUR_MS,
        categories = null,
        ratings = null,
        texts = listOf(StoredText("", title, null, "Description")),
    )

    private fun test(journalMode: String, body: (isKilled: () -> Boolean) -> Unit) {
        val driver = RecordingDriver(DriverFactory(live.path).createDriver())
        driver.execute(null, "PRAGMA journal_mode = $journalMode", 0, null)
        // A page cache of a page, so that what a transaction wrote goes to the files before it ends, as it does for a large guide.
        driver.execute(null, "PRAGMA cache_size = 1", 0, null)
        val database = createDatabase(driver)
        val scope = TestScope()
        val io = StandardTestDispatcher(scope.testScheduler)
        val clock = SettableClock()
        val vault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io)
        val matches = EpgMatchStore(database, io)
        val guides = GuideStore(database, vault, matches, clock, io)
        val content = GuideContentStore(database, io)
        var isKilled = false
        driver.beforeExecute = { sql ->
            // The two owners changed, the guide not yet dated: the swap is half written.
            if (!isKilled && sql.startsWith("UPDATE epg_source")) {
                isKilled = true
                killed.mkdirs()
                live.parentFile.listFiles().orEmpty().filter { it.isFile && it.name.startsWith("live.db") }.forEach { it.copyTo(File(killed, it.name)) }
            }
        }
        scope.runTest {
            val sources = SourceStore(database, clock)
            val source = sources.add(SourceType.XTREAM, "Fictive", SourceAddress("example.invalid"))
            ChannelStore(database, vault, io).replaceCache(
                source,
                channels = listOf(ReadChannel(key = "0", name = "Channel 0", tvgId = "0.fr", stream = StreamRef.ProviderId("0"))),
            )
            val guideId = guides.add("http://example.invalid/guide.xml")

            suspend fun import(prefix: String) {
                val staged = GuideImport(guideId, database.epgSourceQueries.selectById(guideId).executeAsOne().url_cipher, offsetMinutes = 0)
                content.stageChannels(staged, listOf(StoredGuideChannel("0.fr", "0.fr")))
                val id = content.channelIds(staged).getValue("0.fr")
                content.stageProgrammes(staged, (0 until PROGRAMMES).map { StagedProgramme(id, programme("$prefix $it", it)) })
                matches.putInPlace(staged, emptyMap(), anyway = true) { content.swap(staged, clock.now(), Validators.NONE) }
            }
            import("old")
            isKilled = false
            killed.deleteRecursively()
            import("new")
            body { isKilled }
        }
        driver.close()
    }

    /** The titles of the programmes of the guide in the copy of the files taken mid-swap, opened as the next start of the app does. */
    private fun titlesAfterTheKill(): List<String> {
        val reopened = DriverFactory(File(killed, "live.db").path).createDriver()
        try {
            assertEquals(listOf("ok"), reopened.rows("PRAGMA integrity_check").map { it[0] })
            return reopened.rows(
                "SELECT t.title FROM programme_text t JOIN programme p ON p.id = t.programme_id " +
                    "JOIN epg_channel c ON c.id = p.epg_channel_id " +
                    "WHERE c.epg_source_id IN (SELECT id FROM epg_source) ORDER BY p.start",
            ).map { it[0].orEmpty() }
        } finally {
            reopened.close()
        }
    }

    private fun check(journalMode: String) = test(journalMode) { isKilled ->
        assertTrue("the copy was taken in the middle of the swap", isKilled())
        val titles = titlesAfterTheKill()
        assertEquals("the old guide is whole, nothing of the new one", (0 until PROGRAMMES).map { "old $it" }, titles)
    }

    @Test
    fun theOldGuideIsWholeAfterAKillWithARollbackJournal() = check("DELETE")

    @Test
    fun theOldGuideIsWholeAfterAKillWithAWriteAheadLog() = check("WAL")

    private companion object {
        const val PROGRAMMES = 400
        const val HOUR_MS = 3_600_000L
    }
}
