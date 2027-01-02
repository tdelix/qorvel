package io.github.zimbrel.qorvel.core.backup

import io.github.zimbrel.qorvel.core.crypto.RecoveryCode
import io.github.zimbrel.qorvel.core.crypto.RecoveryKeys
import io.github.zimbrel.qorvel.core.crypto.openBackup
import io.github.zimbrel.qorvel.core.crypto.sealBackup
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.ReminderEnd
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.device.SearchHistoryStore
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelCorrection
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.issued
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.sources.SecretField
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sync.JournalBench
import io.github.zimbrel.qorvel.core.sync.JournalCounters
import io.github.zimbrel.qorvel.core.sync.SealOutcome
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.io.Buffer
import kotlinx.io.readByteArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** Backups that go from one device of a vault to another, or come back. Fictive values only. */
class VaultBackupTest {
    private val drivers = List(2) { inMemoryDriver() }
    private val clock = SettableClock()
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private lateinit var tv: JournalBench
    private lateinit var other: JournalBench
    private lateinit var words: String

    @AfterTest
    fun closeDrivers() = drivers.forEach { it.close() }

    /** What is done here while [other] encrypts the credentials of a source it imports: it chose them, and writes nothing yet. Once. */
    private var meanwhile: (() -> Unit)? = null

    private fun runMeanwhile(sealed: String) {
        if (sealed.startsWith("{")) meanwhile?.also { meanwhile = null }?.invoke()
    }

    /** Two devices of one vault, of which [other] knows nothing but its own viewer. */
    private fun test(body: suspend () -> Unit) = testScope.runTest {
        tv = JournalBench.launch(drivers[0], clock, io)
        tv.profiles.ensureDefault()
        words = tv.makeVault()
        other = JournalBench.launch(drivers[1], clock, io, OTHER, onSeal = ::runMeanwhile)
        other.profiles.ensureDefault()
        tv.admit(other)
        later()
        body()
    }

    private fun later() {
        clock.instant += 1.minutes
    }

    private suspend fun JournalBench.export(): ByteArray {
        val to = Buffer()
        assertEquals(ExportOutcome.Done(emptyList()), backup.export(to))
        return to.readByteArray()
    }

    private suspend fun JournalBench.import(file: ByteArray, typed: String = words) = backup.import(Buffer().apply { write(file) }, typed)

    private suspend fun JournalBench.panel(name: String = "Panel", password: String = "fictive-pass"): String {
        val id = registry.add(name, SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", password))
        sql("UPDATE source SET last_refreshed_at = 1 WHERE id = '$id'")
        return id
    }

    /** On from 10 to 12 hours after the tests begin. */
    private val film = ListedProgramme(FIXED_INSTANT + 10.hours, FIXED_INSTANT + 12.hours, "The Film")

    private class Household(val source: String, val guide: String, val viewer: String, val child: String)

    private suspend fun JournalBench.fill(): Household {
        val source = panel()
        val guide = guides.add("https://example.invalid/guide.xml?key=fictive-key")
        guides.link(source, guide, GuideOrigin.MANUAL)
        val viewer = profiles.current().id
        val child = profiles.createChild("Zoé", pins.secretOf(Pin.of("1234")!!))!!
        profiles.setRatingCap(child, 12)
        editor.profile(viewer).addFavourite(Delivered(Channel(source, "one"), "One"))
        editor.profile(viewer).correctChannel(Delivered(Channel(source, "one"), "One"), ChannelCorrection.Logo("https://example.invalid/fictive.png"))
        history.add(viewer, Channel(source, "one"), 5.minutes)
        movies.write(viewer, source, "m1", 5_000, 90_000)
        movies.writeSeen(viewer, source, "m2")
        episodes.writeSeen(viewer, source, "s1", "e1")
        episodes.write(viewer, source, "s1", "e2", 5_000, 90_000)
        assertEquals(ReminderEnd.DONE, reminders.add(viewer, Channel(source, "one"), film))
        return Household(source, guide, viewer, child)
    }

    /** What the household shares, as this device holds it, credentials in clear. */
    private suspend fun JournalBench.shared(): List<String> = buildList {
        addAll(texts("SELECT 'source ' || id || type || name || ifnull(host, '-') || scheme || base_path || offset_minutes || ' ' || refresh_interval_ms || max_connections FROM source"))
        rows.all().forEach { source -> SecretField.entries.forEach { add("secret ${source.id} $it ${secrets.get(it.keyOf(source.id))}") } }
        guides.all().forEach { add("guide ${it.id} ${it.url} ${it.offsetMinutes}") }
        addAll(texts("SELECT 'link ' || source_id || epg_source_id FROM source_epg"))
        addAll(texts("SELECT 'profile ' || id || name || is_child || ifnull(pin_hash, '-') || ifnull(rating_cap, '-') FROM profile"))
        addAll(texts("SELECT 'history ' || profile_id || source_id || channel_key || watched_at || ' ' || watched_ms FROM history"))
        addAll(texts("SELECT 'movie ' || profile_id || source_id || movie_key || position_ms FROM movie_resume"))
        addAll(texts("SELECT 'movie seen ' || profile_id || source_id || movie_key || seen_at FROM movie_seen"))
        addAll(texts("SELECT 'episode ' || profile_id || source_id || series_key || episode_key || position_ms || ' ' || updated_at FROM episode_resume"))
        addAll(texts("SELECT 'last ' || profile_id || source_id || series_key || episode_key || updated_at FROM series_watched"))
        addAll(texts("SELECT 'seen ' || profile_id || source_id || series_key || episode_key || seen_at FROM episode_seen"))
        addAll(texts("SELECT 'reminder ' || profile_id || source_id || channel_key || start || stop || title || in_guide || created_at FROM reminder"))
        addAll(texts("SELECT 'element ' || record_id || element FROM overlay_set WHERE removed_at IS NULL AND record_id NOT LIKE 'source/%'"))
        addAll(texts("SELECT 'field ' || record_id || field || ifnull(value_text, '-') FROM overlay_field WHERE record_id LIKE 'channel_meta/%' AND field NOT LIKE 'logo'"))
    }.sorted()

    @Test
    fun whatOneDeviceHoldsComesToAnother() = test {
        val home = tv.fill()
        later()
        assertEquals(ImportOutcome.DONE, other.import(tv.export()))

        assertTrue(other.shared().containsAll(tv.shared()), "${tv.shared() - other.shared().toSet()}")
        assertEquals("fictive-pass", other.secrets.get(SecretField.PASSWORD.keyOf(home.source)))
        assertEquals("https://example.invalid/guide.xml?key=fictive-key", other.guides.get(home.guide)?.url)
        assertIs<PinAttempt.Right>(other.pins.attempt(home.child, Pin.of("1234")!!))
        assertEquals(OverlayValue.Text("https://example.invalid/fictive.png"), other.overlay.read("channel_meta/${home.source}/one")["logo"]?.value)
        assertNull(other.rows.get(home.source)?.last_refreshed_at, "its list is to be read here")
        // The next launch reads the same credentials.
        assertEquals(other.shared(), JournalBench.launch(drivers[1], clock, io, OTHER).shared())
    }

    @Test
    fun aBackupImportedTwiceOrWhereItWasMadeChangesNothing() = test {
        tv.fill()
        later()
        val file = tv.export()
        val before = tv.everything(isWithSettings = false)
        assertEquals(ImportOutcome.DONE, tv.import(file))
        assertEquals(before, tv.everything(isWithSettings = false))

        other.import(file)
        val once = other.everything(isWithSettings = false)
        later()
        assertEquals(ImportOutcome.DONE, other.import(file))
        assertEquals(once, other.everything(isWithSettings = false))
    }

    @Test
    fun aRefusedFileChangesNothing() = test {
        val file = tv.apply { fill() }.export()
        other.fill()
        val before = other.everything()
        val cut = listOf(0, 5, 50, 148, 400, file.size - 1).map { file.copyOf(it) }
        val altered = listOf(0, 20, 60, 100, 200, file.size - 1).map { at -> file.copyOf().also { it[at] = (it[at].toInt() xor 1).toByte() } }
        (cut + altered + file.plus(0)).forEachIndexed { index, bytes -> assertNotEquals(ImportOutcome.DONE, other.import(bytes), "$index") }
        assertEquals(ImportOutcome.UNKNOWN_FORMAT, other.import("A text file of any kind, longer than the head of a backup is. ".repeat(4).encodeToByteArray()))
        assertEquals(ImportOutcome.WRONG_WORDS, other.import(file, "abandon ".repeat(24)))
        assertEquals(ImportOutcome.WRONG_WORDS, other.import(file, ""))
        assertEquals(ImportOutcome.NOT_OPENED, other.import(file, "abandon ".repeat(23) + "art"))
        assertEquals(before, other.everything())
        assertEquals(ImportOutcome.DONE, other.import(file))
    }

    @Test
    fun aFailureHalfwayLeavesNothingBehind() = test {
        val home = tv.fill()
        val file = tv.export()
        other.panel("Mine")
        val before = other.everything(isWithSettings = false)
        val shared = other.shared()
        other.sql("CREATE TRIGGER fail_here BEFORE INSERT ON movie_resume BEGIN SELECT RAISE(ABORT, 'fictive'); END")
        val failure = assertFailsWith<Exception> { other.import(file) }.stackTraceToString()
        // One word alone may be of the exception as well.
        listOf("fictive-", words.split(" ").take(2).joinToString(" ")).forEach { assertFalse(it in failure, "in an exception") }
        other.sql("DROP TRIGGER fail_here")
        assertEquals(before, other.everything(isWithSettings = false))
        assertEquals(shared, other.shared())
        assertNull(other.secrets.get(SecretField.PASSWORD.keyOf(home.source)), "not even in memory")
        assertEquals(ImportOutcome.DONE, other.import(file))
    }

    @Test
    fun whatChangesHereDuringAnImportStays() = test {
        val home = tv.fill()
        other.import(tv.export())
        later()
        tv.registry.update(home.source, "Of the TV", SourceAddress("example.invalid"), null, SourceSecrets.Xtream("fictive-user", "later-pass"))
        tv.registry.setOffset(home.source, 60)
        tv.profiles.rename(home.child, "Léa")
        tv.profiles.setRatingCap(home.child, 16)
        val file = tv.export()
        later()
        meanwhile = {
            other.rows.update(home.source, "Of the other", SourceAddress("example.invalid"), null)
            other.profiles.rename(home.child, "Zoé B.")
        }
        assertEquals(ImportOutcome.DONE, other.import(file))
        assertNull(meanwhile, "it did run")
        val source = other.rows.get(home.source)!!
        assertEquals(listOf<Any?>("Of the other", 60L), listOf(source.name, source.offset_minutes.toLong()))
        assertEquals("later-pass", other.secrets.get(SecretField.PASSWORD.keyOf(home.source)))
        val child = other.profiles.all().single { it.id == home.child }
        assertEquals(listOf<Any?>("Zoé B.", 16), listOf(child.name, child.ratingCap))
        assertTrue(setOf("source/${home.source} name", "profile/${home.child} name").all { it in other.waiting() }, "still to be told")
    }

    /** The credentials that were about to be written are those of a source that is gone. */
    @Test
    fun aSourceDeletedHereDuringAnImportStaysDeleted() = test {
        val home = tv.fill()
        other.import(tv.export())
        later()
        tv.registry.update(home.source, "Of the TV", SourceAddress("example.invalid"), null, SourceSecrets.Xtream("fictive-user", "later-pass"))
        tv.profiles.rename(home.child, "Léa")
        val file = tv.export()
        later()
        meanwhile = { other.rows.delete(home.source) }
        assertEquals(ImportOutcome.DONE, other.import(file))
        assertNull(meanwhile, "it did run")
        assertNull(other.rows.get(home.source))
        assertEquals("0", other.texts("SELECT count(*) || '' FROM source_secret WHERE source_id = '${home.source}'").single())
        assertFalse("later-pass" in other.secrets.knownValues(), "nor in memory")
        assertEquals("Léa", other.profiles.all().single { it.id == home.child }.name, "and the rest came in")
    }

    /** The changes are of after the file, with nothing told in between; and the clock may have been set back meanwhile. */
    @Test
    fun anOldFileDoesNotTakeThePlaceOfWhatChangedSince() = listOf(1.hours, (-2).hours).forEach { shift ->
        val bench = VaultBackupTest()
        try {
            bench.changesSinceStay(shift)
        } finally {
            bench.closeDrivers()
        }
    }

    private fun changesSinceStay(shift: Duration) = test {
        val home = tv.fill()
        later()
        val file = tv.export()
        clock.instant += shift
        val channel = Channel(home.source, "one")
        tv.registry.update(home.source, "Renamed", SourceAddress("example.invalid"), null, SourceSecrets.Xtream("fictive-user", "later-pass"))
        tv.guides.delete(home.guide)
        tv.profiles.rename(home.child, "Léa")
        tv.editor.profile(home.viewer).removeFavourite(channel)
        tv.movies.writeSeen(home.viewer, home.source, "m1")
        tv.history.clear(home.viewer)
        val before = tv.shared()
        assertEquals(ImportOutcome.DONE, tv.import(file))
        assertEquals(before, tv.shared(), "$shift")
        assertEquals("later-pass", tv.secrets.get(SecretField.PASSWORD.keyOf(home.source)))

        // Nor does it once they are told.
        tv.told()
        assertEquals(ImportOutcome.DONE, tv.import(file))
        assertEquals(before, tv.shared(), "$shift, told")
    }

    @Test
    fun whatWasDeletedSinceDoesNotComeBack() = test {
        val home = tv.fill()
        later()
        val file = tv.export()
        later()
        tv.guides.unlink(home.source, home.guide)
        assertEquals(ImportOutcome.DONE, tv.import(file))
        assertEquals(emptyList(), tv.guides.guidesOf(home.source))
        assertIs<PinAttempt.Right>(tv.pins.attempt(home.child, Pin.of("1234")!!)).let { tv.profiles.delete(home.child, it.pass) }
        tv.registry.delete(home.source)
        assertEquals(ImportOutcome.DONE, tv.import(file))
        assertNull(tv.rows.get(home.source))
        assertNull(tv.secrets.get(SecretField.PASSWORD.keyOf(home.source)))
        assertFalse(tv.profiles.all().any { it.id == home.child })

        // And what the file says is deleted goes, even where it changed since.
        other.import(file)
        later()
        val deleted = tv.export()
        later()
        other.registry.setOffset(home.source, 60)
        assertEquals(ImportOutcome.DONE, other.import(deleted))
        assertNull(other.rows.get(home.source))
        assertNull(other.secrets.get(SecretField.PASSWORD.keyOf(home.source)))
        assertFalse(other.profiles.all().any { it.id == home.child })
        assertEquals(emptyList(), other.texts("SELECT channel_key FROM history"))
    }

    @Test
    fun aLaterFileBringsItsChanges() = test {
        val home = tv.fill()
        other.import(tv.export())
        later()
        tv.registry.update(home.source, "Renamed", SourceAddress("example.invalid"), null, SourceSecrets.Xtream("fictive-user", "later-pass"))
        tv.guides.follow(tv.guides.open(home.guide)!!, "https://example.invalid/moved.xml")
        tv.editor.profile(home.viewer).removeFavourite(Channel(home.source, "one"))
        tv.history.clear(home.viewer)
        tv.movies.writeSeen(home.viewer, home.source, "m1")
        assertEquals(ImportOutcome.DONE, other.import(tv.export()))
        assertTrue(other.shared().containsAll(tv.shared()), "${tv.shared() - other.shared().toSet()}")
        assertEquals("later-pass", other.secrets.get(SecretField.PASSWORD.keyOf(home.source)))
        assertEquals(emptySet(), other.editor.profile(home.viewer).favourites())
        assertEquals(listOf("0", "0"), listOf("history", "movie_resume").map { other.texts("SELECT count(*) || '' FROM $it").single() })

        later()
        tv.guides.delete(home.guide)
        assertEquals(ImportOutcome.DONE, other.import(tv.export()))
        assertNull(other.guides.get(home.guide))
    }

    @Test
    fun twoDevicesThatExchangeTheirFilesHoldTheSame() = test {
        val home = tv.fill()
        later()
        other.import(tv.export())
        later()
        other.fill()
        other.registry.update(home.source, "Of the other", SourceAddress("example.invalid"), null)
        other.profiles.rename(home.child, "Léa")
        later()
        tv.registry.update(home.source, "Of the TV", SourceAddress("example.invalid"), null, SourceSecrets.Xtream("fictive-user", "later-pass"))
        tv.panel("Another")
        val (mine, theirs) = tv.export() to other.export()
        assertEquals(ImportOutcome.DONE, tv.import(theirs))
        assertEquals(ImportOutcome.DONE, other.import(mine))
        assertEquals(tv.shared(), other.shared())
        assertEquals("Of the TV", other.rows.get(home.source)?.name)
        assertEquals("later-pass", other.secrets.get(SecretField.PASSWORD.keyOf(home.source)))
        assertEquals("Léa", tv.profiles.all().single { it.id == home.child }.name)
        assertEquals(3, tv.rows.all().size)
    }

    /** The journal tells it later with the clock value it has in the file. */
    @Test
    fun whatIsInTheFileIsStillToldAndNoLater() = test {
        val home = tv.fill()
        val waiting = tv.waiting()
        val file = tv.export()
        assertEquals(waiting, tv.waiting())
        later()
        other.import(file)
        val record = "source/${home.source}"
        val inFile = other.overlay.read(record).getValue("name").hlc
        tv.registry.setOffset(home.source, 60)
        val told = tv.told().of(record)
        assertEquals(inFile, told.getValue("name").hlc)
        assertTrue(told.getValue("offset_minutes").hlc > inFile)
        assertEquals(emptySet(), tv.waiting())
    }

    /** What an import brings here is told as it is in the file; what was changed here and lost to it is not told. */
    @Test
    fun whatAnImportBringsIsToldWithItsClock() = test {
        val home = tv.fill()
        other.import(tv.export())
        other.told()
        later()
        other.registry.setOffset(home.source, 30)
        later()
        tv.registry.setOffset(home.source, 60)
        other.import(tv.export())
        val file = tv.overlay.read("source/${home.source}").getValue("offset_minutes")
        assertEquals(setOf("source/${home.source} offset_minutes"), other.waiting())
        val told = other.told()
        assertEquals(listOf(file.value to file.hlc), told.fields.map { it.value to it.hlc })
        assertEquals(emptyList(), told.entries)
        other.import(tv.export())
        assertEquals(emptySet(), other.waiting(), "nothing new")
        assertEquals(60, other.rows.get(home.source)?.offset_minutes)
    }

    @Test
    fun aFileHoldsNothingThatCanBeRead() = test {
        val home = tv.fill()
        val file = tv.export()
        val text = file.decodeToString(throwOnInvalidSequence = false)
        assertEquals("QORVEL", text.take(6))
        listOf("fictive", "example.invalid", "Panel", "Zoé", home.source, home.viewer).forEach { assertFalse(it in text, it) }
            }

    @Test
    fun aSourceWhoseListWasNeverReadIsLeftOut() = test {
        val source = tv.registry.add("Panel", SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        val to = Buffer()
        assertEquals(ExportOutcome.Done(listOf(source)), tv.backup.export(to))
        other.import(to.readByteArray())
        assertNull(other.rows.get(source))
        // It can still be taken back without a trace.
        tv.registry.discard(source)
        assertEquals(emptyList(), tv.texts("SELECT record_id FROM overlay_set WHERE record_id = 'deleted_sources'"))
    }

    @Test
    fun withoutAVaultOrWithAWrongClockNothingIsWritten() = test {
        val file = tv.apply { fill() }.export()
        val alone = inMemoryDriver()
        try {
            val bench = JournalBench.launch(alone, clock, io)
            val to = Buffer()
            assertEquals(ExportOutcome.NoVault, bench.backup.export(to))
            assertEquals(ImportOutcome.NO_VAULT, bench.import(file))
            bench.profiles.ensureDefault()
            val theirs = bench.makeVault()
            listOf(words, theirs).forEach { assertEquals(ImportOutcome.OTHER_VAULT, bench.import(file, it)) }
            assertEquals(0, to.size)
        } finally {
            alone.close()
        }
        val before = other.everything()
        clock.instant = FIXED_INSTANT - 400.days
        val late = JournalBench.launch(drivers[1], clock, io, OTHER)
        assertEquals(ImportOutcome.CLOCK_REFUSED, late.import(file))
        val to = Buffer()
        assertEquals(ExportOutcome.ClockRefused, late.backup.export(to))
        assertEquals(0, to.size)
        assertEquals(before, late.everything())
    }

    /** Signed by a device of the vault, and yet nothing that a device writes. */
    @Test
    fun whatNoDeviceWritesIsRefusedWhole() = test {
        tv.fill()
        val at = Hlc(FIXED_INSTANT.toEpochMilliseconds(), 0, OTHER).encode()
        fun field(record: String, name: String, value: String) = """{"record":"$record","field":"$name","value":$value,"clock":"$at"}"""
        fun profile(hash: String) =
            listOf("name" to "\"Eve\"", "is_child" to "0", "pin_hash" to "\"$hash\"", "pin_salt" to "\"00ff\"", "created_at" to "1").joinToString(",") { (name, value) -> field("profile/P", name, value) }
        val before = other.everything(isWithSettings = false)
        assertEquals(ImportOutcome.DAMAGED, other.import(sealedAs("[${field("layout/P", "ranking", "\"theme\"")},${profile("xyz")}]")))
        assertEquals(before, other.everything(isWithSettings = false))
        assertEquals(ImportOutcome.DONE, other.import(sealedAs("[${profile("00ff")}]")))
        assertTrue(other.profiles.all().any { it.name == "Eve" })
    }

    /** However a file says it, no source is asked for its list more often than the app lets anyone ask. */
    @Test
    fun aSourceIsNeverToBeReadMoreOftenThanAllowed() = test {
        val home = tv.fill()
        val at = Hlc(clock.instant.toEpochMilliseconds() + 1, 0, OTHER).encode()
        tv.export()
        val fields = listOf("source/${home.source}", "epg_source/${home.guide}").joinToString(",") { """{"record":"$it","field":"refresh_interval_ms","value":0,"clock":"$at"}""" }
        assertEquals(ImportOutcome.DONE, tv.import(sealedAs("[$fields]")))
        assertEquals(6.hours.inWholeMilliseconds, tv.rows.get(home.source)?.refresh_interval_ms)
        assertEquals(listOf("${6.hours.inWholeMilliseconds}"), tv.texts("SELECT refresh_interval_ms || '' FROM epg_source"))
    }

    /** Each device deleted the viewer that the other kept: someone has to be left who may open everything. */
    @Test
    fun anAdultIsAlwaysLeft() = test {
        val first = tv.profiles.current().id
        val second = tv.profiles.create("Second")!!
        other.import(tv.export())
        other.profiles.all().filter { it.id != first && it.id != second }.forEach { other.profiles.delete(it.id) }
        later()
        tv.profiles.delete(first)
        other.profiles.delete(second)
        assertEquals(ImportOutcome.DONE, other.import(tv.export()))
        assertEquals(1, other.profiles.all().count { !it.isChild })
        assertFalse(other.profiles.all().any { it.id == first || it.id == second })
        assertNotNull(other.profiles.current())
    }

    /** What the household told itself while the file was away is not held back by it. */
    @Test
    fun changesMadeAfterAnImportWinOverIt() = test {
        val home = tv.fill()
        clock.instant += 3.hours
        tv.registry.setOffset(home.source, 60)
        val file = tv.export()
        clock.instant -= 3.hours
        other.import(file)
        other.registry.setOffset(home.source, 90)
        assertEquals(SealOutcome.DONE, other.seal())
        assertEquals(ImportOutcome.DONE, other.import(file))
        assertEquals(90, other.rows.get(home.source)?.offset_minutes)
    }

    /** Nothing was told in between: neither what is watched nor the erasure had a clock value yet. */
    @Test
    fun anErasureTakesWhatWasWatchedElsewhereBeforeIt() = test {
        val home = tv.fill()
        other.import(tv.export())
        later()
        other.history.add(home.viewer, Channel(home.source, "before"), 5.minutes)
        other.history.add(home.viewer, Channel(home.source, "one"), 5.minutes)
        later()
        tv.history.clear(home.viewer)
        later()
        tv.history.add(home.viewer, Channel(home.source, "one"), 1.minutes)
        later()
        other.history.add(home.viewer, Channel(home.source, "after"), 5.minutes)
        assertEquals(ImportOutcome.DONE, other.import(tv.export()))
        assertEquals(tv.watched() + "after 300000", other.watched())
        later()
        assertEquals(ImportOutcome.DONE, tv.import(other.export()))
        assertEquals(setOf("one 60000", "after 300000"), tv.watched())
        assertEquals(tv.shared(), other.shared())
    }

    @Test
    fun anErasureLeavesWhatWasWatchedElsewhereAfterIt() = test {
        val home = tv.fill()
        other.import(tv.export())
        later()
        tv.history.clear(home.viewer)
        later()
        other.history.add(home.viewer, Channel(home.source, "after"), 5.minutes)
        assertEquals(ImportOutcome.DONE, tv.import(other.export()))
        assertEquals(setOf("after 300000"), tv.watched())
        later()
        assertEquals(ImportOutcome.DONE, other.import(tv.export()))
        assertEquals(setOf("after 300000"), other.watched())
    }

    private fun JournalBench.watched() = texts("SELECT channel_key || ' ' || watched_ms FROM history").toSet()

    @Test
    fun whatWasWatchedWaitsForItsSource() = test {
        val home = tv.fill()
        val whole = Json.parseToJsonElement(stateOf(tv.export())).jsonArray
        val (watched, rest) = whole.partition { listOf("history", "resume", "series_watched", "episodes_seen", "movies_seen", "reminder").any { name -> "\"$name/" in "$it" } }
        assertTrue(watched.isNotEmpty())
        assertEquals(ImportOutcome.DONE, other.import(sealedAs("$watched")))
        assertEquals(emptySet(), other.watched())
        assertEquals(ImportOutcome.DONE, other.import(sealedAs("$rest")))
        assertEquals(setOf("one 300000"), other.watched())
        assertEquals(listOf("m1"), other.texts("SELECT movie_key FROM movie_resume"))
        assertEquals(listOf("m2"), other.texts("SELECT movie_key FROM movie_seen"))
        assertEquals(listOf("e2", "e2", "e1"), listOf("episode_resume", "series_watched", "episode_seen").flatMap { other.texts("SELECT episode_key FROM $it") })
        assertEquals(1, other.reminders.follow(home.viewer, "en").first().size)
        assertEquals(home.source, other.rows.all().single().id)
    }

    /** What each did last stays, whatever the file says. */
    @Test
    fun whatWasWatchedOfASeriesSinceTheFileStays() = test {
        val home = tv.fill()
        tv.episodes.write(home.viewer, home.source, "s1", "e3", 5_000, 90_000)
        val file = tv.export()
        assertEquals(ImportOutcome.DONE, other.import(file))
        later()
        other.episodes.writeSeen(home.viewer, home.source, "s1", "e2")
        other.episodes.write(home.viewer, home.source, "s1", "e3", 8_000, 90_000)
        assertEquals(ImportOutcome.DONE, other.import(file))
        assertNull(other.episodes.read(home.viewer, home.source, "s1", "e2"), "seen since")
        assertEquals(8_000L, other.episodes.read(home.viewer, home.source, "s1", "e3")?.positionMs)
        assertEquals(setOf("e1", "e2"), other.episodes.seenOf(home.viewer, home.source, "s1").first())
    }

    /** A long series, and all that a vault made late has to tell. */
    @Test
    fun thousandsOfEpisodesSeenComeToAnother() = testScope.runTest {
        tv = JournalBench.launch(drivers[0], clock, io)
        tv.profiles.ensureDefault()
        val viewer = tv.profiles.current().id
        val source = tv.panel()
        tv.database.transaction {
            repeat(2_000) { tv.database.episodeSeenQueries.write(viewer, source, "s${it % 4}", "e$it", 1_000L + it) }
        }
        words = tv.makeVault()
        other = JournalBench.launch(drivers[1], clock, io, OTHER)
        other.profiles.ensureDefault()
        tv.admit(other)
        later()
        assertEquals(ImportOutcome.DONE, other.import(tv.export()))
        assertEquals("2000 ${(0 until 2_000).sumOf { 1_000L + it }}", other.texts("SELECT count(*) || ' ' || sum(seen_at) FROM episode_seen").single())
    }

    /** Neither a file of before nor one made since brings it back. */
    @Test
    fun aReminderOfAnotherDayIsNotTakenFromAFile() = test {
        tv.fill()
        val old = tv.export()
        assertTrue("\"reminder/" in stateOf(old))
        clock.instant = FIXED_INSTANT + 37.hours
        assertFalse("\"reminder/" in stateOf(tv.export()))
        assertEquals(ImportOutcome.DONE, other.import(old))
        assertEquals(emptyList(), other.texts("SELECT id FROM reminder") + other.texts("SELECT record_id FROM overlay_field WHERE record_id LIKE 'reminder/%'"))
        assertEquals(setOf("one 300000"), other.watched(), "and the rest came in")
    }

    @Test
    fun whatALaterVersionWroteIsKept() = test {
        val at = Hlc(FIXED_INSTANT.toEpochMilliseconds(), 0, OTHER).encode()
        val unknown = """{"record":"layout/P","field":"of_a_later_version","value":"some","clock":"$at"}"""
        assertEquals(ImportOutcome.DONE, tv.import(sealedAs("""[$unknown,{"of":"no form"}]""")))
        assertTrue(unknown in stateOf(tv.export()))
    }

    /** The movies seen and the recordings, whether this version does something of them or not: the rest of the file comes in, and nothing of it is lost on the way to a third. */
    @Test
    fun theMoviesSeenAndTheRecordingsGoFromFileToFile() = test {
        val home = tv.fill()
        val at = Hlc(clock.instant.toEpochMilliseconds(), 0, OTHER).encode()
        fun told(record: String, field: String, value: String) = """{"record":"$record","field":"$field","value":$value,"clock":"$at"}"""
        val written = listOf(
            told("movies_seen/${home.viewer}/${home.source}", "movie/m7", "5"),
            told("recording/R", "source", "\"${home.source}\""),
            told("recording/R", "start", "1797069600000"),
            told("recording_rule/U", "title", "\"The Film\""),
            told("recording_state/R", "state", "\"DONE\""),
            told("resume/${home.viewer}/recording/R", "position_ms", "60000"),
        )
        assertEquals(ImportOutcome.DONE, tv.import(sealedAs("[${(written + told("setting/later", "value", "\"kept\"")).joinToString(",")}]")))
        assertEquals(ImportOutcome.DONE, other.import(tv.export()))
        val passedOn = stateOf(other.export())
        written.forEach { assertTrue(it in passedOn, it) }
        assertEquals(tv.shared(), other.shared().filter { it in tv.shared() })
    }

    @Test
    fun aSourceWhoseSecretsAreLostIsNamed() = test {
        val home = tv.fill()
        tv.export()
        tv.secrets.remove(SecretField.PASSWORD.keyOf(home.source))
        assertEquals(ExportOutcome.Done(listOf(home.source)), tv.backup.export(Buffer()))
    }

    /** Its guide or the logo of one of its channels: the file does not bring them back either. */
    @Test
    fun aSourceWhoseGuideOrLogoCannotBeReadIsNamed() = test {
        val home = tv.fill()
        listOf(
            "UPDATE epg_source SET url_cipher = x'00'" to "a guide",
            "UPDATE overlay_field SET value_cipher = x'00' WHERE field = 'logo'" to "a logo",
        ).forEach { (loss, what) ->
            tv.overlay.write("channel_meta/${home.source}/one", mapOf("logo" to OverlayValue.Text("https://example.invalid/logo.png"))).issued()
            assertEquals(ExportOutcome.Done(emptyList()), tv.backup.export(Buffer()), what)
            val before = tv.texts("SELECT hex(url_cipher) FROM epg_source").single()
            tv.sql(loss)
            assertEquals(ExportOutcome.Done(listOf(home.source)), tv.backup.export(Buffer()), what)
            tv.sql("UPDATE epg_source SET url_cipher = x'$before'")
        }
    }

    /** What the file stands for is not missing where it is read, though the journal does not have it any more. */
    @Test
    fun aFileTellsWhichEntriesItStandsFor() = test {
        tv.fill()
        tv.seal()
        val author = tv.household.open()!!.use { it.author }
        val written = JournalCounters(tv.database).writtenBy(author)
        assertEquals(1, written.size)
        val file = tv.export()
        assertEquals(ImportOutcome.DONE, other.import(file))
        assertEquals(written, JournalCounters(other.database).held())
        // The other one tells it in its turn.
        assertEquals(ImportOutcome.DONE, tv.import(other.export()))
        assertEquals(written, JournalCounters(tv.database).held().filterKeys { it == author })
    }

    /** They are of the device they were done on. */
    @Test
    fun aBackupHoldsNoSearch() = test {
        val home = tv.fill()
        SearchHistoryStore(tv.settings).add(home.viewer, "zebrafilm", showsAdults = false)
        SearchHistoryStore(tv.settings).add(home.child, "zebradessin", showsAdults = false)
        val file = tv.export()
        val state = stateOf(file)
        assertTrue("fictive.png" in state, "what is to be there is")
        assertFalse("zebra" in state || "search_history" in state)
        assertEquals(ImportOutcome.DONE, other.import(file))
        assertEquals(emptyList(), other.texts("SELECT key FROM device_setting WHERE instr(key, 'search_history') > 0"))
    }

    private suspend fun stateOf(file: ByteArray): String = tv.household.open()!!.use { vault ->
        (RecoveryCode.read(words) as RecoveryCode.Reading.Valid).entropy.use(RecoveryKeys::of).use { keys ->
            openBackup(Buffer().apply { write(file) }, keys, vault.keyring).use { "${it.state}" }
        }
    }

    /** A backup of [state], as a device of the vault could sign it. */
    private suspend fun sealedAs(state: String): ByteArray = tv.household.open()!!.use { vault ->
        Buffer().also { sealBackup(it, vault.keyring, vault.author, vault.pairs.signing.privateKey, emptyMap(), Json.parseToJsonElement(state).jsonArray) }.readByteArray()
    }

    private companion object {
        const val OTHER = "00000000-0000-4000-8000-0000000000b2"
    }
}
