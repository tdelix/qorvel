package io.github.zimbrel.qorvel.core.db

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.zimbrel.qorvel.core.epg.StoredGuideChannel
import io.github.zimbrel.qorvel.core.epg.StoredProgramme
import io.github.zimbrel.qorvel.core.epg.StoredText
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.net.Validators
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.search.SearchQuery
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.StreamRef
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import java.io.File
import java.util.Properties
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/**
 * A search of the guide while an import swaps it, on a database in a file in WAL mode, as the device has it: the reads of a search are of
 * one guide, never of the one before for some and of the one after for others. The import is another thread, with a connection of its own.
 */
class GuideSearchReadsTest {

    private val folder = File.createTempFile("search", "").let { it.delete(); it.mkdirs(); it }
    private val real = JdbcSqliteDriver("jdbc:sqlite:${File(folder, "search.db").path}", Properties(), QorvelDatabase.Schema)
    private val driver = RecordingDriver(real)
    private val database = createDatabase(driver)
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private val clock = SettableClock()
    private val vault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io)
    private val sources = SourceStore(database, clock)
    private val matches = EpgMatchStore(database, io)
    private val guides = GuideStore(database, vault, matches, clock, io)
    private val channels = ChannelStore(database, vault, io)
    private val content = GuideContentStore(database, io)
    private val lists = EffectiveListStore(database, vault, io)
    private val search = GuideSearch(database, clock, io)

    @AfterTest
    fun cleanUp() {
        driver.close()
        folder.deleteRecursively()
    }

    private fun programme(start: Duration, title: String, stop: Duration) = StoredProgramme(
        start = (FIXED_INSTANT + start).toEpochMilliseconds(),
        stop = (FIXED_INSTANT + stop).toEpochMilliseconds(),
        categories = null,
        ratings = null,
        texts = listOf(StoredText("", title, null, null)),
    )

    /** What the guide says of its channel, on the air now and later. */
    private fun content(version: String) = listOf(programme((-30).minutes, "News $version now", 30.minutes), programme(2.hours, "News $version later", 3.hours))

    private suspend fun stage(guideId: String, version: String): GuideImport {
        val staged = GuideImport(guideId, database.epgSourceQueries.selectById(guideId).executeAsOne().url_cipher, offsetMinutes = 0)
        content.stageChannels(staged, listOf(StoredGuideChannel("0.fr", "0.fr")))
        val ids = content.channelIds(staged)
        content.stageProgrammes(staged, content(version).map { StagedProgramme(ids.getValue("0.fr"), it) })
        return staged
    }

    @Test
    fun aSearchReadsOneGuideWhileAnImportSwapsItBetweenTwoOfItsReads() = testScope.runTest {
        // WAL, as the app asks of Android: the import is not held up by a read, nor a read by the import.
        driver.execute(null, "PRAGMA journal_mode=WAL", 0)
        val profile = ProfileStore(database, clock).also { it.ensureDefault() }.current().id
        val source = sources.add(SourceType.XTREAM, "Fictive", SourceAddress("example.invalid"))
        channels.replaceCache(source, channels = listOf(ReadChannel("0", "Channel 0", tvgId = "0.fr", catchup = null, stream = StreamRef.ProviderId("0"))))
        assertTrue(lists.compute(profile))
        val guideId = guides.add("http://example.invalid/guide.xml")
        guides.link(source, guideId, GuideOrigin.MANUAL)
        val first = stage(guideId, "old")
        assertTrue(matches.putInPlace(first, emptyMap(), anyway = true) { content.swap(first, clock.now(), Validators.NONE) } is GuideSwap.Done)
        val second = stage(guideId, "new")

        // The import lands as the search has read what is on the air, before it reads what is over and what is to come.
        var reads = 0
        driver.beforeRead = { sql ->
            if ("programme_fts MATCH" in sql && ++reads == 2) {
                // A swap dates the guide: another import is another minute.
                clock.instant = FIXED_INSTANT + 1.minutes
                var failure: Throwable? = null
                Thread { try { database.transaction { assertTrue(content.swap(second, clock.now(), Validators.NONE)) } } catch (e: Throwable) { failure = e } }
                    .apply { start() }.join()
                failure?.let { throw it }
            }
        }
        val found = search.programmes(profile, SearchQuery.of("news")!!, "fr", 10)
        driver.beforeRead = null
        assertEquals(6, reads, "the three reads of a search, and the three of the search made again once the guide changed")

        // All of one guide, or all of the other: what one of them gave on its channel, once the owners changed, is gone from the other reads.
        val titles = (found.onAir + found.past + found.coming).map { it.title }.sorted()
        assertTrue(titles in listOf(listOf("News old later", "News old now"), listOf("News new later", "News new now")), "one guide whole: $titles")
        // The next one is of the guide as it is now.
        assertEquals(listOf("News new now"), search.programmes(profile, SearchQuery.of("news")!!, "fr", 10).onAir.map { it.title })
    }
}
