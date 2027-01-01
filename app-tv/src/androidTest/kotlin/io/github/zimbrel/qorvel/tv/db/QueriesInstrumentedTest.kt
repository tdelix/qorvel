package io.github.zimbrel.qorvel.tv.db

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import io.github.zimbrel.qorvel.core.classify.CountryOrigin
import io.github.zimbrel.qorvel.core.classify.ThemeOrigin
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.address
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.epg.GuideMatchMethod
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.model.Subscription
import io.github.zimbrel.qorvel.core.refresh.RefreshFailure
import io.github.zimbrel.qorvel.core.sources.CatchupMode
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamStreamFormat
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.lang.reflect.Modifier

/**
 * Runs every SQLDelight query of :core once on the system SQLite of API 24 (3.9), which the JVM
 * driver of the unit tests does not have. Whoever adds a query exercises it here and lists it
 * in [EXERCISED]; [everyGeneratedQueryIsExercised] fails until it does.
 */
@RunWith(AndroidJUnit4::class)
class QueriesInstrumentedTest {

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var driver: SqlDriver
    private lateinit var db: QorvelDatabase

    @Before
    fun openDatabase() {
        context.deleteDatabase(DB_NAME)
        driver = DriverFactory(context, DB_NAME).createDriver()
        db = createDatabase(driver)
    }

    @After
    fun closeDatabase() {
        driver.close()
        context.deleteDatabase(DB_NAME)
    }

    @Test
    fun deviceSettingQueries() {
        val queries = db.deviceSettingQueries
        queries.replace("render_level", "low", 1L)
        queries.replace("render_level", "high", 2L)

        val row = queries.selectByKey("render_level").executeAsOne()
        assertEquals("high", row.value_)
        assertEquals(2L, row.updated_at)
        assertEquals(1L, queries.count().executeAsOne())

        queries.replace("device_id", "kept", 3L)
        queries.deleteByKey("render_level")
        assertNull(queries.selectByKey("render_level").executeAsOneOrNull())
        assertEquals("kept", queries.selectByKey("device_id").executeAsOne().value_)

        listOf("engine.a", "engine.b", "engines").forEach { queries.replace(it, "libvlc", 4L) }
        assertEquals(setOf("engine.a", "engine.b"), queries.selectBetween("engine.", "engine/").executeAsList().map { it.key }.toSet())
        assertEquals(2L, queries.countBetween("engine.", "engine/").executeAsOne())
        queries.deleteBetween("engine.", "engine/")
        assertEquals(2L, queries.count().executeAsOne())
    }

    @Test
    fun vaultQueries() {
        assertNull(db.vaultQueries.selectOne().executeAsOneOrNull())
        db.vaultQueries.insert(ByteArray(16), ByteArray(32), ByteArray(32), 5L)
        assertEquals(listOf(0L, 5L), db.vaultQueries.selectOne().executeAsOne().let { listOf(it.last_counter, it.created_at) })

        assertNull(db.keyringQueries.selectLatest().executeAsOneOrNull())
        listOf(2L, 1L).forEach { db.keyringQueries.insert(it, 1L, ByteArray(32), byteArrayOf(it.toByte()), 6L) }
        assertEquals(2L, db.keyringQueries.selectLatest().executeAsOne().version)

        db.vaultQueries.updateLastCounter(3L)
        assertEquals(3L, db.vaultQueries.selectOne().executeAsOne().last_counter)

        db.vaultQueries.updateRecovery(ByteArray(32) { 1 }, ByteArray(32) { 2 })
        val vault = db.vaultQueries.selectOne().executeAsOne()
        assertArrayEquals(ByteArray(32) { 1 }, vault.recovery_x25519)
        assertArrayEquals(ByteArray(32) { 2 }, vault.recovery_ed25519)
        assertEquals("the rest is kept", listOf(3L, 5L), listOf(vault.last_counter, vault.created_at))

        val keyrings = db.keyringQueries
        assertArrayEquals(byteArrayOf(1), keyrings.selectVersion(1L).executeAsOne().sealed_)
        assertNull(keyrings.selectVersion(3L).executeAsOneOrNull())
        assertEquals(listOf(1L, 2L), keyrings.selectAll().executeAsList().map { it.version })
        keyrings.deleteAfter(1L)
        assertEquals(listOf(1L), keyrings.selectAll().executeAsList().map { it.version })
        keyrings.deleteAll()
        assertNull(keyrings.selectLatest().executeAsOneOrNull())
        db.vaultQueries.deleteAll()
        assertNull(db.vaultQueries.selectOne().executeAsOneOrNull())
    }

    @Test
    fun outboxQueries() {
        val queries = db.outboxQueries
        queries.note("record-1", "one", false, 5L)
        queries.note("record-1", "two", true, 6L)
        queries.note("record-1", "one", false, 7L)
        val waiting = queries.selectWaiting(0L, 10L).executeAsList()
        assertEquals(listOf("two" to 6L, "one" to 7L), waiting.map { it.item to it.created_at })
        assertEquals(listOf("one"), queries.selectWaiting(waiting.first().id, 10L).executeAsList().map { it.item })
        assertEquals(listOf(true, false), queries.selectWaitingOf("record-1").executeAsList().map { it.is_element })
        assertEquals(listOf("two"), queries.selectWaitingMentioning("two").executeAsList().map { it.item })
        // By what it is about: the same text may name a field and an element.
        assertEquals(7L, queries.selectWaitingItem("record-1", false, "one").executeAsOne().created_at)
        assertNull(queries.selectWaitingItem("record-1", true, "one").executeAsOneOrNull())
        val ids = waiting.map { it.id }
        assertEquals(ids, queries.selectUndated(0L, 10L).executeAsList().map { it.id })
        assertEquals(ids.drop(1), queries.selectUndated(ids.first(), 10L).executeAsList().map { it.id })
        assertEquals(ids.take(1), queries.selectUndated(0L, 1L).executeAsList().map { it.id })
        queries.markDated(ids.take(1) + -1L)
        assertEquals(listOf("one"), queries.selectUndated(0L, 10L).executeAsList().map { it.item })
        assertEquals("it waits all the same", listOf("two" to -1L, "one" to 7L), queries.selectWaiting(0L, 10L).executeAsList().map { it.item to it.created_at })
        assertEquals(2L, queries.countAmong(ids + -1L).executeAsOne())
        queries.deleteAmong(ids)
        assertEquals(0L, queries.countAmong(ids).executeAsOne())

        db.overlayFieldQueries.replace("record-1", "name", "One", null, 8L, 0L, "device", null, null)
        db.overlaySetQueries.replace("record-2", "one", "tag-1", null)
        db.overlaySetQueries.replace("record-2", "one", "tag-2", 1L)
        fun itemsAndDates() = queries.selectWaiting(0L, 10L).executeAsList().map { it.item to it.created_at }
        queries.noteOverlayFields()
        queries.noteOverlaySets()
        assertEquals("they have their clock values already", listOf("name" to -1L, "one" to -1L), itemsAndDates())
        assertEquals(emptyList<String>(), queries.selectUndated(0L, 10L).executeAsList().map { it.item })
        queries.note("record-1", "name", false, 8L)
        queries.noteMissing("record-2", "one", true, 9L)
        assertEquals("the one that waits stays as it is", listOf("one" to -1L, "name" to 8L), itemsAndDates())
        queries.deleteAmong(listOf(queries.selectWaitingItem("record-2", true, "one").executeAsOne().id))
        queries.noteMissing("record-2", "one", true, 9L)
        queries.noteOverlayFields()
        queries.noteOverlaySets()
        assertEquals("both keep the date of their change", listOf("name" to 8L, "one" to 9L), itemsAndDates())

        listOf(2L, 1L).forEach { queries.insertSealed(it, ByteArray(16) { _ -> it.toByte() }, byteArrayOf(1), 5L) }
        assertEquals(listOf(1L, 2L), queries.selectSealed(10L).executeAsList().map { it.counter })
        assertEquals(2, queries.selectWaiting(0L, 10L).executeAsList().size)

        val last = queries.selectLastWaiting().executeAsOne()
        assertEquals(last, queries.selectWaitingItem("record-2", true, "one").executeAsOne().id)
        queries.markDated(listOf(last))
        assertEquals(listOf("name"), queries.selectUndated(0L, 10L).executeAsList().map { it.item })
        queries.noteDated("record-1", "name", false)
        assertEquals(emptyList<String>(), queries.selectUndated(0L, 10L).executeAsList().map { it.item })
        assertEquals(listOf("name"), db.overlayFieldQueries.selectAll().executeAsList().map { it.field_ })
        assertEquals(listOf("tag-1", "tag-2"), db.overlaySetQueries.selectAll().executeAsList().map { it.tag })

        val second = queries.selectSealedAfter(1L, 10L).executeAsList().single()
        assertEquals(2L, second.counter)
        queries.updateSealed(ByteArray(16) { 9 }, byteArrayOf(7), second.id)
        val again = queries.selectSealedAfter(0L, 10L).executeAsList()
        assertEquals("under the same numbers", listOf(1L, 2L), again.map { it.counter })
        assertArrayEquals(ByteArray(16) { 9 }, again.last().entry_id)
        assertArrayEquals(byteArrayOf(7), again.last().sealed_)
        assertArrayEquals("the other one is as it was", byteArrayOf(1), again.first().sealed_)
        queries.deleteSealed()
        assertEquals(0, queries.selectSealed(10L).executeAsList().size)
        assertEquals("what waits stays", 2, itemsAndDates().size)
    }

    @Test
    fun receivedEntryQueries() {
        val (one, other) = listOf(ByteArray(16) { 1 }, ByteArray(16) { 2 })
        val seen = db.entrySeenQueries
        listOf(2L, 1L).forEach { seen.insert(one, it, ByteArray(32) { _ -> it.toByte() }) }
        seen.insert(other, 5L, ByteArray(32))
        assertEquals(2.toByte(), seen.selectHash(one, 2L).executeAsOne().first())
        assertNull(seen.selectHash(other, 2L).executeAsOneOrNull())
        assertEquals(listOf(1L, 2L, 5L), seen.selectAllCounters().executeAsList().map { it.counter })
        db.countersCoveredQueries.replace(one, "a")
        db.countersCoveredQueries.replace(one, "b")
        assertEquals("b", db.countersCoveredQueries.selectAll().executeAsOne().seen)
        seen.deleteAll()
        db.countersCoveredQueries.deleteAll()
        assertEquals(listOf(0, 0), listOf(seen.selectAllCounters().executeAsList().size, db.countersCoveredQueries.selectAll().executeAsList().size))

        val positions = db.syncCursorQueries
        positions.replace("storage", "a", 1L)
        positions.replace("storage", "b", 2L)
        assertEquals("b", positions.selectPosition("storage").executeAsOne())
        positions.touch(3L, "storage")
        assertEquals(3L, positions.selectUpdatedAt("storage").executeAsOne())
        positions.forget("storage")
        assertNull(positions.selectPosition("storage").executeAsOneOrNull())
        positions.replace("storage", "c", 4L)
        positions.deleteAll()
        assertNull(positions.selectPosition("storage").executeAsOneOrNull())

        val snapshots = db.snapshotReadQueries
        repeat(2) { snapshots.insertNone("storage") }
        repeat(2) { snapshots.count(3L, 100L, "storage") }
        snapshots.markPartial("storage")
        snapshots.selectOne("storage").executeAsOne().let { assertEquals(listOf(null, 1L, 6L, 200L, false), listOf(it.header_sha256, it.epoch, it.entry_count, it.byte_count, it.is_whole)) }
        snapshots.replace("storage", ByteArray(32), 2L)
        snapshots.selectOne("storage").executeAsOne().let { assertEquals(listOf(2L, 0L, 0L, true), listOf(it.epoch, it.entry_count, it.byte_count, it.is_whole)) }
        assertArrayEquals(ByteArray(32), snapshots.selectOne("storage").executeAsOne().header_sha256)
        snapshots.forgetHeader("storage")
        snapshots.selectOne("storage").executeAsOne().let { assertEquals("the rest is kept", listOf(null, 2L, true), listOf(it.header_sha256, it.epoch, it.is_whole)) }
        snapshots.deleteAll()
        assertNull(snapshots.selectOne("storage").executeAsOneOrNull())
    }

    @Test
    fun reminderQueries() {
        db.profileQueries.insertIfEmpty("viewer", "Default", 1L, 1L)
        val queries = db.reminderQueries
        queries.insert("later", "viewer", "s", "a", 20L, 30L, "Talk", true, 1L)
        queries.insert("first", "viewer", "s", "a", 10L, 20L, null, false, 1L)
        queries.insert("theirs", "another", "s", "a", 10L, 20L, "Film", true, 2L)
        queries.insert("elsewhere", "viewer", "other", "a", 10L, 20L, "Film", true, 2L)
        fun ids() = queries.selectByProfile("viewer").executeAsList().map { it.id }

        assertEquals(listOf("first", "elsewhere", "later"), ids())
        val (first, _, later) = queries.selectByProfile("viewer").executeAsList()
        assertEquals(null to false, first.title to first.in_guide)
        assertEquals(listOf<Any?>("Talk", true, 20L, 30L), listOf(later.title, later.in_guide, later.start, later.stop))

        queries.deleteOne("viewer", "theirs")
        assertEquals(1, queries.selectByProfile("another").executeAsList().size)
        queries.deleteOne("viewer", "later")
        assertEquals(listOf("first", "elsewhere"), ids())
        queries.deleteBySource("s")
        assertEquals(listOf("elsewhere"), ids())
        queries.deleteByProfile("viewer")
        assertEquals(listOf(0, 1), listOf("viewer", "another").map { queries.selectByProfile(it).executeAsList().size })
    }

    @Test
    fun movieResumeQueries() {
        db.profileQueries.insertIfEmpty("viewer", "Default", 1L, 1L)
        db.profileQueries.insert("another", "Another", 1L, 1L)
        val queries = db.movieResumeQueries
        queries.write("viewer", "s", "m1", 60_000L, 7_200_000L, 10L)
        queries.write("viewer", "s", "m2", 30_000L, null, 20L)
        queries.write("another", "s", "m1", 90_000L, 7_200_000L, 30L)
        // Replaced, not added.
        queries.write("viewer", "s", "m1", 75_000L, 7_200_000L, 40L)

        val one = queries.selectOne("viewer", "s", "m1").executeAsOne()
        assertEquals(listOf(75_000L, 7_200_000L, 40L), listOf(one.position_ms, one.duration_ms, one.updated_at))
        assertEquals(listOf("m1", "m2"), queries.selectLatest("viewer", 10L).executeAsList().map { it.movie_key })
        assertEquals(listOf("m1"), queries.selectLatest("another", 1L).executeAsList().map { it.movie_key })

        db.movieQueries.replace("s", "m1", "Movie", "c", null, "mkv", null, null, null, null, null)
        assertEquals(listOf(Triple("Movie", 75_000L, 40L)), queries.selectBegun("viewer", "s").executeAsList().map { Triple(it.name, it.position_ms, it.updated_at) })
        db.movieQueries.deleteOne("s", "m1")
        assertEquals(0, queries.selectBegun("viewer", "s").executeAsList().size)

        queries.deleteOne("viewer", "s", "m2")
        assertNull(queries.selectOne("viewer", "s", "m2").executeAsOneOrNull())
        queries.deleteBySource("s")
        assertEquals(0, queries.selectLatest("viewer", 10L).executeAsList().size + queries.selectLatest("another", 10L).executeAsList().size)
        queries.write("viewer", "s", "m1", 1L, null, 1L)
        queries.write("another", "s", "m1", 1L, null, 1L)
        queries.deleteByProfile("viewer")
        assertEquals(listOf(0, 1), listOf("viewer", "another").map { queries.selectLatest(it, 10L).executeAsList().size })
    }

    @Test
    fun historyQueries() {
        db.profileQueries.insertIfEmpty("viewer", "Default", 1L, 1L)
        val queries = db.historyQueries
        listOf(7L, 8L).forEach { queries.replace("viewer", "s", "told", it, 1L) }
        assertEquals(8L, queries.selectRow("viewer", "s", "told").executeAsOne().watched_at)
        queries.deleteOne("viewer", "s", "told")
        assertNull(queries.selectRow("viewer", "s", "told").executeAsOneOrNull())
        queries.insertMissing("viewer", "s", "a")
        queries.insertMissing("viewer", "s", "b")
        queries.addWatched(10L, 5L, "viewer", "s", "a")
        queries.addWatched(20L, 5L, "viewer", "s", "b")
        // Already there: it keeps what it has.
        queries.insertMissing("viewer", "s", "a")
        queries.addWatched(30L, 2L, "viewer", "s", "a")

        val row = queries.selectLatest("viewer", 1L).executeAsOne()
        assertEquals("a", row.channel_key)
        assertEquals(30L to 7L, row.watched_at to row.watched_ms)
        assertEquals(row, queries.selectRow("viewer", "s", "a").executeAsOne())
        assertEquals(listOf("viewer"), queries.selectProfilesOf("s", "a").executeAsList())
        assertEquals(listOf("a", "b"), queries.selectLatest("viewer", 10L).executeAsList().map { it.channel_key })

        queries.insertMissing("viewer", "other", "a")
        queries.addWatchedOf(old_key = "a", source_id = "s", new_key = "b")
        queries.moveToChannel(new_key = "b", source_id = "s", old_key = "a")
        fun ofTheSource() = queries.selectLatest("viewer", 10L).executeAsList().filter { it.source_id == "s" }.map { Triple(it.channel_key, it.watched_at, it.watched_ms) }
        assertEquals("the other had some too", listOf(Triple("a", 30L, 7L), Triple("b", 30L, 12L)), ofTheSource().sortedBy { it.first })
        queries.deleteByChannel("s", "a")
        assertEquals(listOf(Triple("b", 30L, 12L)), ofTheSource())
        queries.moveToChannel(new_key = "c", source_id = "s", old_key = "b")
        assertEquals(listOf(Triple("c", 30L, 12L)), ofTheSource())
        assertEquals(listOf("a"), queries.selectLatest("viewer", 10L).executeAsList().filter { it.source_id == "other" }.map { it.channel_key })
        queries.deleteBySource("s")
        assertEquals(listOf("other"), queries.selectLatest("viewer", 10L).executeAsList().map { it.source_id })

        queries.replace("viewer", "other", "b", 40L, 4L)
        // Replaced, not added to.
        queries.replace("viewer", "other", "b", 35L, 3L)
        assertEquals(listOf(35L, 3L), queries.selectRow("viewer", "other", "b").executeAsOne().let { listOf(it.watched_at, it.watched_ms) })
        queries.replace("another", "other", "b", 50L, 5L)
        queries.deleteOne("viewer", "other", "b")
        assertEquals(listOf("a"), queries.selectLatest("viewer", 10L).executeAsList().map { it.channel_key })
        assertEquals("that of the other profile stays", 50L, queries.selectRow("another", "other", "b").executeAsOne().watched_at)
        queries.deleteOne("another", "other", "b")

        queries.insertMissing("another", "other", "a")
        queries.deleteByProfile("viewer")
        assertEquals(listOf(0, 1), listOf("viewer", "another").map { queries.selectLatest(it, 10L).executeAsList().size })
    }

    @Test
    fun overlayFieldQueries() {
        val queries = db.overlayFieldQueries
        queries.replace("record-1", "name", "First", null, 1L, 0L, "device", null, null)
        queries.replace("record-1", "name", "Second", null, 2L, 3L, "device", null, null)
        queries.replace("record-1", "hidden", null, 1L, 1L, 0L, "device", null, null)
        queries.replace("record-2", "name", null, null, 1L, 0L, "device", null, null)

        val name = queries.selectField("record-1", "name").executeAsOne()
        assertEquals(listOf(name), queries.selectFieldAmong(listOf("record-1", "unknown"), "name").executeAsList())
        assertEquals("Second", name.value_text)
        assertEquals(2L, name.hlc_time)
        assertEquals(3L, name.hlc_counter)
        val record = queries.selectByRecord("record-1").executeAsList()
        assertEquals(mapOf("name" to null, "hidden" to 1L), record.associate { it.field_ to it.value_integer })
        assertNull(queries.selectField("record-2", "name").executeAsOne().value_text)

        assertEquals(listOf(284L, 191L), listOf(queries.selectBytes(), queries.selectBytesBetween("record-1", "record-2")).map { it.executeAsOne() })
        val between = queries.selectBetween("record-1", "record-2").executeAsList()
        assertEquals(setOf("record-1"), between.map { it.record_id }.toSet())
        fun next(after: String, most: Long) = queries.selectNext(after, "record-2", most).executeAsList().map { it.record_id to it.field_ }
        assertEquals(listOf("record-1" to "hidden", "record-1" to "name"), next("record-", 10L))
        assertEquals(listOf("record-1" to "hidden"), next("record-", 1L))
        assertEquals("neither the record nor the bound is in", emptyList<Pair<String, String>>(), next("record-1", 10L))
        queries.replace("meta/a%2Fb/c", "name", "Third", null, 1L, 0L, "device", null, null)
        queries.replace("order", "channel/a%2Fb/c", "V", null, 1L, 0L, "device", null, null)
        assertEquals(setOf("meta/a%2Fb/c", "order"), queries.selectMentioning("a%2Fb").executeAsList().map { it.record_id }.toSet())
        queries.replace("order", "channel/a%2Fb/d", null, null, 2L, 0L, "device", null, null)
        assertEquals(3, queries.selectMentioning("a%2Fb").executeAsList().size)
        assertEquals("the cleared one left out", setOf("name", "channel/a%2Fb/c"), queries.selectGivenMentioning("a%2Fb").executeAsList().map { it.field_ }.toSet())

        queries.replace("record-3", "logo", "clear", null, 1L, 0L, "device", null, null)
        val text = queries.selectTexts(setOf("logo", "delivered_logo"), "secret/").executeAsList().single()
        assertEquals(listOf("record-3", "logo", "clear"), listOf(text.record_id, text.field_, text.value_text))
        assertEquals(0L, queries.sealText(byteArrayOf(1), "digest", "record-3", "logo", "other").value)
        assertEquals(1L, queries.sealText(byteArrayOf(1), "digest", "record-3", "logo", "clear").value)
        val sealed = queries.selectField("record-3", "logo").executeAsOne()
        assertEquals(listOf(null, "digest"), listOf(sealed.value_text, sealed.value_digest))
        assertArrayEquals(byteArrayOf(1), sealed.value_cipher)
        assertEquals(listOf("record-3" to "logo"), queries.selectSealed().executeAsList().map { it.record_id to it.field_ })

        val all = queries.selectAll().executeAsList().map { it.record_id to it.field_ }
        assertEquals(
            listOf(
                "meta/a%2Fb/c" to "name", "order" to "channel/a%2Fb/c", "order" to "channel/a%2Fb/d", "record-1" to "hidden", "record-1" to "name", "record-2" to "name",
                "record-3" to "logo",
            ),
            all,
        )

        assertEquals(2L, queries.selectLatestTime().executeAsOne().latest)
        // At one time, the counter tells the last.
        queries.updateClock(2L, 4L, "other", "record-2", "name")
        fun latestUntil(time: Long) = queries.selectLatestUntil(time) { at, counter, device -> Triple(at, counter, device) }.executeAsOneOrNull()
        assertEquals(Triple(2L, 4L, "other"), latestUntil(2L))
        assertNull(latestUntil(0L))
        queries.updateClock(7L, 1L, "other", "record-2", "name")
        assertEquals(Triple(2L, 3L, "device"), latestUntil(6L))
        assertEquals(listOf("record-2" to 7L), queries.selectAfter(2L).executeAsList().map { it.record_id to it.hlc_time })
        assertEquals(7L, queries.selectLatestTime().executeAsOne().latest)

        queries.deleteField("record-1", "hidden")
        assertEquals(listOf("name"), queries.selectByRecord("record-1").executeAsList().map { it.field_ })
    }

    @Test
    fun overlaySetQueries() {
        val queries = db.overlaySetQueries
        queries.replace("record-1", "one", "tag-1", 5L)
        queries.replace("record-1", "one", "tag-2", null)
        queries.replace("record-1", "one", "tag-3", null)
        queries.replace("record-1", "two", "tag-2", 1L)
        queries.replace("record-1", "two", "tag-2", null)
        queries.replace("record-2", "one", "tag-2", null)
        assertEquals(3, queries.selectByElement("record-1", "one").executeAsList().size)
        assertEquals("those that were taken out too", setOf("one" to "tag-1", "one" to "tag-2", "one" to "tag-3", "two" to "tag-2"), queries.selectByRecord("record-1").executeAsList().map { it.element to it.tag }.toSet())
        assertEquals(setOf("one", "two"), queries.selectElements("record-1").executeAsList().toSet())
        assertEquals(listOf("tag-2", "tag-3"), queries.selectAdditions("record-1").executeAsList().filter { it.element == "one" }.map { it.tag }.sorted())

        assertEquals(
            listOf(listOf("record-1", "one", "tag-1", 5L), listOf("record-1", "one", "tag-2", null), listOf("record-1", "one", "tag-3", null), listOf("record-1", "two", "tag-2", null), listOf("record-2", "one", "tag-2", null)),
            queries.selectAll().executeAsList().map { listOf(it.record_id, it.element, it.tag, it.removed_at) },
        )
        // The prefix `record-` alone: the text before the bound is in, the bound and what was removed are not.
        queries.replace("record", "one", "tag-1", null)
        queries.replace("record.", "one", "tag-1", null)
        val between = queries.selectAdditionsBetween("record-", "record.").executeAsList().map { Triple(it.record_id, it.element, it.tag) }
        assertEquals(4, between.size)
        assertEquals(
            setOf(Triple("record-1", "one", "tag-2"), Triple("record-1", "one", "tag-3"), Triple("record-1", "two", "tag-2"), Triple("record-2", "one", "tag-2")),
            between.toSet(),
        )
        listOf("record", "record.").forEach { queries.deleteElement(it, "one") }

        queries.removeStanding(9L, "record-1", "one")

        assertEquals(listOf("two"), queries.selectElements("record-1").executeAsList())
        assertEquals(listOf("one"), queries.selectElements("record-2").executeAsList())
        assertEquals(5L, queries.selectEntry("record-1", "one", "tag-1").executeAsOne().removed_at)
        assertEquals(9L, queries.selectEntry("record-1", "one", "tag-2").executeAsOne().removed_at)

        assertEquals(setOf("record-1", "record-2"), queries.selectMentioning("one").executeAsList().map { it.record_id }.toSet())
        assertEquals(listOf("record-2"), queries.selectStandingMentioning("one").executeAsList().map { it.record_id })
        db.outboxQueries.note("record-1", "one", true, 1L)
        queries.deleteOldTombstones(9L)
        assertEquals(3, queries.selectByElement("record-1", "one").executeAsList().size)
        db.outboxQueries.deleteAmong(listOf(db.outboxQueries.selectLastWaiting().executeAsOne()))
        queries.deleteOldTombstones(9L)
        assertEquals(listOf("tag-2", "tag-3"), queries.selectByElement("record-1", "one").executeAsList().map { it.tag }.sorted())
        queries.deleteElement("record-1", "one")
        assertEquals(listOf("record-2"), queries.selectMentioning("one").executeAsList().map { it.record_id })
        assertEquals(listOf("two"), queries.selectElements("record-1").executeAsList())

        queries.updateTag("tag-4", "record-1", "two", "tag-2")
        assertEquals("that of the other record stays", listOf("tag-4", "tag-2"), queries.selectAll().executeAsList().map { it.tag })
        assertEquals("tag-4", queries.selectLatestTag().executeAsOne().latest)
        assertEquals(listOf("tag-2", null), listOf("tag-3", "tag-1").map { queries.selectLatestTagUntil(it).executeAsOne().latest })
        assertEquals(listOf("tag-4"), queries.selectAfter("tag-2").executeAsList().map { it.tag })

        assertNull(queries.selectLatestRemoval().executeAsOne().latest)
        queries.removeStanding(20L, "record-1", "two")
        queries.removeStanding(10L, "record-2", "one")
        assertEquals(20L, queries.selectLatestRemoval().executeAsOne().latest)
        queries.bringRemovalsBack(12L, 15L)
        assertEquals("the one before stays", listOf(12L, 10L), queries.selectAll().executeAsList().map { it.removed_at })
        assertEquals(148L, queries.selectBytes().executeAsOne())
    }

    @Test
    fun profileQueries() {
        val queries = db.profileQueries
        queries.insertIfEmpty("profile-1", "First", 1L, 1L)
        queries.insertIfEmpty("profile-2", "Second", 2L, 2L)

        val profiles = queries.selectAll().executeAsList()
        assertEquals(listOf("profile-1"), profiles.map { it.id })

        queries.setUiLanguage("de", 3L, "profile-1")
        assertEquals("de", queries.selectById("profile-1").executeAsOne().ui_language)
        val changed = queries.selectAll().executeAsOne()
        assertEquals("de", changed.ui_language)
        assertEquals(3L, changed.updated_at)

        queries.setTrackLanguages("fr-BE,nl", "", 4L, "profile-1")
        val tracks = queries.selectAll().executeAsOne()
        assertEquals("fr-BE,nl", tracks.audio_languages)
        assertEquals("", tracks.subtitle_languages)
        assertEquals(4L, tracks.updated_at)

        queries.receive("First", true, 12L, "fr", null, "nl", null, "night", 1L, 5L, "profile-1")
        assertEquals(
            listOf<Any?>(true, 12L, "fr", null, "nl", null, "night"),
            queries.selectById("profile-1").executeAsOne().let { listOf(it.is_child, it.rating_cap, it.ui_language, it.audio_languages, it.subtitle_languages, it.accent, it.background) },
        )
        queries.receive("First", false, null, "de", "fr-BE,nl", "", null, null, 1L, 5L, "profile-1")

        queries.setColors("#5b7cfa", "ink", 5L, "profile-1")
        assertEquals(listOf("#5b7cfa", "ink", 5L), queries.selectAll().executeAsOne().let { listOf(it.accent, it.background, it.updated_at) })

        queries.insert("profile-3", "Third", 5L, 5L)
        queries.rename("Other", 6L, "profile-3")
        assertEquals(listOf("First", "Other"), queries.selectAll().executeAsList().map { it.name })
        queries.insertChild("profile-4", "Small", ByteArray(32), ByteArray(16), 7L, 7L)
        assertEquals(listOf(false, false, true), queries.selectAll().executeAsList().map { it.is_child && it.has_pin })
        assertEquals(listOf(false, true, null), listOf("profile-1", "profile-4", "gone").map { queries.selectIsChild(it).executeAsOneOrNull() })
        queries.setRatingCap(12L, 8L, "profile-3")
        queries.deleteById("gone")
        assertEquals(listOf(null, 12L, null), queries.selectAll().executeAsList().map { it.rating_cap })

        queries.setPinTries(2L, 60L, "profile-1")
        assertEquals(listOf(null, null, 2L, 60L), queries.selectPin("profile-1") { hash, salt, tries, wait -> listOf(hash, salt, tries, wait) }.executeAsOne())
        queries.setPin(byteArrayOf(1), byteArrayOf(2), 5L, "profile-1")
        val given = queries.selectPin("profile-1") { hash, salt, tries, wait -> listOf(hash?.toList(), salt?.toList(), tries, wait) }.executeAsOne()
        assertEquals(listOf(listOf<Byte>(1), listOf<Byte>(2), 0L, null), given)

        queries.receive("Received", true, 16L, "nl", "nl,fr", "en", "#112233", "slate", 3L, 9L, "profile-1")
        val received = queries.selectAll().executeAsList().single { it.id == "profile-1" }
        assertEquals(
            listOf<Any?>("Received", true, 16L, "nl", "nl,fr", "en", "#112233", "slate", 3L, 9L),
            listOf(
                received.name, received.is_child, received.rating_cap, received.ui_language, received.audio_languages, received.subtitle_languages, received.accent,
                received.background, received.created_at, received.updated_at,
            ),
        )
        assertTrue("a PIN is of this device", received.has_pin)
        assertEquals("Other", queries.selectById("profile-3").executeAsOne().name)
    }

    @Test
    fun sourceQueries() {
        val queries = db.sourceQueries
        queries.insert("source-1", SourceType.M3U, "Example", "example.invalid", "http", "", null, 1L, 1L)

        val source = queries.selectById("source-1").executeAsOne()
        assertEquals("Example", source.name)
        assertEquals(SourceType.M3U, source.type)
        assertEquals(1L, queries.countSources().executeAsOne())

        queries.insert("source-0", SourceType.XTREAM, "Second", "example.invalid", "https", "/panel", XtreamStreamFormat.HLS, 2L, 1L)
        assertEquals(listOf("source-1", "source-0"), queries.selectAll().executeAsList().map { it.id })
        // The identifiers part those of one date alone.
        queries.insert("a", SourceType.M3U, "Same date", null, "http", "", null, 2L, 1L)
        assertEquals(listOf("source-1", "a", "source-0"), queries.selectAll().executeAsList().map { it.id })
        queries.deleteById("a")
        driver.execute(null, "UPDATE source SET etag = 'e', stream_format = 'TS'", 0)
        queries.updateMaxConnections(3L, 4L, "source-1")
        queries.updateAccount(2L, XtreamStreamFormat.HLS, Subscription.ENDS, 7L, "source-0")
        assertEquals(listOf(3L to 4L, 2L to 1L), queries.selectAll().executeAsList().map { it.max_connections to it.updated_at })
        assertEquals(XtreamStreamFormat.HLS, queries.selectById("source-0").executeAsOne().stream_format)
        queries.update("Renamed", "moved.invalid", "https", "/panel", XtreamStreamFormat.HLS, 5L, "source-1")
        queries.forgetLastFetch("source-1")
        assertEquals(0L, queries.selectById("source-1").executeAsOne().offset_minutes)
        queries.updateOffset(-90L, 5L, "source-1")
        val updated = queries.selectById("source-1").executeAsOne()
        assertEquals(-90L, updated.offset_minutes)
        queries.updateRefreshInterval(21_600_000L, 6L, "source-0")
        queries.updateRefreshedAt(8L, "source-0")
        val refreshed = queries.selectById("source-0").executeAsOne()
        assertEquals(listOf(null, null), listOf(refreshed.last_checked_at, refreshed.etag))
        queries.updateMatched("source-0")
        assertEquals(8L, queries.selectById("source-0").executeAsOne().last_checked_at)
        queries.updateCheckedAt(9L, "source-0")
        queries.updateValidators("e2", "m2", "source-0")
        queries.updateOutcome(RefreshFailure.SERVER, 12L, "source-0")
        assertEquals(RefreshFailure.SERVER to 12L, queries.selectById("source-0").executeAsOne().let { it.failure to it.shrunk_to })
        val checked = queries.selectById("source-0").executeAsOne()
        assertEquals(listOf(8L, 9L), listOf(checked.last_refreshed_at, checked.last_checked_at))
        assertEquals("e2" to "m2", checked.etag to checked.last_modified)
        queries.forgetAllValidators()
        assertNull(queries.selectById("source-0").executeAsOne().last_modified)
        assertEquals(listOf(21_600_000L, 8L, 6L), listOf(refreshed.refresh_interval_ms, refreshed.last_refreshed_at, refreshed.updated_at))
        assertEquals("Renamed", updated.name)
        // Read back through its checks, whose regular expressions run on Android's engine here.
        assertEquals(SourceAddress("moved.invalid", "https", "/panel"), updated.address())
        assertNull(SourceAddress.parse("http://[:]:8080"))
        assertEquals("[2001:db8::1]:8080", SourceAddress.parse("http://[2001:db8::1]:8080")?.host)
        assertEquals(XtreamStreamFormat.HLS, updated.stream_format_override)
        assertEquals(5L, updated.updated_at)
        assertNull(updated.etag)
        assertNull(updated.stream_format)
        assertEquals(3L, updated.max_connections)
        val other = queries.selectById("source-0").executeAsOne()
        assertEquals("Second", other.name)
        assertEquals(0L, other.offset_minutes)
        assertEquals(XtreamStreamFormat.HLS, other.stream_format)
        assertEquals(Subscription.ENDS to 7L, other.subscription to other.subscription_end)
        queries.updateExpired(null, "source-0")
        assertEquals(Subscription.EXPIRED to null, queries.selectById("source-0").executeAsOne().let { it.subscription to it.subscription_end })
        queries.forgetLastFetch("source-0")
        assertEquals(1L, queries.selectById("source-0").executeAsOne().max_connections)
        assertNull(queries.selectById("source-0").executeAsOne().subscription)
        queries.deleteById("source-0")

        queries.replaceSecret("source-1", byteArrayOf(1), 2L)
        queries.replaceSecret("source-1", byteArrayOf(2, 3), 3L)
        assertArrayEquals(byteArrayOf(2, 3), queries.selectSecret("source-1").executeAsOne())
        assertEquals(3L, queries.selectSecretUpdatedAt("source-1").executeAsOne())
        queries.replaceSecret("source-2", byteArrayOf(4), 4L)
        val all = queries.selectAllSecrets().executeAsList().associate { it.source_id to it.cipher.toList() }
        assertEquals(mapOf("source-1" to listOf<Byte>(2, 3), "source-2" to listOf<Byte>(4)), all)
        queries.deleteSecret("source-2")

        queries.deleteSecret("source-1")
        queries.deleteById("source-1")
        assertNull(queries.selectSecret("source-1").executeAsOneOrNull())
        assertEquals(0L, queries.countSources().executeAsOne())
    }

    @Test
    fun providerGroupQueries() {
        val queries = db.providerGroupQueries
        queries.replace("source-1", "b", "Second", 1L, 0L, 0L)
        queries.replace("source-1", "a", "First", 0L, 0L, 0L)
        queries.replace("source-1", "b", "Second renamed", 1L, 0L, 0L)
        queries.replace("source-2", "z", "Elsewhere", 0L, 0L, 0L)

        val groups = queries.selectBySource("source-1").executeAsList()
        assertEquals(listOf("a" to "First", "b" to "Second renamed"), groups.map { it.key to it.name })

        queries.updateAdultFound(1L, "source-1", "a")
        assertEquals(listOf("a" to 1L, "b" to 0L), queries.selectAdults("source-1").executeAsList().map { it.key to it.adult_found }.sortedBy { it.first })
        assertEquals(listOf(Triple("a", 0L, 1L), Triple("b", 1L, 0L)), queries.selectIndexed("source-1").executeAsList().map { Triple(it.key, it.sort_order, it.adult_found) })

        queries.deleteBySource("source-1")
        assertEquals(0, queries.selectBySource("source-1").executeAsList().size)
        assertEquals(1, queries.selectBySource("source-2").executeAsList().size)
    }

    @Test
    fun movieQueries() {
        val queries = db.movieQueries
        queries.insertCategory("source-1", "b", "Second", 1L)
        queries.insertCategory("source-1", "a", "First", 0L)
        queries.insertCategory("source-1", "b", "Second renamed", 1L)
        queries.insertCategory("source-2", "z", "Elsewhere", 0L)
        assertEquals(listOf("a" to "First", "b" to "Second renamed"), queries.selectCategories("source-1").executeAsList().map { it.key to it.name })
        assertEquals(listOf("Second renamed", null), listOf("b", "z").map { queries.selectCategoryName("source-1", it).executeAsOneOrNull() })

        val poster = byteArrayOf(1, 2, 3)
        queries.insertStaged("source-1", "m2", "banana", "a", null, "mp4", 5L, 2001L, 7.5, 1L, "banana")
        queries.insertStaged("source-1", "m1", "Apple", "a", poster, "mkv", 5L, 1999L, null, 0L, "apple")
        queries.insertStaged("source-1", "m1", "Apple", "a", poster, "mkv", 5L, 1999L, null, 0L, "apple")
        queries.insertStaged("source-1", "m3", "Cherry", null, null, "ts", null, null, null, null, null)
        queries.insertStaged("source-2", "m9", "Other", "z", null, "avi", null, null, null, null, null)
        assertEquals(3L, queries.countStaged("source-1").executeAsOne())

        queries.promoteStaged("source-1")
        assertEquals(listOf(3L, 0L), listOf("source-1", "source-2").map { queries.countBySource(it).executeAsOne() })
        assertEquals(listOf("m1", "m2"), queries.selectByCategory("source-1", "a", -1L).executeAsList().map { it.key })
        assertEquals(listOf("m3"), queries.selectByCategory("source-1", null, -1L).executeAsList().map { it.key })
        assertEquals(listOf("m1"), queries.selectByCategory("source-1", "a", 1L).executeAsList().map { it.key })
        queries.replace("source-1", "m0", "Date", "a", null, "mkv", null, null, 8.0, 2L, "date")
        fun keys(sorted: (String, String?, Long) -> List<String>) = sorted("source-1", "a", -1L)
        assertEquals(listOf("m0", "m2", "m1"), keys { source, category, limit -> queries.selectByNameDown(source, category, limit).executeAsList().map { it.key } })
        assertEquals(listOf("m1", "m2", "m0"), keys { source, category, limit -> queries.selectByAdded(source, category, limit).executeAsList().map { it.key } })
        assertEquals(listOf("m1", "m2", "m0"), keys { source, category, limit -> queries.selectByYear(source, category, limit).executeAsList().map { it.key } })
        assertEquals(listOf("m2", "m1", "m0"), keys { source, category, limit -> queries.selectByYearDown(source, category, limit).executeAsList().map { it.key } })
        assertEquals(listOf("m0", "m2", "m1"), keys { source, category, limit -> queries.selectByRating(source, category, limit).executeAsList().map { it.key } })
        assertEquals(listOf("m1", "m2", "m0"), keys { source, category, limit -> queries.selectByRank(source, category, limit).executeAsList().map { it.key } })
        queries.deleteOne("source-1", "m0")
        assertEquals(poster.toList(), queries.selectPoster("source-1", "m1").executeAsOne().poster_cipher?.toList())
        assertNull(queries.selectPoster("source-1", "m2").executeAsOne().poster_cipher)
        assertEquals(setOf("m1", "m2", "m3"), queries.selectKeys("source-1", -1L).executeAsList().toSet())
        assertEquals(1, queries.selectKeys("source-1", 1L).executeAsList().size)

        assertEquals(setOf("m1" to "Apple", "m2" to "banana", "m3" to "Cherry"), queries.selectNames("source-1").executeAsList().map { it.key to it.name }.toSet())
        assertEquals("Cherry", queries.selectByKey("source-1", "m3").executeAsOne().name)
        assertNull(queries.selectByKey("source-1", "m9").executeAsOneOrNull())
        assertEquals(setOf("Apple", "Cherry"), queries.selectAmong("source-1", listOf("m1", "m3", "m9")).executeAsList().map { it.name }.toSet())
        queries.deleteStagedBySource("source-1")
        assertEquals(0L, queries.countStaged("source-1").executeAsOne())
        assertEquals(1L, queries.countStaged("source-2").executeAsOne())
        queries.deleteAllStaged()
        assertEquals(0L, queries.countStaged("source-2").executeAsOne())

        queries.replace("source-1", "m2", "Avocado", "a", poster, "mkv", null, null, null, null, "avocado")
        queries.replace("source-1", "m4", "Date", "a", null, "mkv", null, null, null, null, "date")
        queries.deleteOne("source-1", "m1")
        assertEquals(listOf("m2" to "Avocado", "m4" to "Date"), queries.selectByCategory("source-1", "a", -1L).executeAsList().map { it.key to it.name })

        queries.deleteBySource("source-1")
        queries.deleteCategoriesBySource("source-1")
        assertEquals(0L, queries.countBySource("source-1").executeAsOne())
        assertEquals(emptyList<Any>(), queries.selectByCategory("source-1", "a", -1L).executeAsList())
        assertEquals(emptyList<Any>(), queries.selectCategories("source-1").executeAsList())
        assertEquals(1, queries.selectCategories("source-2").executeAsList().size)
    }

    @Test
    fun seriesQueries() {
        val queries = db.seriesQueries
        queries.insertCategory("source-1", "b", "Second", 1L)
        queries.insertCategory("source-1", "a", "First", 0L)
        assertEquals(listOf("a" to "First", "b" to "Second"), queries.selectCategories("source-1").executeAsList().map { it.key to it.name })
        assertEquals(listOf("Second", null), listOf("b", "z").map { queries.selectCategoryName("source-1", it).executeAsOneOrNull() })

        val poster = byteArrayOf(1, 2, 3)
        queries.insertStaged("source-1", "s2", "banana", "a", null, 5L, 2001L, 7.5, 1L, "banana")
        queries.insertStaged("source-1", "s1", "Apple", "a", poster, 5L, 1999L, null, 0L, "apple")
        queries.insertStaged("source-1", "s1", "Apple", "a", poster, 5L, 1999L, null, 0L, "apple")
        queries.insertStaged("source-1", "s3", "Cherry", null, null, null, null, null, null, null)
        queries.insertStaged("source-2", "s9", "Other", "z", null, null, null, null, null, null)
        assertEquals(3L, queries.countStaged("source-1").executeAsOne())
        queries.promoteStaged("source-1")
        assertEquals(listOf(3L, 0L), listOf("source-1", "source-2").map { queries.countBySource(it).executeAsOne() })
        queries.deleteStagedBySource("source-1")
        assertEquals(listOf(0L, 1L), listOf("source-1", "source-2").map { queries.countStaged(it).executeAsOne() })
        queries.deleteAllStaged()
        assertEquals(0L, queries.countStaged("source-2").executeAsOne())

        assertEquals(listOf("s1", "s2"), queries.selectByCategory("source-1", "a", -1L).executeAsList().map { it.key })
        assertEquals(listOf("s3"), queries.selectByCategory("source-1", null, 1L).executeAsList().map { it.key })
        queries.replace("source-1", "s0", "Date", "a", null, null, null, 8.0, 2L, "date")
        fun keys(sorted: (String, String?, Long) -> List<String>) = sorted("source-1", "a", -1L)
        assertEquals(listOf("s0", "s2", "s1"), keys { source, category, limit -> queries.selectByNameDown(source, category, limit).executeAsList().map { it.key } })
        assertEquals(listOf("s1", "s2", "s0"), keys { source, category, limit -> queries.selectByAdded(source, category, limit).executeAsList().map { it.key } })
        assertEquals(listOf("s1", "s2", "s0"), keys { source, category, limit -> queries.selectByYear(source, category, limit).executeAsList().map { it.key } })
        assertEquals(listOf("s2", "s1", "s0"), keys { source, category, limit -> queries.selectByYearDown(source, category, limit).executeAsList().map { it.key } })
        assertEquals(listOf("s0", "s2", "s1"), keys { source, category, limit -> queries.selectByRating(source, category, limit).executeAsList().map { it.key } })
        assertEquals(listOf("s1", "s2", "s0"), keys { source, category, limit -> queries.selectByRank(source, category, limit).executeAsList().map { it.key } })
        queries.deleteOne("source-1", "s0")
        assertEquals(poster.toList(), queries.selectPoster("source-1", "s1").executeAsOne().poster_cipher?.toList())
        assertEquals(setOf("s1", "s2", "s3"), queries.selectKeys("source-1", -1L).executeAsList().toSet())
        assertEquals(setOf("s1" to "Apple", "s2" to "banana", "s3" to "Cherry"), queries.selectNames("source-1").executeAsList().map { it.key to it.name }.toSet())
        assertEquals("Cherry", queries.selectByKey("source-1", "s3").executeAsOne().name)
        assertEquals(setOf("Cherry"), queries.selectAmong("source-1", listOf("s3", "s9")).executeAsList().map { it.name }.toSet())
        queries.replace("source-1", "s2", "Avocado", "a", poster, null, null, null, null, "avocado")
        queries.deleteOne("source-1", "s1")
        assertEquals(listOf("s2" to "Avocado"), queries.selectByCategory("source-1", "a", -1L).executeAsList().map { it.key to it.name })

        queries.deleteBySource("source-1")
        queries.deleteCategoriesBySource("source-1")
        assertEquals(0L, queries.countBySource("source-1").executeAsOne())
        assertEquals(0, queries.selectKeys("source-1", -1L).executeAsList().size + queries.selectCategories("source-1").executeAsList().size)
    }

    @Test
    fun episodeQueries() {
        val queries = db.episodeQueries
        for (series in listOf("s1", "s2")) {
            queries.insert("source-1", series, "e2", 1L, 2L, "Second", null, "mkv", null, 1L)
            queries.insert("source-1", series, "e1", 1L, null, "First", 2_400_000L, "mp4", null, 0L)
            queries.insert("source-1", series, "e1", 1L, null, "First again", 2_400_000L, "mp4", byteArrayOf(1), 0L)
            queries.noteRead("source-1", series, 10L)
        }
        queries.noteRead("source-1", "s1", 20L)
        assertEquals(listOf("First again", "Second"), queries.selectBySeries("source-1", "s1").executeAsList().map { it.title })
        assertEquals(listOf<Any?>(null, 2_400_000L, "mp4"), queries.selectByKey("source-1", "s1", "e1").executeAsOne().let { listOf(it.number, it.duration_ms, it.extension) })
        assertEquals(listOf(listOf<Byte>(1), null), listOf("e1", "e2").map { queries.selectImage("source-1", "s1", it).executeAsOne().image_cipher?.toList() })
        assertEquals(20L, queries.selectRead("source-1", "s1").executeAsOne())

        // Only one of them is in the catalogue.
        db.seriesQueries.replace("source-1", "s1", "Series", null, null, null, null, null, null, null)
        queries.deleteLeft("source-1")
        queries.forgetReadsLeft("source-1")
        assertEquals(listOf(2, 0), listOf("s1", "s2").map { queries.selectBySeries("source-1", it).executeAsList().size })
        assertEquals(listOf(20L, null), listOf("s1", "s2").map { queries.selectRead("source-1", it).executeAsOneOrNull() })

        queries.forgetReads("source-1")
        assertNull(queries.selectRead("source-1", "s1").executeAsOneOrNull())
        queries.deleteBySeries("source-1", "s1")
        assertEquals(0, queries.selectBySeries("source-1", "s1").executeAsList().size)
        queries.insert("source-1", "s1", "e1", 1L, 1L, "", null, "mkv", null, 0L)
        queries.deleteBySource("source-1")
        assertEquals(0, queries.selectBySeries("source-1", "s1").executeAsList().size)
    }

    @Test
    fun summaryQueries() {
        val series = db.seriesSummaryQueries
        val episodes = db.episodeSummaryQueries
        for (key in listOf("s1", "s2", "s3")) {
            series.write("source-1", key, "Before")
            series.write("source-1", key, "Of $key")
            episodes.write("source-1", key, "e1", "Of the first of $key")
            episodes.write("source-1", key, "", "All of $key")
        }
        assertEquals("Of s1", series.selectOne("source-1", "s1").executeAsOne())
        assertEquals(listOf("All of s1", "Of the first of s1", null), listOf("", "e1", "e2").map { episodes.selectOne("source-1", "s1", it).executeAsOneOrNull() })

        // Only one of them is in the catalogue.
        db.seriesQueries.replace("source-1", "s1", "Series", null, null, null, null, null, null, null)
        series.deleteLeft("source-1")
        episodes.deleteLeft("source-1")
        assertEquals(listOf("Of s1", null), listOf("s1", "s2").map { series.selectOne("source-1", it).executeAsOneOrNull() })
        assertEquals(listOf("All of s1", null), listOf("s1", "s2").map { episodes.selectOne("source-1", it, "").executeAsOneOrNull() })

        episodes.deleteBySeries("source-1", "s1")
        assertNull(episodes.selectOne("source-1", "s1", "e1").executeAsOneOrNull())
        series.deleteOne("source-1", "s1")
        assertNull(series.selectOne("source-1", "s1").executeAsOneOrNull())
        series.write("source-1", "s1", "Again")
        episodes.write("source-1", "s1", "e1", "Again")
        series.deleteBySource("source-1")
        episodes.deleteBySource("source-1")
        assertNull(series.selectOne("source-1", "s1").executeAsOneOrNull())
        assertNull(episodes.selectOne("source-1", "s1", "e1").executeAsOneOrNull())
    }

    @Test
    fun movieSeenQueries() {
        listOf("viewer", "another").forEach { db.profileQueries.insert(it, it, 1L, 1L) }
        val queries = db.movieSeenQueries
        queries.write("viewer", "s", "m1", 10L)
        queries.write("viewer", "s", "m1", 20L)
        queries.write("viewer", "s", "m2", 20L)
        queries.write("another", "s", "m1", 30L)
        assertEquals(mapOf("m1" to 20L, "m2" to 20L), queries.selectBySource("viewer", "s").executeAsList().associate { it.movie_key to it.seen_at })
        assertEquals(30L, queries.selectOne("another", "s", "m1").executeAsOne())
        queries.write("viewer", "t", "m9", 40L)
        assertEquals(setOf("s m1", "s m2", "t m9"), queries.selectByProfile("viewer").executeAsList().map { "${it.source_id} ${it.movie_key}" }.toSet())
        queries.deleteOne("viewer", "s", "m2")
        assertEquals(listOf("m1"), queries.selectBySource("viewer", "s").executeAsList().map { it.movie_key })
        queries.deleteByProfile("viewer")
        assertEquals(listOf(0, 1), listOf("viewer", "another").map { queries.selectBySource(it, "s").executeAsList().size })
        queries.deleteBySource("s")
        assertEquals(0, queries.selectBySource("another", "s").executeAsList().size)
    }

    @Test
    fun episodeSeenQueries() {
        listOf("viewer", "another").forEach { db.profileQueries.insert(it, it, 1L, 1L) }
        val queries = db.episodeSeenQueries
        queries.write("viewer", "s", "a", "e1", 10L)
        queries.write("viewer", "s", "a", "e1", 20L)
        queries.write("viewer", "s", "a", "e2", 20L)
        queries.write("another", "s", "a", "e1", 30L)
        assertEquals(setOf("e1", "e2"), queries.selectBySeries("viewer", "s", "a").executeAsList().toSet())
        assertEquals(mapOf("e1" to 20L, "e2" to 20L), queries.selectDates("viewer", "s", "a").executeAsList().associate { it.episode_key to it.seen_at })
        assertEquals(20L, queries.selectOne("viewer", "s", "a", "e1").executeAsOneOrNull())
        assertEquals(30L, queries.selectOne("another", "s", "a", "e1").executeAsOneOrNull())
        assertEquals(null, queries.selectOne("another", "s", "a", "e2").executeAsOneOrNull())
        queries.write("viewer", "s", "b", "e9", 40L)
        assertEquals(setOf("a e1", "a e2", "b e9"), queries.selectByProfile("viewer").executeAsList().map { "${it.series_key} ${it.episode_key}" }.toSet())
        queries.deleteOne("viewer", "s", "a", "e2")
        assertEquals(listOf("e1"), queries.selectBySeries("viewer", "s", "a").executeAsList())
        queries.deleteByProfile("viewer")
        assertEquals(listOf(0, 1), listOf("viewer", "another").map { queries.selectBySeries(it, "s", "a").executeAsList().size })
        queries.deleteBySource("s")
        assertEquals(0, queries.selectBySeries("another", "s", "a").executeAsList().size)
    }

    @Test
    fun episodeResumeAndSeriesWatchedQueries() {
        db.profileQueries.insertIfEmpty("viewer", "Default", 1L, 1L)
        db.profileQueries.insert("another", "Another", 1L, 1L)
        val resumes = db.episodeResumeQueries
        val watched = db.seriesWatchedQueries
        fun watch(profile: String, series: String, episode: String, at: Long) {
            resumes.write(profile, "s", series, episode, 60_000L, 2_400_000L, at)
            watched.write(profile, "s", series, episode, at)
        }
        watch("viewer", "a", "e1", 10L)
        watch("viewer", "b", "e1", 20L)
        watch("another", "a", "e1", 30L)
        watch("viewer", "a", "e2", 40L)

        assertEquals("e2", watched.selectLast("viewer", "s", "a").executeAsOne())
        assertEquals(setOf("e1", "e2"), resumes.selectBySeries("viewer", "s", "a").executeAsList().map { it.episode_key }.toSet())
        assertEquals(40L, resumes.selectOne("viewer", "s", "a", "e2").executeAsOne().updated_at)
        assertEquals(setOf("a e1", "a e2", "b e1"), resumes.selectByProfile("viewer").executeAsList().map { "${it.series_key} ${it.episode_key}" }.toSet())
        assertEquals(mapOf("a" to "e2", "b" to "e1"), watched.selectByProfile("viewer").executeAsList().associate { it.series_key to it.episode_key })
        listOf("a", "b").forEach { db.seriesQueries.replace("s", it, "Series $it", null, null, null, null, null, null, null) }
        resumes.deleteOne("viewer", "s", "b", "e1")
        assertEquals(listOf("a" to 60_000L, "b" to null), watched.selectBegun("viewer", "s").executeAsList().map { it.key to it.position_ms })

        fun episodeOf(profile: String, series: String) = watched.selectOne(profile, "s", series).executeAsOneOrNull()?.let { it.episode_key to it.updated_at }
        val ofB = checkNotNull(episodeOf("viewer", "b"))
        assertEquals("e2" to 40L, episodeOf("viewer", "a"))
        watched.deleteOne("viewer", "s", "a")
        assertNull(episodeOf("viewer", "a"))
        assertEquals("that series alone", ofB, episodeOf("viewer", "b"))
        assertEquals(listOf(null, "e1"), listOf("viewer", "another").map { watched.selectLast(it, "s", "a").executeAsOneOrNull() })
        watched.write("viewer", "s", "a", "e2", 40L)
        assertEquals("e2" to 40L, episodeOf("viewer", "a"))

        resumes.deleteByProfile("viewer")
        watched.deleteByProfile("viewer")
        assertEquals(listOf(0, 1), listOf("viewer", "another").map { watched.selectBegun(it, "s").executeAsList().size })
        assertEquals(listOf(0, 1), listOf("viewer", "another").map { resumes.selectBySeries(it, "s", "a").executeAsList().size })
        resumes.deleteBySource("s")
        watched.deleteBySource("s")
        assertNull(watched.selectLast("another", "s", "a").executeAsOneOrNull())
        assertNull(resumes.selectOne("another", "s", "a", "e1").executeAsOneOrNull())
    }

    @Test
    fun watchedTitleQueries() {
        listOf("viewer", "another", "child").forEach { db.profileQueries.insert(it, it, 1L, 1L) }
        for ((profile, key, at) in listOf(Triple("viewer", "m1", 5L), Triple("viewer", "m2", 9L), Triple("child", "m3", 20L))) db.movieResumeQueries.write(profile, "s", key, 1L, null, at)
        db.movieSeenQueries.write("viewer", "s", "m1", 12L)
        db.movieSeenQueries.write("viewer", "elsewhere", "m4", 30L)
        val watched = db.watchedTitleQueries
        val viewers = listOf("viewer", "another")
        assertEquals(listOf("m1" to 12L, "m2" to 9L), watched.selectMovies("s", viewers).executeAsList().map { it.movie_key to it.last_at })

        db.episodeResumeQueries.write("viewer", "s", "a", "e1", 1L, null, 3L)
        db.episodeSeenQueries.write("viewer", "s", "a", "e1", 7L)
        db.seriesWatchedQueries.write("another", "s", "b", "e1", 8L)
        db.seriesWatchedQueries.write("child", "s", "c", "e1", 9L)
        assertEquals(listOf(Triple("b", "e1", 8L), Triple("a", "e1", 7L)), watched.selectEpisodes("s", viewers).executeAsList().map { Triple(it.series_key, it.episode_key, it.last_at) })
    }

    @Test
    fun channelImportAndChannelQueries() {
        val staged = db.channelImportQueries
        val queries = db.channelQueries
        fun stage(source: String, key: String, order: Long, name: String, group: String?, cipher: ByteArray?) = staged.replace(
            source_id = source, key = key, name = name, number = 9L - order, group_key = group, logo_cipher = null, logo_digest = null,
            provider_stream_id = if (cipher == null) key else null, stream_cipher = cipher, tvg_id = null,
            has_catchup = 1L, catchup_mode = CatchupMode.SHIFT, catchup_days = 3L, catchup_source_cipher = null,
            headers_cipher = null, adult = 0L, sort_order = order, fingerprint = "print of $name", tvg_country = "FR", tvg_language = null, adult_found = 0L, section = null, is_radio = 0L,
        )
        stage("source-1", "c1", 0L, "Bravo", "sport", null)
        stage("source-1", "c3", 1L, "Charlie", "sport", null)
        stage("source-1", "na", 2L, "Alpha", "sport", byteArrayOf(1, 2))
        stage("source-1", "u", 3L, "Ungrouped", null, null)
        stage("source-1", "c1", 4L, "Bravo renamed", "sport", null)
        stage("source-2", "z", 0L, "Elsewhere", "sport", null)
        assertEquals(4L, staged.countBySource("source-1").executeAsOne())

        queries.insertImported("source-1")
        staged.deleteBySource("source-1")
        assertEquals(0L, staged.countBySource("source-1").executeAsOne())
        assertEquals(1L, staged.countBySource("source-2").executeAsOne())
        staged.deleteAll()
        assertEquals(0L, staged.countBySource("source-2").executeAsOne())

        val sport = queries.selectByGroup("source-1", "sport").executeAsList()
        assertEquals(listOf("c3", "na", "c1"), sport.map { it.key })
        assertEquals("Bravo renamed", sport.last().name)
        assertArrayEquals(byteArrayOf(1, 2), sport[1].stream_cipher)
        assertEquals(CatchupMode.SHIFT, sport.first().catchup_mode)
        assertEquals(listOf("u"), queries.selectByGroup("source-1", null).executeAsList().map { it.key })
        assertArrayEquals(byteArrayOf(1, 2), queries.selectAnyStreamCipher("source-1").executeAsOne())

        db.providerGroupQueries.replace("source-1", "sport", "Sport", 0L, 0L, 0L)
        val names = queries.selectNames("source-1") { key, name, group, _, _, _ -> Triple(key, name, group) }.executeAsList()
        assertEquals(listOf("c3", "na", "u", "c1"), names.map { it.first })
        assertEquals(Triple("c1", "Bravo renamed", "Sport"), names.last())
        assertNull(names[2].third)
        assertEquals("Alpha", queries.selectByKey("source-1", "na").executeAsOne().name)
        assertNull(queries.selectByKey("source-2", "na").executeAsOneOrNull())
        assertEquals(listOf("na"), queries.selectByKeys("source-1", listOf("na", "gone")).executeAsList().map { it.key })

        queries.updateFound("FR", CountryOrigin.TVG_COUNTRY, "sport", ThemeOrigin.GROUP_OR_NAME, 1L, "FR bravo", 3L, "HD", "Bravo", "source-1", "c1")
        val origins = queries.selectOrigins("source-1").executeAsList().associateBy { it.key }
        assertEquals(listOf("sport", CountryOrigin.TVG_COUNTRY, ThemeOrigin.GROUP_OR_NAME), origins.getValue("c1").let { listOf(it.group_key, it.country_origin, it.theme_origin) })
        assertEquals("those that are gone left out", setOf("c3", "na", "u", "c1"), origins.keys)
        stage("source-1", "c1", 5L, "Bravo renamed", "sport", null)
        val restaged = driver.executeQuery(
            identifier = null,
            sql = "SELECT country, country_origin, theme, theme_origin FROM channel_import",
            mapper = { cursor -> QueryResult.Value(if (cursor.next().value) List(4) { cursor.getString(it) } else null) },
            parameters = 0,
        ).value
        assertEquals(listOf("FR", "TVG_COUNTRY", "sport", "GROUP_OR_NAME"), restaged)
        val page = queries.selectToClassify("source-1", "c1", 2L).executeAsList()
        assertEquals(listOf("c3", "na"), page.map { it.key })
        assertEquals(listOf("Sport", "FR", null), page.first().let { listOf(it.group_name, it.tvg_country, it.country_origin) })
        assertEquals("c1", queries.selectToClassifyByKey("source-1", "c1").executeAsOne().key)
        assertNull(queries.selectToClassifyByKey("source-1", "unknown").executeAsOneOrNull())
        queries.updateTheme("kids", ThemeOrigin.FAMILY, "source-1", "c3")
        assertEquals(listOf("kids", ThemeOrigin.FAMILY), queries.selectThemes("source-1").executeAsList().single { it.key == "c3" }.let { listOf(it.theme, it.theme_origin) })
        queries.updatePlace("\nRADIOS", "RADIOS", "source-1", "u")
        assertEquals(listOf("\nRADIOS" to 0L), queries.selectInSections("source-1", "\n").executeAsList().map { it.group_key to it.is_radio })
        assertEquals(listOf("RADIOS"), queries.selectToReplay("source-1").executeAsList().filter { it.key == "u" }.map { it.section })
        queries.updateRemovedAt(9L, "source-1", "u")
        assertEquals(emptyList<String>(), queries.selectToReplay("source-1").executeAsList().filter { it.key == "u" }.map { it.key })
        assertEquals(listOf("u"), queries.selectGoneFacts("source-1", listOf("u", "c1")).executeAsList().map { it.key })
        queries.updatePlace(null, null, "source-1", "u")
        driver.execute(null, "UPDATE channel SET removed_at = NULL WHERE key = 'u'", 0)
        val exported = queries.selectExported("source-1", Long.MIN_VALUE, "", 1L, 2L).executeAsList()
        assertEquals(2, exported.size)
        val next = queries.selectExported("source-1", exported.last().sort_order, exported.last().key, 1L, 9L).executeAsList()
        assertEquals("the pages part the channels", emptySet<String>(), exported.map { it.key }.toSet() intersect next.map { it.key }.toSet())
        val indexed = queries.selectIndexed("source-1").executeAsList()
        assertEquals(queries.selectToList("source-1").executeAsList().map { it.key to it.sort_order }, indexed.map { it.key to it.sort_order })
        assertEquals(listOf("sport", "FR bravo", 3L, null), indexed.last().let { listOf(it.group_key, it.variant_key, it.variant_rank, it.guide) })

        assertEquals("Bravo", queries.selectLastKnown("source-1", "c1").executeAsOne().shown_name)
        assertEquals(listOf("c1" to "Bravo"), queries.selectLastKnownAmong("source-1", listOf("c1", "unknown")).executeAsList().map { it.key to it.shown_name })
        assertEquals(listOf("c1" to "FR bravo"), queries.selectVariantFacts("source-1", listOf("c1", "unknown")).executeAsList().map { it.key to it.variant_key })
        assertEquals(listOf("c1"), queries.selectByVariantNames("source-1", listOf("bravo", "unknown")).executeAsList().map { it.key })
        val listed = queries.selectToList("source-1").executeAsList()
        assertEquals(listOf("c3", "na", "u", "c1"), listed.map { it.key })
        assertEquals(listOf("sport", "FR", "sport", "FR bravo", 3L), listed.last().let { listOf(it.group_key, it.country, it.theme, it.variant_key, it.variant_rank) })
        assertEquals(4L, queries.selectOrder("source-1", "c1").executeAsOne())
        assertEquals(listOf("c1" to 4L), queries.selectOrders("source-1", listOf("c1", "gone")).executeAsList().map { it.key to it.sort_order })
        assertNull(queries.selectLogo("source-1", "c1").executeAsOne().logo_cipher)
        assertNull(queries.selectLogo("source-1", "gone").executeAsOneOrNull())

        queries.deleteBySource("source-2")
        assertEquals(3, queries.selectByGroup("source-1", "sport").executeAsList().size)
        queries.deleteBySource("source-1")
        assertEquals(0, queries.selectByGroup("source-1", "sport").executeAsList().size)
    }

    /** What a refresh changes of a list, and how many channels each write touches: that tells whether anything did change. */
    @Test
    fun channelDifferenceQueries() {
        val staged = db.channelImportQueries
        val queries = db.channelQueries
        fun stage(key: String, order: Long, name: String = key) = staged.replace(
            source_id = "source-1", key = key, name = name, number = null, group_key = "g", logo_cipher = byteArrayOf(2), logo_digest = "logo of $key", provider_stream_id = null,
            stream_cipher = byteArrayOf(1), tvg_id = null, has_catchup = 0L, catchup_mode = null, catchup_days = null, catchup_source_cipher = null,
            headers_cipher = null, adult = 0L, sort_order = order, fingerprint = "print of $name", tvg_country = null, tvg_language = null, adult_found = 0L, section = null, is_radio = 0L,
        )
        fun change(at: Long): List<Long> = listOf(
            queries.insertImported("source-1"), queries.markGone(at, "source-1"), queries.markBack("source-1"), queries.updateRanks("source-1"),
        ).map { it.value }.also { staged.deleteAll() }
        db.sourceQueries.insert("source-1", SourceType.M3U, "Example", null, "http", "", null, 1L, 1L)
        assertEquals(false, queries.selectIsFormer("source-1").executeAsOne())
        driver.execute(null, "INSERT INTO channel (source_id, key, name, provider_stream_id, sort_order) VALUES ('source-2', 'a', 'Elsewhere', '1', 7)", 0)

        listOf("a", "b", "c").forEachIndexed { order, key -> stage(key, order.toLong()) }
        assertEquals(listOf(3L, 0L, 0L, 0L), change(1L))
        assertEquals(3L, queries.countKnown("source-1").executeAsOne())
        assertEquals(true, queries.selectIsFormer("source-1").executeAsOne())
        db.sourceQueries.updateRefreshedAt(1L, "source-1")
        assertNull(queries.selectIsFormer("source-1").executeAsOneOrNull())
        assertEquals(
            mapOf("a" to "print of a", "c" to "print of c"),
            queries.selectFingerprints("source-1", listOf("a", "c", "unknown")).executeAsList().associate { it.key to it.fingerprint },
        )

        listOf("a", "b", "c").forEachIndexed { order, key -> staged.replaceKept("source-1", key, order.toLong()) }
        assertEquals(listOf(0L, 0L, 0L, 0L), change(2L))

        stage("a", 5L, "renamed")
        staged.replaceKept("source-1", "a", 1L)
        staged.replaceKept("source-1", "c", 0L)
        assertEquals("the same one, given last", listOf(0L, 1L, 0L, 2L), change(3L))
        assertEquals(listOf("c", "a"), queries.selectToList("source-1").executeAsList().map { it.key })
        assertEquals(listOf("c", "a"), queries.selectByGroup("source-1", "g").executeAsList().map { it.key })
        assertEquals(2, queries.selectNames("source-1").executeAsList().size)
        assertEquals(listOf("a", "c"), queries.selectToClassify("source-1", "", 9L).executeAsList().map { it.key })
        assertNull(queries.selectByKey("source-1", "b").executeAsOneOrNull())
        assertNull(queries.selectOrder("source-1", "b").executeAsOneOrNull())
        assertNull(queries.selectLogo("source-1", "b").executeAsOneOrNull())
        assertEquals("gone, with a group nothing is known of", "b" to true, queries.selectLastKnown("source-1", "b").executeAsOneOrNull()?.let { it.name to it.is_adult })
        assertEquals(0L, queries.deleteGone("source-1", 3L).value)
        assertEquals(1, queries.selectFingerprints("source-1", listOf("b")).executeAsList().size)

        staged.replaceKept("source-1", "a", 1L)
        staged.replaceKept("source-1", "b", 2L)
        stage("c", 0L, "renamed")
        assertEquals(listOf(1L, 0L, 1L, 1L), change(4L))
        assertEquals(listOf("renamed", "a", "b"), queries.selectNames("source-1").executeAsList().map { it.name })
        assertEquals(7L, queries.selectOrder("source-2", "a").executeAsOne())

        listOf("a", "b").forEachIndexed { order, key -> staged.replaceKept("source-1", key, order.toLong()) }
        assertEquals(listOf(0L, 1L, 0L, 2L), change(5L))
        assertEquals(1L, queries.deleteGone("source-1", 6L).value)
        assertNull(queries.selectLastKnown("source-1", "c").executeAsOneOrNull())
        assertEquals(listOf("a", "b"), queries.selectNames("source-1").executeAsList().map { it.key })
        assertEquals(1, queries.selectNames("source-2").executeAsList().size)

        assertEquals(2L, queries.forgetFingerprints("source-1").value)
        assertEquals(0L, queries.countKnown("source-1").executeAsOne())
        assertEquals(queries.selectNames("source-1").executeAsList().size.toLong(), queries.countListed("source-1").executeAsOne())
    }

    /** What tells which new channel one that is gone became. */
    @Test
    fun channelAppearedQueries() {
        val staged = db.channelImportQueries
        val channels = db.channelQueries
        val appeared = db.channelAppearedQueries
        assertNull(channels.selectAnyKey("source-1").executeAsOneOrNull())
        listOf(
            "INSERT INTO provider_group (source_id, key, name, sort_order) VALUES ('source-1', 'g', 'News', 0)",
            "INSERT INTO channel (source_id, key, name, provider_stream_id, stream_cipher, group_key, logo_digest, removed_at) VALUES " +
                "('source-1', 'a', 'Alpha', NULL, x'01', 'g', 'logo-a', 5), ('source-1', 'b', 'Bravo', '2', NULL, 'h', NULL, 6), " +
                "('source-1', 'c', 'Charlie', NULL, x'02', NULL, 'logo-c', NULL), ('source-2', 'n', 'Elsewhere', '1', NULL, NULL, NULL, 7)",
        ).forEach { driver.execute(null, it, 0) }
        assertTrue(channels.selectAnyKey("source-1").executeAsOneOrNull() in listOf("a", "b", "c"))
        listOf("a", "c", "n", "m").forEachIndexed { order, key -> staged.replaceKept("source-1", key, order.toLong()) }

        appeared.insertStaged(at = 8L, source_id = "source-1")
        appeared.insertStaged(at = 9L, source_id = "source-1")
        assertEquals("neither those it has nor those it had", 2L, rowsIn("channel_appeared"))
        assertEquals(0, appeared.selectToCompare("source-1").executeAsList().size)
        driver.execute(
            null,
            "INSERT INTO channel (source_id, key, name, provider_stream_id, group_key, removed_at) VALUES ('source-1', 'n', 'New', '9', 'g', NULL), ('source-1', 'm', 'Gone again', '8', NULL, 9)",
            0,
        )
        val new = appeared.selectToCompare("source-1").executeAsOne()
        assertEquals(listOf("n", "New", "News", null, null, "9"), listOf(new.key, new.name, new.group_name, new.tvg_id, new.logo_digest, new.provider_stream_id))

        val gone = channels.selectGone("source-1", 4L).executeAsList()
        assertEquals(mapOf("a" to "News", "b" to "h", "m" to null), gone.associate { it.key to it.group_name })
        assertEquals("the last one first", listOf("m", "b"), channels.selectGone("source-1", 5L).executeAsList().map { it.key })
        assertEquals(listOf("logo-c"), channels.selectLogos("source-1").executeAsList())
        assertEquals(listOf("c"), channels.selectEncrypted("source-1").executeAsList())
        assertEquals(setOf("a", "c"), channels.selectStreamCiphers("source-1", listOf("a", "b", "c")).executeAsList().map { it.key }.toSet())
        // Those that are gone, that have no address or that are of another source are left out, whatever their replays have.
        driver.execute(
            null,
            "INSERT INTO channel (source_id, key, name, provider_stream_id, stream_cipher, catchup_source_cipher, removed_at) VALUES ('source-1', 'r', 'Replayed', NULL, x'03', x'04', NULL), " +
                "('source-1', 'x', 'Gone too', NULL, x'05', x'06', 9), ('source-1', 'y', 'No address', '7', NULL, x'07', NULL), ('source-2', 'r', 'Elsewhere', NULL, x'08', x'09', NULL)",
            0,
        )
        assertEquals(
            setOf(listOf<Byte>(2) to null, listOf<Byte>(3) to listOf<Byte>(4)),
            channels.selectListedStreamCiphers("source-1").executeAsList().map { it.stream_cipher?.toList() to it.catchup_source_cipher?.toList() }.toSet(),
        )

        appeared.deleteBefore("source-1", 9L)
        assertEquals(2L, rowsIn("channel_appeared"))
        appeared.deleteBefore("source-1", 10L)
        assertEquals(0L, rowsIn("channel_appeared"))
        staged.replaceKept("source-1", "z", 1L)
        appeared.insertStaged(at = 9L, source_id = "source-1")
        appeared.deleteBySource("source-2")
        assertEquals(1L, rowsIn("channel_appeared"))
        appeared.deleteBySource("source-1")
        assertEquals(0L, rowsIn("channel_appeared"))
    }

    /** Whether anything in place is an adult one: a channel by itself, or a group. */
    @Test
    fun anyAdultQuery() {
        val queries = db.channelQueries
        fun run(sql: String) = driver.execute(null, sql, 0)
        fun isAny() = queries.selectAnyAdult().executeAsOne()
        assertFalse("an empty database", isAny())

        run("INSERT INTO provider_group (source_id, key, name, sort_order, adult_found) VALUES ('source-1', 'g', 'Group', 0, 0)")
        run(
            "INSERT INTO channel (source_id, key, name, provider_stream_id, group_key, removed_at, adult_found) VALUES " +
                "('source-1', 'a', 'Alpha', '1', 'g', NULL, 0), ('source-1', 'b', 'Bravo', '2', NULL, NULL, 0)",
        )
        assertFalse("neither the channels, one of them without a group, nor the group", isAny())

        run("UPDATE channel SET adult_found = 1 WHERE key = 'b'")
        assertTrue("a channel without a group", isAny())
        run("UPDATE channel SET removed_at = 5 WHERE key = 'b'")
        assertFalse("it is gone", isAny())
        run("UPDATE channel SET adult_found = 1 WHERE key = 'a'")
        assertTrue("a channel of a plain group", isAny())
        run("UPDATE channel SET adult_found = 0 WHERE key = 'a'")
        assertFalse("no longer", isAny())

        run("UPDATE provider_group SET adult_found = 1")
        assertTrue("the group alone", isAny())
    }

    /** Where the channels of a group went, then what is proposed of it. */
    @Test
    fun renameQueries() {
        val channels = db.channelQueries
        val groups = db.groupTurnoverQueries
        val proposals = db.renameProposalQueries
        listOf(
            "INSERT INTO provider_group (source_id, key, name, sort_order, adult_found) VALUES ('source-1', 'new', 'New', 0, 1)",
            "INSERT INTO channel (source_id, key, name, provider_stream_id, group_key, removed_at, adult_found) VALUES " +
                "('source-1', 'a', 'Alpha', '1', 'old', NULL, 0), ('source-1', 'b', 'Bravo', '2', 'old', NULL, 0), ('source-1', 'c', 'Charlie', '3', 'old', NULL, 0), " +
                "('source-1', 'd', 'Delta', '4', 'old', 5, 0), ('source-1', 'e', 'Echo', '5', NULL, NULL, 1), ('source-1', 'f', 'Foxtrot', '6', 'new', NULL, 0), " +
                "('source-1', 'g', 'Golf', '7', 'lost', 5, 0), ('source-1', 'h', 'Hotel', '8', NULL, NULL, 0)",
            "INSERT INTO channel_import (source_id, key, sort_order, fingerprint, name, provider_stream_id, group_key) VALUES " +
                "('source-1', 'a', 0, 'f', 'Alpha', '1', 'other'), ('source-1', 'b', 1, 'f', 'Bravo', '2', 'new'), ('source-1', 'c', 2, 'f', 'Charlie', '3', 'new'), ('source-1', 'd', 3, 'f', 'Delta', '4', 'other')",
        ).forEach { driver.execute(null, it, 0) }
        assertEquals(listOf("new" to 2L, "other" to 1L), channels.selectWhereGroupGoes("source-1", "old").executeAsList().map { it.group_key to it.channels })
        assertEquals(3L, channels.selectCountOfGroup("source-1", "old").executeAsOne())
        assertEquals(setOf("a", "b", "c", "d", "f", "g"), channels.selectGroupKeys("source-1").executeAsList().map { it.key }.toSet())

        groups.replace("source-1", "old", "First", 0L, null, 1L)
        groups.replace("source-1", "old", "Old", 0L, "new", 6L)
        groups.replace("source-1", "new", null, 0L, null, 7L)
        groups.replace("source-2", "old", "Elsewhere", 1L, null, 6L)
        assertEquals(mapOf("old" to "Old", "new" to null), groups.selectBySource("source-1").executeAsList().associate { it.key to it.gone_name })
        // By itself, by its group, by that it left with, and one whose group nothing is known of.
        val adults = listOf("a", "e", "f", "d", "g", "h").map { proposals.selectIsAdultChannel("source-1", it).executeAsOne() }
        assertEquals(listOf(false, true, true, false, true, false), adults)
        assertEquals(listOf(true, false, true), listOf("new", "old", "lost").map { proposals.selectIsAdultGroup(source_id = "source-1", key = it).executeAsOne() })

        proposals.insert("source-1", "x", "y", "X", "Y", "NAME", 80L, 5L)
        proposals.insert("source-1", "x", "z", "X", "Z", "NAME", 80L, 5L)
        proposals.insert("source-1", "w", "v", "W", "V", "STREAM", 90L, 9L)
        proposals.insert("source-2", "x", "y", "X", "Y", "NAME", 70L, 1L)
        assertEquals(listOf("w" to "v", "x" to "z", "x" to "y"), proposals.selectAll().executeAsList().map { it.gone to it.became })
        assertEquals("z", proposals.selectOne("source-1", "x").executeAsOne())
        proposals.deleteBefore("source-1", 9L)
        assertEquals(listOf("source-1", "source-2"), proposals.selectAll().executeAsList().map { it.source_id })
        proposals.deleteOne("source-2", "x")
        proposals.deleteBySource("source-1")
        assertEquals(0L, rowsIn("rename_proposal"))

        groups.deleteOne("source-1", "new")
        groups.deleteBefore("source-1", 6L)
        assertEquals(listOf("old"), groups.selectBySource("source-1").executeAsList().map { it.key })
        groups.deleteBefore("source-1", 7L)
        groups.deleteBySource("source-1")
        assertEquals(1L, rowsIn("group_turnover"))
        groups.deleteBySource("source-2")
        assertEquals(0L, rowsIn("group_turnover"))
    }

    @Test
    fun effectiveListQueries() {
        val queries = db.effectiveListQueries
        val channels = db.channelQueries
        db.profileQueries.insertIfEmpty("profile-1", "First", 1L, 1L)
        assertEquals(listOf("profile-1"), queries.selectOutdated().executeAsList())
        queries.open(source_id = "", request = "first", profile_id = "profile-1")
        assertEquals(listOf("profile-1"), queries.selectOutdated().executeAsList())
        queries.open(source_id = "", request = "again", profile_id = "profile-1")
        queries.open(source_id = "", request = "first", profile_id = "gone")
        assertNull(queries.selectList("gone", "").executeAsOneOrNull())
        assertEquals(listOf("first", null), queries.selectList("profile-1", "").executeAsOne().let { listOf(it.request, it.list_id) })

        listOf("c1", "c2").forEachIndexed { order, key ->
            db.channelImportQueries.replace(
                source_id = "source-1", key = key, name = "Name $key", number = 7L, group_key = null, logo_cipher = null, logo_digest = null,
                provider_stream_id = key, stream_cipher = null, tvg_id = null, has_catchup = 1L, catchup_mode = null, catchup_days = 3L,
                catchup_source_cipher = null, headers_cipher = null, adult = 0L, sort_order = order.toLong(), fingerprint = "f",
                tvg_country = null, tvg_language = null, adult_found = 0L, section = null, is_radio = 0L,
            )
        }
        channels.insertImported("source-1")
        for (list in listOf(-5L, 6L)) {
            queries.insertGroup(list, 0L, null, 0L, "favorites", null)
            queries.insertGroup(list, 2L, ListGrouping.COUNTRY, 2L, "country/FR", "k")
            queries.insertGroup(list, 1L, ListGrouping.PROVIDER, 1L, "group/source-1/", "V")
            listOf("c1", "c2", "gone").forEachIndexed { rank, key ->
                queries.insertChannel(list, "source-1", key, 1L, rank.toLong(), 2L, 0L, 3L, 0L, 4L, 0L)
            }
            queries.insertMember(list, 0L, 1L, "source-1", "c1")
            queries.insertMember(list, 0L, 0L, "source-1", "c2")
        }
        assertEquals(0, queries.selectChannels("profile-1", "", 0L).executeAsList().size)

        queries.putInPlace(-5L, "profile-1", "")
        assertEquals(listOf(-5L, "first"), queries.selectList("profile-1", "").executeAsOne().let { listOf(it.list_id, it.made_for) })
        assertEquals(emptyList<String>(), queries.selectOutdated().executeAsList())
        val groups = queries.selectGroups("profile-1", "").executeAsList()
        assertEquals(listOf(null, ListGrouping.PROVIDER, ListGrouping.COUNTRY), groups.map { it.grouping })
        assertEquals("V", groups[1].default_place)
        assertEquals(listOf(true, false), listOf("source-1", "source-2").map { queries.selectHasSource(list_id = -5L, source_id = it).executeAsOne() })
        assertEquals("a list that is not there", false, queries.selectHasSource(list_id = 7L, source_id = "source-1").executeAsOne())
        fun showsGroup(key: String, profile: String = "profile-1") = queries.selectShowsGroup(key = key, profile_id = profile, source_id = "").executeAsOne()
        assertEquals(listOf(true, false, false), listOf(showsGroup("country/FR"), showsGroup("country/BE"), showsGroup("country/FR", "gone")))
        val shown = queries.selectChannels("profile-1", "", 0L).executeAsList().sortedBy { it.provider_position }
        assertEquals(listOf("c1" to "Name c1", "c2" to "Name c2"), shown.map { it.channel_key to it.name })
        // c1 by itself, c2 by its group.
        driver.execute(null, "INSERT INTO provider_group (source_id, key, name, sort_order, adult_found) VALUES ('source-1', 'adult', 'Adult', 0, 1)", 0)
        driver.execute(null, "UPDATE channel SET adult_found = key = 'c1', group_key = CASE key WHEN 'c2' THEN 'adult' END", 0)
        assertEquals(listOf(0, 2), listOf(0L, 1L).map { queries.selectChannels("profile-1", "", it).executeAsList().size })
        assertEquals("only adult ones, by themselves or by their group", false, showsGroup("country/FR"))
        assertEquals(listOf(true, true), listOf("c1", "c2").map { channels.selectLastKnown("source-1", it).executeAsOne().is_adult })
        driver.execute(null, "DELETE FROM provider_group WHERE key = 'adult'", 0)
        driver.execute(null, "UPDATE channel SET adult_found = 0", 0)
        assertEquals("shown, with a group nothing is known of", 2, queries.selectChannels("profile-1", "", 0L).executeAsList().size)
        assertEquals(true, showsGroup("country/FR"))
        driver.execute(null, "UPDATE channel SET removed_at = 1", 0)
        assertEquals("all of them gone", false, showsGroup("country/FR"))
        driver.execute(null, "UPDATE channel SET removed_at = NULL", 0)
        driver.execute(null, "UPDATE channel SET removed_at = 1 WHERE key = 'c2'", 0)
        assertEquals("left with its group", listOf(false, true), listOf("c1", "c2").map { channels.selectLastKnown("source-1", it).executeAsOne().is_adult })
        driver.execute(null, "UPDATE channel SET removed_at = NULL", 0)
        assertEquals(listOf("c2", "c1"), queries.selectMembers("profile-1", "").executeAsList().map { it.channel_key })
        // c2 is another quality of the line of c1.
        for (list in listOf(-5L, 6L)) {
            queries.insertVariant(list, "source-1", "c1", 0L, "c1")
            queries.insertVariant(list, "source-1", "c1", 1L, "c2")
        }
        assertEquals(listOf("c1", "c2"), queries.selectLine("profile-1", "source-1", "c1").executeAsList())
        // Whichever of its qualities is asked for.
        fun hasAdultQuality() = listOf("c1", "c2").map { queries.selectHasAdultQuality("profile-1", "source-1", it).executeAsOne() }.distinct().single()
        assertEquals("no quality is an adult one", false, hasAdultQuality())
        driver.execute(null, "UPDATE channel SET adult_found = 1 WHERE key = 'c2'", 0)
        assertEquals("one is, still delivered", true, hasAdultQuality())
        driver.execute(null, "UPDATE channel SET removed_at = 1 WHERE key = 'c2'", 0)
        assertEquals("the same one, no longer delivered", false, hasAdultQuality())
        driver.execute(null, "UPDATE channel SET adult_found = 0, removed_at = NULL", 0)
        assertEquals(listOf("c1" to "c1", "c1" to "c2"), queries.selectLines("profile-1", "source-1", listOf("c1", "c2")).executeAsList().map { it.channel_key to it.member_key })
        assertEquals(listOf("c2" to "c1"), queries.selectLeaders("profile-1", "source-1", listOf("c2", "none")).executeAsList().map { it.member_key to it.channel_key })
        assertEquals(listOf("c1" to "c1", "c1" to "c2"), queries.selectVariants("profile-1", "").executeAsList().map { it.channel_key to it.member_key })
        assertEquals(listOf(false, false), queries.selectVariants("profile-1", "").executeAsList().map { it.is_adult })
        assertEquals(
            queries.selectVariants("profile-1", "").executeAsList().filter { it.has_guide }.map { it.member_key }.toSet(),
            queries.selectMatchedQualities("profile-1", "").executeAsList().map { it.member_key }.toSet(),
        )
        assertEquals(listOf("c2"), queries.selectChannelsAmong("profile-1", "source-1", listOf("c2", "none"), 0L).executeAsList().map { it.channel_key })
        assertEquals(listOf("c1" to "c1", "c1" to "c2"), queries.selectVariantsAmong("profile-1", "source-1", listOf("c1", "c2")).executeAsList().map { it.channel_key to it.member_key })
        assertEquals(
            listOf("c1" to 0L, "c2" to 0L, "c2" to 1L, "gone" to 2L),
            queries.selectListed("profile-1", "source-1").executeAsList().map { it.channel_key to it.provider_position }.sortedWith(compareBy({ it.first }, { it.second })),
        )
        assertEquals(emptyList<String>(), queries.selectListed("profile-2", "source-1").executeAsList().map { it.channel_key })
        // The rows of one list, then one of each deleted, as a change written over a list does: the other list keeps all of its own.
        assertEquals(listOf(0L to null, 1L to ListGrouping.PROVIDER, 2L to ListGrouping.COUNTRY), queries.selectGroupRows(6L).executeAsList().map { it.id to it.grouping }.sortedBy { it.first })
        assertEquals(listOf("c1", "c2", "gone"), queries.selectChannelRows(6L).executeAsList().map { it.channel_key }.sorted())
        assertEquals(listOf(0L to "c2", 0L to "c1"), queries.selectMemberRows(6L).executeAsList().map { it.group_id to it.channel_key })
        assertEquals(listOf("c1" to "c1", "c1" to "c2"), queries.selectVariantRows(6L).executeAsList().map { it.channel_key to it.member_key })
        queries.deleteGroup(6L, 2L)
        queries.deleteChannel(6L, "source-1", "gone")
        queries.deleteMembersOf(6L, 0L)
        queries.deleteLine(6L, "source-1", "c1")
        assertEquals(listOf(0L, 1L), queries.selectGroupRows(6L).executeAsList().map { it.id }.sorted())
        assertEquals(listOf("c1", "c2"), queries.selectChannelRows(6L).executeAsList().map { it.channel_key }.sorted())
        assertEquals(0, queries.selectMemberRows(6L).executeAsList().size + queries.selectVariantRows(6L).executeAsList().size)
        assertEquals(listOf(3, 3, 2, 2), listOf(queries.selectGroupRows(-5L), queries.selectChannelRows(-5L), queries.selectMemberRows(-5L), queries.selectVariantRows(-5L)).map { it.executeAsList().size })
        queries.outdate("same/first", "profile-1")
        queries.outdateOverlay("other", "profile-1")
        assertEquals("same/other", queries.selectList("profile-1", "").executeAsOne().request)
        queries.outdate("second", "profile-1")
        queries.outdateOverlay("third", "profile-1")
        assertEquals("third", queries.selectList("profile-1", "").executeAsOne().request)
        queries.outdate("second", "profile-1")
        assertEquals(listOf("second", "first"), queries.selectList("profile-1", "").executeAsOne().let { listOf(it.request, it.made_for) })
        assertEquals(listOf("profile-1"), queries.selectOutdated().executeAsList())

        assertEquals(setOf(-5L, 6L), queries.selectListIds().executeAsList().toSet())
        queries.insertChannel(6L, "source-1", "c3", 1L, 2L, 2L, 0L, 3L, 0L, 4L, 0L)
        queries.insertVariant(6L, "source-1", "c1", 0L, "c1")
        assertEquals(listOf(2L, 1L, 0L), List(3) { queries.deleteSomeChannels(6L, 2L).value })
        assertEquals(listOf(1L, 0L), List(2) { queries.deleteSomeVariants(6L, 2L).value })
        queries.deleteMembers(6L)
        queries.deleteGroups(6L)
        assertEquals(2L, rowsIn("effective_variant"))
        assertEquals(listOf(-5L), queries.selectListIds().executeAsList())
        assertEquals(2, queries.selectChannels("profile-1", "", 0L).executeAsList().size)
        assertEquals(listOf(3L, 2L), listOf("effective_channel", "effective_member").map(::rowsIn))
        queries.deleteByProfile("gone")
        assertEquals(1L, rowsIn("effective_list"))
        queries.deleteByProfile("profile-1")
        assertEquals(0L, rowsIn("effective_list"))
    }

    @Test
    fun effectiveListQueriesOfOneSource() {
        val queries = db.effectiveListQueries
        db.profileQueries.insertIfEmpty("profile-1", "First", 1L, 1L)
        listOf("source-1", "source-2").forEachIndexed { rank, id -> db.sourceQueries.insert(id, SourceType.M3U, "Fictive", null, "http", "", null, rank.toLong(), 1L) }
        fun outdated() = queries.selectOutdatedOfSources().executeAsList().map { it.profile_id to it.source_id }
        fun requests() = queries.selectLists("profile-1").executeAsList().associate { it.source_id to it.request }
        assertEquals(listOf("profile-1" to "source-1", "profile-1" to "source-2"), outdated())
        listOf("", "source-1", "source-2", "gone").forEach { queries.open(source_id = it, request = "d/first", profile_id = "profile-1") }
        assertEquals(listOf("", "source-1", "source-2"), requests().keys.toList())

        queries.outdateOverlayOfSource("a", "profile-1", "source-1")
        assertEquals(listOf("d/a", "d/a", "d/first"), requests().values.toList())
        queries.outdateOfSource("e/b", "profile-1", "source-1")
        assertEquals(listOf("e/b", "e/b", "d/first"), requests().values.toList())
        queries.outdateOverlaysOfSources("c", "profile-1")
        assertEquals(listOf("e/b", "e/c", "d/c"), requests().values.toList())

        queries.putInPlace(7L, "profile-1", "source-2")
        assertEquals(listOf("profile-1" to "source-1"), outdated())
        assertEquals(7L, queries.selectList("profile-1", "source-2").executeAsOne().list_id)
        queries.withdraw("w", "profile-1", "source-2")
        assertEquals(listOf("d/w", null, null), queries.selectList("profile-1", "source-2").executeAsOne().let { listOf(it.request, it.list_id, it.made_for) })
        assertEquals("that of the other source is left as it is", "e/c", requests()["source-1"])
        assertEquals("it is to be made again", listOf("profile-1" to "source-1", "profile-1" to "source-2"), outdated())
        queries.deleteOtherKind("profile-1", "source-2")
        assertEquals(listOf("source-1", "source-2"), requests().keys.toList())
        queries.deleteBySource("profile-1", "source-1")
        assertEquals(listOf("source-2"), requests().keys.toList())
        queries.deleteOtherKind("profile-1", "")
        assertEquals(0L, rowsIn("effective_list"))
    }

    @Test
    fun classificationDueQueries() {
        val queries = db.classificationDueQueries
        listOf("source-1", "source-2").forEach { db.sourceQueries.insert(it, SourceType.M3U, "Example", null, "http", "", null, 1L, 1L) }
        queries.ask("first", "source-1")
        queries.ask("first", "gone")
        assertEquals("source-1", queries.selectNext().executeAsOne().source_id)
        queries.advance("k", "source-1")
        assertEquals("k", queries.selectBySource("source-1").executeAsOne().after_key)

        queries.ask("second", "source-1")
        assertEquals("second" to "", queries.selectBySource("source-1").executeAsOne().let { it.request to it.after_key })
        queries.askAll("third")
        assertEquals(listOf("third", "third"), listOf("source-1", "source-2").map { queries.selectBySource(it).executeAsOne().request })
        queries.deleteBySource("source-1")
        assertEquals("source-2", queries.selectNext().executeAsOne().source_id)
    }

    @Test
    fun sourceGuideQueries() {
        val queries = db.sourceGuideQueries
        queries.insert("source-1", 1L, byteArrayOf(2))
        queries.insert("source-1", 0L, byteArrayOf(1))
        queries.insert("source-2", 0L, byteArrayOf(3))

        assertEquals(listOf<Byte>(1, 2), queries.selectBySource("source-1").executeAsList().map { it.single() })

        queries.deleteBySource("source-1")
        assertEquals(0, queries.selectBySource("source-1").executeAsList().size)
        assertEquals(1, queries.selectBySource("source-2").executeAsList().size)
    }

    @Test
    fun epgSourceAndSourceEpgQueries() {
        val guides = db.epgSourceQueries
        guides.insert("guide-1", "example.invalid", byteArrayOf(1), -60L, 5L, 1L, 1L, "source-1")
        guides.insert("guide-0", null, byteArrayOf(2), 0L, 5L, 2L, 1L, null)
        assertEquals(listOf("guide-1", "guide-0"), guides.selectAll().executeAsList().map { it.id })
        // The identifiers part those of one date alone.
        guides.insert("a", null, byteArrayOf(2), 0L, 5L, 2L, 1L, null)
        assertEquals(listOf("guide-1", "a", "guide-0"), guides.selectAll().executeAsList().map { it.id })
        guides.deleteById("a")
        driver.execute(null, "UPDATE epg_source SET etag = 'e', last_refreshed_at = 3", 0)

        guides.updateSettings(30L, 6L, 2L, "guide-1")
        val updated = guides.selectById("guide-1").executeAsOne()
        assertEquals(listOf(30L, 6L, 2L), listOf(updated.offset_minutes, updated.refresh_interval_ms, updated.updated_at))
        assertEquals("e", updated.etag)
        assertEquals(listOf("guide-1"), guides.selectAbandoned().executeAsList())
        guides.replaceAddress("moved.invalid", byteArrayOf(3, 4), null, "guide-1")
        assertEquals(emptyList<String>(), guides.selectAbandoned().executeAsList())
        val moved = guides.selectById("guide-1").executeAsOne()
        assertEquals("moved.invalid", moved.host)
        assertArrayEquals(byteArrayOf(3, 4), moved.url_cipher)
        assertNull(moved.etag)
        assertNull(moved.last_refreshed_at)
        assertEquals("e", guides.selectById("guide-0").executeAsOne().etag)
        guides.updateAnnouncedBy("source-2", "guide-1")
        assertEquals("the address and the other guide are kept", listOf("source-2" to "moved.invalid", null to null), listOf("guide-1", "guide-0").map { id -> guides.selectById(id).executeAsOne().let { it.announced_by to it.host } })
        assertEquals(listOf("guide-1"), guides.selectAbandoned().executeAsList())
        guides.updateAnnouncedBy(null, "guide-1")
        assertEquals(emptyList<String>(), guides.selectAbandoned().executeAsList())

        val links = db.sourceEpgQueries
        links.replace("source-1", "guide-1", GuideOrigin.ANNOUNCED)
        links.replace("source-1", "guide-1", GuideOrigin.MANUAL)
        links.replace("source-1", "guide-0", GuideOrigin.MANUAL)
        links.replace("source-2", "guide-1", GuideOrigin.ANNOUNCED)
        links.replace("source-3", "guide-0", GuideOrigin.ANNOUNCED)
        assertEquals(
            mapOf("guide-1" to GuideOrigin.MANUAL, "guide-0" to GuideOrigin.MANUAL),
            links.selectBySource("source-1").executeAsList().associate { it.epg_source_id to it.origin },
        )
        assertEquals(4, links.selectAll().executeAsList().size)
        assertEquals(setOf("source-1", "source-2"), links.selectByGuide("guide-1").executeAsList().map { it.source_id }.toSet())
        db.sourceQueries.insert("source-1", SourceType.M3U, "Example", null, "http", "", null, 1L, 1L)
        assertEquals(emptyList<String>(), links.selectUnmatched("guide-1").executeAsList())
        db.sourceQueries.updateRefreshedAt(8L, "source-1")
        assertEquals(listOf("source-1"), links.selectUnmatched("guide-1").executeAsList())
        fun validators() = guides.selectAll().executeAsList().map { it.etag to it.last_modified }
        listOf("guide-1", "guide-0").forEach { guides.updateValidators("e", "m", it) }
        guides.forgetValidatorsOf("source-2")
        assertEquals(listOf(null to null, "e" to "m"), validators())
        guides.forgetAllValidators()
        assertEquals(listOf(null to null, null to null), validators())
        links.delete("source-1", "guide-1")
        assertEquals(listOf("source-2"), links.selectByGuide("guide-1").executeAsList().map { it.source_id })
        links.deleteBySource("source-1")
        assertEquals(listOf("source-3"), links.selectByGuide("guide-0").executeAsList().map { it.source_id })
        links.deleteByGuide("guide-0")
        assertEquals(0, links.selectBySource("source-3").executeAsList().size)

        guides.deleteById("guide-1")
        assertNull(guides.selectById("guide-1").executeAsOneOrNull())
    }

    /** What tells when a guide is due. */
    @Test
    fun guidePlanQueries() {
        val guides = db.epgSourceQueries
        guides.insert("guide-1", null, byteArrayOf(1), 0L, 5L, 1L, 1L, null)
        guides.insert("guide-0", null, byteArrayOf(1), 0L, 5L, 1L, 1L, null)
        db.sourceEpgQueries.replace("source-1", "guide-1", GuideOrigin.MANUAL)
        fun dates() = guides.selectPlans().executeAsOne().let { listOf(it.last_refreshed_at, it.last_checked_at, it.failures) }
        assertEquals("guide-1", guides.selectPlans().executeAsOne().id)
        assertEquals(listOf(null, null, 0L), dates())

        guides.updateRefreshed(at = 7L, id = "guide-1")
        assertEquals(listOf(7L, 7L, 0L), dates())
        guides.expire("guide-1")
        assertEquals(listOf(null, 7L, 0L), dates())
        guides.expireNow("guide-1")
        assertEquals(listOf(null, null, 0L), dates())
        guides.updateFailed(9L, 2L, RefreshFailure.TRUNCATED, "guide-1")
        assertEquals(RefreshFailure.TRUNCATED, guides.selectById("guide-1").executeAsOne().failure)
        guides.expireNow("guide-1")
        assertEquals(listOf(null, 9L, 2L), dates())
        guides.replaceAddress(null, byteArrayOf(2), null, "guide-1")
        assertEquals(listOf(null, null, 0L), dates())
    }

    /** The queries of an import of a guide, its owner included. */
    @Test
    fun guideImportQueries() {
        val channels = db.epgChannelQueries
        val programmes = db.programmeQueries
        db.epgSourceQueries.insert("guide-1", null, byteArrayOf(1), 0L, 5L, 1L, 1L, null)
        db.epgSourceQueries.insert("guide-2", null, byteArrayOf(1), 0L, 5L, 2L, 1L, null)
        db.sourceEpgQueries.replace("source-1", "guide-1", GuideOrigin.MANUAL)
        db.sourceEpgQueries.replace("source-1", "guide-2", GuideOrigin.MANUAL)
        assertNull(programmes.selectLastId().executeAsOne().max)

        assertEquals(1L, channels.insert("guide-1", "old", "Old").value)
        assertEquals(1L, channels.insert("guide-2", "other", "Other").value)
        assertEquals(1L, channels.insert("staged", "new", "New").value)
        assertEquals("given twice", 0L, channels.insert("staged", "new", "Again").value)
        assertEquals(listOf("old", "other"), channels.selectBySource("source-1").executeAsList().map { it.xmltv_id })
        assertEquals(
            listOf("guide-1" to "new", "guide-2" to "other"),
            channels.selectBySourceWithStaged("guide-1", "staged", "source-1").executeAsList().map { it.id to it.xmltv_id },
        )

        val old = channels.selectIds("guide-1").executeAsOne().id
        val new = channels.selectIds("staged").executeAsOne().id
        // The count of rows is what the import goes by: Android must give 0 for an ignored one.
        assertEquals(1L, programmes.insert(1L, old, 10L, 20L, null, null).value)
        assertEquals(1L, programmes.insert(2L, old, 20L, null, "News", "CSA\t12").value)
        assertEquals(0L, programmes.insert(3L, old, 20L, 30L, null, null).value)
        assertEquals(1L, programmes.insert(3L, new, 20L, 30L, null, null).value)
        (1L..3L).forEach { programmes.insertText(it, "fr", "Title", null, null) }
        // What the live banner reads: a programme ends at its stop, or where the next one starts.
        assertEquals(listOf(1L, 2L), programmes.selectFrom(old, 15L, 3L).executeAsList().map { it.id })
        assertEquals(listOf(2L), programmes.selectFrom(old, 25L, 3L).executeAsList().map { it.id })
        // What the list of the channels reads: a programme once per title, and the end of one that gives none.
        programmes.insertText(2L, "en", null, "Subtitle", null)
        val around = { from: Long, until: Long -> programmes.selectAround(old, from, until).executeAsList().map { listOf(it.start, it.stop, it.lang, it.title) } }
        assertEquals(listOf(listOf(10L, 20L, "fr", "Title"), listOf(20L, null, "fr", "Title"), listOf(20L, null, "en", null)), around(15L, 21L))
        assertEquals(listOf(listOf(10L, 20L, "fr", "Title")), around(5L, 20L))
        // What the grid reads: the nearest programme on each side too, or only what comes after or before what it has.
        val window = { after: Long, from: Long, until: Long, before: Long ->
            programmes.selectWindow(old, after = after, from = from, until = until, before = before).executeAsList().map { it.start }.distinct()
        }
        assertEquals(listOf(10L, 20L), window(Long.MIN_VALUE, 20L, 25L, Long.MAX_VALUE))
        assertEquals(listOf(10L), window(Long.MIN_VALUE, 5L, 8L, Long.MAX_VALUE))
        assertEquals(listOf(20L), window(11L, 11L, 15L, Long.MAX_VALUE))
        assertEquals(listOf(10L), window(Long.MIN_VALUE, 15L, 19L, 19L))
        assertEquals(listOf(20L, null), listOf(20L, 21L).map { programmes.selectNextStart(old, it).executeAsOne().min })
        assertEquals(mapOf(null to 1L, "News" to 1L), programmes.selectCategories(old).executeAsList().associate { it.categories to it.programmes })
        // One language a programme, the first by its code.
        assertEquals(
            setOf(Triple<String?, String?, Long>(null, null, 1L), Triple("Subtitle", null, 1L)),
            programmes.selectTextHeads(old).executeAsList().map { Triple(it.sub_title_head, it.description_head, it.programmes) }.toSet(),
        )
        assertEquals(listOf("fr" to "Title", "en" to null), programmes.selectTexts(2L).executeAsList().map { it.lang to it.title })
        assertEquals(3L, programmes.selectLastId().executeAsOne().max)

        assertEquals(20L, programmes.selectLastStart("guide-1").executeAsOne().max)
        assertNull(programmes.selectLastStart("guide-2").executeAsOne().max)

        // Five at once: the row given twice is left out, the others are in.
        val five = programmes.insertFive(
            10L, new, 100L, 110L, "News", null, 11L, new, 110L, null, null, "CSA\t12", 12L, new, 100L, 120L, null, null,
            13L, new, 120L, 130L, null, null, 14L, new, 130L, 140L, null, null,
        )
        assertEquals(4L, five.value)
        assertEquals(listOf(10L, 11L, 13L, 14L), programmes.selectIdsAfter(9L).executeAsList())
        programmes.insertFiveTexts(
            10L, "fr", "Ten", null, null, 10L, "en", null, "Subtitle", null, 11L, "", "Eleven", null, "Description",
            13L, "fr", "Thirteen", null, null, 14L, "fr", "Fourteen", null, null,
        )
        assertEquals(listOf("fr" to "Ten", "en" to null), programmes.selectTexts(10L).executeAsList().map { it.lang to it.title })
        assertEquals("Description", programmes.selectTexts(11L).executeAsOne().description)
        driver.execute(null, "DELETE FROM programme_text WHERE programme_id >= 10", 0)
        driver.execute(null, "DELETE FROM programme WHERE id >= 10", 0)

        // What is over at a time, the second programme lasting a hundred.
        val other = channels.selectIds("guide-2").executeAsOne().id
        listOf(Triple(4L, 10L, 20L), Triple(5L, 20L, null), Triple(6L, 50L, 60L)).forEach { (id, start, stop) ->
            programmes.insert(id, other, start, stop, null, null)
            programmes.insertText(id, "fr", "Title", null, null)
        }
        assertEquals(emptyList<Long>(), channels.selectWithOver("guide-2", 19L, 100L).executeAsList().map { it.id })
        assertEquals(listOf(other to "other"), channels.selectWithOver("guide-2", 20L, 100L).executeAsList().map { it.id to it.xmltv_id })
        programmes.deleteOverTexts(other, 60L, 100L, 1L)
        assertEquals(1L, programmes.deleteOver(other, 60L, 100L, 1L).value)
        programmes.deleteOverTexts(other, 60L, 100L, 500L)
        assertEquals(1L, programmes.deleteOver(other, 60L, 100L, 500L).value)
        assertEquals(listOf(5L), programmes.selectFrom(other, 0L, 3L).executeAsList().map { it.id })
        programmes.deleteOverTexts(other, 120L, 100L, 500L)
        assertEquals(1L, programmes.deleteOver(other, 120L, 100L, 500L).value)
        assertEquals(listOf(4L, 3L), listOf(rowsIn("programme_text"), rowsIn("programme")))

        channels.changeOwner(new_owner = "nobody", old_owner = "guide-1")
        channels.changeOwner(new_owner = "guide-1", old_owner = "staged")
        assertEquals(listOf("new", "other"), channels.selectBySource("source-1").executeAsList().map { it.xmltv_id })
        assertEquals(listOf(old), channels.selectOrphans().executeAsList())
        assertEquals(1L, programmes.selectAnyByChannel(old).executeAsOneOrNull())

        programmes.deleteFirstTextsByChannel(old, 1L)
        assertEquals(1L, programmes.deleteFirstByChannel(old, 1L).value)
        assertEquals(listOf(3L, 2L), listOf(rowsIn("programme_text"), rowsIn("programme")))
        programmes.deleteFirstTextsByChannel(old, 500L)
        assertEquals(1L, programmes.deleteFirstByChannel(old, 500L).value)
        assertNull(programmes.selectAnyByChannel(old).executeAsOneOrNull())
        channels.deleteOrphans()
        assertEquals(listOf(1L, 1L, 2L), listOf(rowsIn("programme_text"), rowsIn("programme"), rowsIn("epg_channel")))
    }

    /** The index of the titles: a virtual table, whose plans and deletions are those of the system SQLite alone. */
    @Test
    fun programmeFtsQueries() {
        listOf(
            "INSERT INTO source (id, type, name, offset_minutes, created_at, updated_at) VALUES ('s', 'XTREAM', 'Fictive', 1, 1, 1)",
            "INSERT INTO epg_source (id, url_cipher, refresh_interval_ms, offset_minutes, created_at, updated_at) VALUES ('g', x'00', 1, 2, 1, 1)",
            "INSERT INTO epg_channel (id, epg_source_id, xmltv_id, display_names) VALUES (1, 'g', 'one', 'One'), (2, 'g', 'two', 'Two')",
            "INSERT INTO epg_match (source_id, channel_key, epg_source_id, xmltv_id, method, score) VALUES " +
                "('s', 'a', 'g', 'one', 'TVG_ID', 100), ('s', 'b', 'g', 'one', 'NAME', 80), ('s', 'hidden', 'g', 'two', 'TVG_ID', 100)",
            "INSERT INTO channel (source_id, key, name, provider_stream_id, sort_order, has_catchup, catchup_days) VALUES " +
                "('s', 'a', 'A', '1', 1, 1, 3), ('s', 'b', 'B', '2', 0, 0, NULL), ('s', 'hidden', 'C', '3', 2, 1, 3)",
            "INSERT INTO effective_list (profile_id, request, list_id, made_for) VALUES ('p', 'r', 7, 'r')",
            "INSERT INTO effective_channel VALUES (7, 's', 'a', 0, 0, 0, 0, 0, 0, 0, 0), (7, 's', 'b', 0, 0, 0, 0, 0, 0, 0, 0)",
            "INSERT INTO programme (id, epg_channel_id, start, stop) VALUES (1, 1, 0, 100), (2, 1, 100, 200), (3, 1, 200, NULL), (4, 1, 400, NULL), (5, 2, 100, 200)",
            "INSERT INTO programme_text (programme_id, lang, title) VALUES (1, 'fr', 'Le Débat'), (1, 'en', 'Debate'), (2, '', 'Le Grand Débat'), (3, 'fr', NULL), (4, 'fr', 'Débat'), (5, 'fr', 'Débat')",
        ).forEach { driver.execute(null, it, 0) }
        val queries = db.programmeFtsQueries

        assertEquals(listOf(2L, 5L, null), listOf(0L, 2L, 5L).map { queries.selectStepEnd(it, if (it == 0L) 2L else 100L).executeAsOne().max })
        assertEquals(1L, queries.insert(1L, "le debat debate").value)
        assertEquals(listOf(2L to "Le Grand Débat", 4L to "Débat"), queries.selectMissing(0L, 4L).executeAsList().map { it.id to it.title })
        queries.insert(2L, "le grand debat")
        // The line of the third programme is empty: it has no row.
        queries.insertLines(2L, "\ndebat\ndebat\n")
        assertEquals(4L, rowsIn("programme_fts"))

        // Shown three minutes later than the guide says.
        val shift = 180_000L
        fun coming(words: String, now: Long, count: Long = 10L, adults: Long = 0L) = queries.selectComing(words = words, now = now + shift, profile_id = "p", shows_adults = adults, count = count).executeAsList().map { it.id }
        fun past(words: String, now: Long, count: Long = 10L, adults: Long = 0L) = queries.selectPast(words, 50L, now + shift, "p", adults, count).executeAsList().map { it.id }
        fun onAir(words: String, now: Long, count: Long = 10L, adults: Long = 0L) = queries.selectOnAir(words = words, longest = 50L, now = now + shift, profile_id = "p", shows_adults = adults, count = count).executeAsList().map { it.id }
        assertEquals("not yet started", listOf(2L, 4L), coming("deb*", 99L))
        assertEquals(listOf(1L), onAir("deb*", 99L))
        assertEquals(listOf(2L), coming("deb*", 99L, count = 1L))
        assertEquals(listOf(2L), onAir("deb* gra*", 100L))
        assertEquals("an operator in lower case is a word", emptyList<Long>(), onAir("deb* or* gra*", 100L))
        assertEquals(listOf(4L), coming("debat*", 200L))
        assertEquals(listOf(4L), onAir("debat*", 449L))
        assertEquals("the last one lasts a while", emptyList<Long>(), onAir("debat*", 450L))
        assertEquals(listOf(4L, 2L, 1L), past("debat*", 450L))
        assertEquals(listOf(2L), past("debat*", 449L, count = 1L))
        assertEquals(emptyList<Long>(), queries.selectComing(words = "debat*", now = 0L, profile_id = "nobody", shows_adults = 0L, count = 10L).executeAsList().map { it.id })
        assertEquals(
            listOf(listOf("b", 0L, null, 2L, 1L), listOf("a", 1L, 3L, 2L, 1L)),
            queries.selectChannelsOf("p", 1L, 0L).executeAsList().map { listOf(it.key, it.has_catchup, it.catchup_days, it.guide_offset_minutes, it.source_offset_minutes) },
        )

        // Their groups hidden, they are in the list where the user put them alone.
        driver.execute(null, "UPDATE effective_channel SET country_position = -1", 0)
        assertEquals(listOf(2, 1, 3), listOf(coming("deb*", 99L).size, onAir("deb*", 99L).size, past("debat*", 450L).size))
        assertEquals(listOf("b", "a"), queries.selectChannelsOf("p", 1L, 0L).executeAsList().map { it.key })
        driver.execute(null, "UPDATE effective_channel SET country_position = 0", 0)

        // a by itself, b by its group.
        driver.execute(null, "INSERT INTO provider_group (source_id, key, name, sort_order, adult_found) VALUES ('s', 'adult', 'Adult', 0, 1)", 0)
        driver.execute(null, "UPDATE channel SET adult_found = key = 'a', group_key = CASE key WHEN 'b' THEN 'adult' END", 0)
        assertEquals(listOf(0, 2), listOf(0L, 1L).map { coming("deb*", 99L, adults = it).size })
        assertEquals(listOf(0, 1), listOf(0L, 1L).map { onAir("deb*", 99L, adults = it).size })
        assertEquals(listOf(0, 3), listOf(0L, 1L).map { past("debat*", 450L, adults = it).size })
        assertEquals(listOf(0, 2), listOf(0L, 1L).map { queries.selectChannelsOf("p", 1L, it).executeAsList().size })
        driver.execute(null, "UPDATE channel SET adult_found = 0, group_key = NULL", 0)

        queries.deleteOver(1L, 100L, 50L, 10L)
        assertEquals(listOf(4L, 2L), past("debat*", 450L))
        queries.deleteFirstByChannel(1L, 2L)
        assertEquals(listOf(4L), past("debat*", 450L))
        assertEquals(2L, rowsIn("programme_fts"))
        val plan = driver.executeQuery(
            identifier = null,
            sql = "EXPLAIN QUERY PLAN DELETE FROM programme_fts WHERE docid IN (SELECT id FROM programme WHERE epg_channel_id = 1 ORDER BY start LIMIT 5)",
            mapper = { cursor -> QueryResult.Value(buildList { while (cursor.next().value) add(cursor.getString(3).orEmpty()) }) },
            parameters = 0,
        ).value
        assertTrue("each row by its docid: $plan", plan.any { "programme_fts VIRTUAL TABLE INDEX 1:" in it })
    }

    @Test
    fun epgMatchQueries() {
        listOf(
            "INSERT INTO provider_group (source_id, key, name, sort_order) VALUES ('source-1', 'fr', 'FR', 0)",
            "INSERT INTO channel (source_id, key, name, provider_stream_id, tvg_id, group_key, sort_order, removed_at) VALUES " +
                "('source-1', 'a', 'Last', '1', 'One.fr', 'fr', 2, NULL), ('source-1', 'b', 'First', '2', NULL, NULL, 0, NULL), " +
                "('source-1', 'c', 'Matched', '3', NULL, NULL, 1, NULL), ('source-1', 'd', 'Gone', '4', NULL, NULL, 3, 9), " +
                "('source-2', 'a', 'Elsewhere', '1', NULL, NULL, 0, NULL)",
            "INSERT INTO epg_channel (id, epg_source_id, xmltv_id, display_names) VALUES (1, 'guide-1', 'one', 'One'), (2, 'guide-2', 'two', 'Two')",
        ).forEach { driver.execute(null, it, 0) }
        db.epgSourceQueries.insert("guide-2", null, byteArrayOf(1), 0L, 5L, 1L, 1L, null)
        db.epgSourceQueries.insert("guide-1", null, byteArrayOf(1), 0L, 5L, 2L, 1L, null)

        val queries = db.epgMatchQueries
        assertEquals(0, queries.selectUnmatched("source-1").executeAsList().size)
        db.sourceEpgQueries.replace("source-1", "guide-1", GuideOrigin.MANUAL)
        db.sourceEpgQueries.replace("source-1", "guide-2", GuideOrigin.MANUAL)
        assertEquals(listOf("two", "one"), db.epgChannelQueries.selectBySource("source-1").executeAsList().map { it.xmltv_id })
        assertEquals(
            mapOf("a" to ("One.fr" to "FR"), "b" to (null to null), "c" to (null to null)),
            queries.selectHints("source-1").executeAsList().associate { it.key to (it.tvg_id to it.group_name) },
        )

        queries.insert("source-1", "c", "guide-1", "one", GuideMatchMethod.NAME, 95L)
        queries.insert("source-2", "a", "guide-1", "one", GuideMatchMethod.TVG_ID, 100L)
        assertEquals(listOf("b", "a"), queries.selectUnmatched("source-1").executeAsList().map { it.key })
        queries.insert("source-1", "d", "guide-1", "one", GuideMatchMethod.NAME, 95L)
        val shown = queries.selectShown("source-1").executeAsOne()
        assertEquals(listOf<Any?>("guide-1", "one", 0L, null), listOf(shown.epg_source_id, shown.xmltv_id, shown.has_catchup, shown.catchup_days))
        driver.execute(null, "DELETE FROM epg_match WHERE channel_key = 'd'", 0)
        val match = queries.selectBySource("source-1").executeAsOne()
        assertEquals(GuideMatchMethod.NAME to 95L, match.method to match.score)
        db.sourceQueries.insert("source-1", SourceType.M3U, "Example", "example.invalid", "http", "", null, 1L, 1L)
        val users = queries.selectShownOf("guide-1").executeAsOne()
        assertEquals(listOf<Any?>("one", 0L, null, 0L), listOf(users.xmltv_id, users.has_catchup, users.catchup_days, users.offset_minutes))
        val guide = queries.selectGuideOf("source-1", "c").executeAsOne()
        assertEquals(listOf(1L, 0L, 0L), listOf(guide.id, guide.guide_offset_minutes, guide.source_offset_minutes))
        assertNull(queries.selectGuideOf("source-1", "b").executeAsOneOrNull())
        // When the guide has nothing left for the channel, the last programme without an end lasting a hundred.
        db.programmeQueries.insert(1L, 1L, 10L, 20L, null, null)
        db.programmeQueries.insert(2L, 1L, 20L, null, null, null)
        assertEquals(listOf(120L), db.programmeQueries.selectEnds(longest = 100L, guide_id = "guide-1").executeAsList())

        // What the user chose, and what was found under it.
        assertNull(queries.selectCarried("source-1", "guide-2", "one").executeAsOneOrNull())
        assertEquals(2L, queries.selectCarried("source-1", "guide-2", "two").executeAsOne())
        assertEquals(0L, queries.selectReplay("source-1", "c").executeAsOne().has_catchup)
        assertNull(queries.selectReplay("source-1", "d").executeAsOneOrNull())
        queries.replaceChosen("source-1", "c", "guide-2", "two", GuideMatchMethod.MANUAL, "guide-1", "one", GuideMatchMethod.NAME, 95L)
        val chosen = queries.selectOne("source-1", "c").executeAsOne()
        assertEquals(listOf("two", GuideMatchMethod.MANUAL, 100L), listOf(chosen.xmltv_id, chosen.method, chosen.score))
        assertEquals(listOf("one", GuideMatchMethod.NAME, 95L), listOf(chosen.found_xmltv_id, chosen.found_method, chosen.found_score))
        assertEquals(listOf(listOf("source-1", "c", "Two")), queries.selectChosen().executeAsList().map { listOf(it.source_id, it.channel_key, it.display_names) })
        assertEquals(emptyList<Any>(), queries.selectOfAdults().executeAsList())
        assertEquals(listOf("guide-2" to "two", "guide-1" to "one"), queries.selectShown("source-1").executeAsList().map { it.epg_source_id to it.xmltv_id })
        assertEquals(listOf("two"), queries.selectShownOf("guide-2").executeAsList().map { it.xmltv_id })
        assertEquals(listOf("one"), queries.selectShownOf("guide-1").executeAsList().map { it.xmltv_id })
        assertEquals(listOf(1, 0), listOf("one", "two").map { queries.selectShownAs("guide-1", it).executeAsList().size })
        queries.deleteOne("source-1", "c")
        assertNull(queries.selectOne("source-1", "c").executeAsOneOrNull())
        queries.insert("source-1", "c", "guide-1", "one", GuideMatchMethod.NAME, 95L)

        queries.deleteByLink("source-1", "guide-2")
        assertEquals(2L, rowsIn("epg_match"))
        queries.deleteByLink("source-1", "guide-1")
        assertEquals(listOf("source-2"), queries.selectBySource("source-2").executeAsList().map { it.source_id })
        assertEquals(1L, rowsIn("epg_match"))
        queries.deleteBySource("source-1")
        assertEquals(1L, rowsIn("epg_match"))
        queries.deleteBySource("source-2")
        queries.insert("source-1", "c", "guide-1", "one", GuideMatchMethod.NAME, 95L)
        queries.deleteByGuide("guide-1")
        assertEquals(0L, rowsIn("epg_match"))

        // The staged list gives a new identifier to the first, a new name to the second, and the third as it was.
        driver.execute(
            null,
            "INSERT INTO channel_import (source_id, key, name, provider_stream_id, tvg_id, sort_order, fingerprint) VALUES " +
                "('source-1', 'a', 'Last', '1', 'Other.fr', 2, 'x'), ('source-1', 'b', 'Else', '2', NULL, 0, 'x'), ('source-1', 'c', 'Matched', '3', NULL, 1, 'x')",
            0,
        )
        queries.insert("source-1", "a", "guide-1", "one", GuideMatchMethod.TVG_ID, 100L)
        queries.insert("source-1", "b", "guide-1", "one", GuideMatchMethod.NAME, 95L)
        queries.insert("source-1", "c", "guide-1", "one", GuideMatchMethod.NAME, 95L)
        assertEquals(2L, queries.deleteFoundOtherwise("source-1").value)
        assertEquals(listOf("c"), queries.selectBySource("source-1").executeAsList().map { it.channel_key })
        queries.replaceChosen("source-1", "b", "guide-2", "two", GuideMatchMethod.MANUAL, null, null, null, null)
        assertEquals("what the user chose stays", 0L, queries.deleteFoundOtherwise("source-1").value)
    }

    /** The planner of SQLite 3.9 itself, which no local test has: a window of the guide goes through the unique keys. */
    @Test
    fun aWindowOfTheGuideIsReadThroughTheUniqueKeys() {
        val plan = driver.executeQuery(
            identifier = null,
            sql = "EXPLAIN QUERY PLAN SELECT programme.start, programme_text.title FROM epg_channel " +
                "JOIN programme ON programme.epg_channel_id = epg_channel.id " +
                "LEFT JOIN programme_text ON programme_text.programme_id = programme.id AND programme_text.lang = 'fr' " +
                "WHERE epg_channel.epg_source_id = 'guide-1' AND epg_channel.xmltv_id = 'one' " +
                "AND programme.start < 1500 AND programme.stop > 1200 ORDER BY programme.start",
            mapper = { cursor -> QueryResult.Value(buildList { while (cursor.next().value) add(cursor.getString(3).orEmpty()) }) },
            parameters = 0,
        ).value
        val steps = plan.joinToString("\n")
        listOf("(epg_source_id=? AND xmltv_id=?)", "(epg_channel_id=? AND start<?)", "(programme_id=? AND lang=?)")
            .forEach { key -> assertTrue(steps, key in steps) }
        assertTrue(steps, "SCAN" !in steps && "TEMP B-TREE" !in steps)
    }

    private fun rowsIn(table: String): Long = driver.executeQuery(
        identifier = null,
        sql = "SELECT count(*) FROM $table",
        mapper = { cursor ->
            cursor.next()
            QueryResult.Value(cursor.getLong(0)!!)
        },
        parameters = 0,
    ).value

    @Test
    fun everyGeneratedQueryIsExercised() {
        val generated = QorvelDatabase::class.java.methods
            .filter { it.name.startsWith("get") && it.returnType.simpleName.endsWith("Queries") }
            .associate { getter ->
                val queries = getter.returnType
                queries.simpleName to queries.declaredMethods
                    .filter { Modifier.isPublic(it.modifiers) && !it.isSynthetic }
                    .map { it.name }
                    .toSet()
            }
        assertEquals(EXERCISED, generated)
    }

    private companion object {
        const val DB_NAME = "queries-instrumented.db"

        /** Every query the tests above run, by generated class. */
        val EXERCISED: Map<String, Set<String>> = mapOf(
            "ChannelAppearedQueries" to setOf("insertStaged", "selectToCompare", "deleteBefore", "deleteBySource"),
            "ChannelImportQueries" to setOf("replace", "replaceKept", "countBySource", "deleteBySource", "deleteAll"),
            "ChannelQueries" to setOf(
                "selectFingerprints",
                "forgetFingerprints",
                "insertImported",
                "markGone",
                "markBack",
                "deleteGone",
                "updateRanks",
                "countKnown",
                "countListed",
                "selectIsFormer",
                "selectWhereGroupGoes",
                "selectCountOfGroup",
                "selectGroupKeys",
                "selectAnyKey",
                "selectGone",
                "selectLogos",
                "selectEncrypted",
                "selectListedStreamCiphers",
                "selectStreamCiphers",
                "selectOrigins",
                "selectByGroup",
                "selectNames",
                "selectToList",
                "selectOrder",
                "selectAnyAdult",
                "selectOrders",
                "selectLogo",
                "selectLastKnown",
                "selectLastKnownAmong",
                "selectGoneFacts",
                "selectByVariantNames",
                "selectVariantFacts",
                "selectByKey",
                "selectByKeys",
                "selectAnyStreamCipher",
                "selectToClassify",
                "selectToClassifyByKey",
                "selectThemes",
                "selectInSections",
                "selectToReplay",
                "updateRemovedAt",
                "updatePlace",
                "updateTheme",
                "selectExported",
                "selectIndexed",
                "updateFound",
                "deleteBySource",
            ),
            "ClassificationDueQueries" to setOf("ask", "askAll", "selectNext", "selectBySource", "advance", "deleteBySource"),
            "DeviceSettingQueries" to setOf("selectByKey", "selectBetween", "countBetween", "replace", "deleteByKey", "deleteBetween", "count"),
            "EffectiveListQueries" to setOf(
                "open",
                "selectList",
                "selectLists",
                "selectOutdated",
                "selectOutdatedOfSources",
                "outdate",
                "outdateOfSource",
                "outdateOverlay",
                "outdateOverlayOfSource",
                "outdateOverlaysOfSources",
                "putInPlace",
                "withdraw",
                "selectHasSource",
                "deleteByProfile",
                "deleteBySource",
                "deleteOtherKind",
                "insertGroup",
                "insertChannel",
                "insertMember",
                "insertVariant",
                "selectGroups",
                "selectChannels",
                "selectChannelsAmong",
                "selectShowsGroup",
                "selectMembers",
                "selectListed",
                "selectVariants",
                "selectMatchedQualities",
                "selectVariantsAmong",
                "selectLine",
                "selectHasAdultQuality",
                "selectLines",
                "selectLeaders",
                "selectListIds",
                "deleteSomeChannels",
                "deleteMembers",
                "deleteSomeVariants",
                "deleteGroups",
                "selectGroupRows",
                "selectChannelRows",
                "selectMemberRows",
                "selectVariantRows",
                "deleteGroup",
                "deleteChannel",
                "deleteMembersOf",
                "deleteLine",
            ),
            "EpgChannelQueries" to setOf(
                "selectBySource",
                "selectBySourceWithStaged",
                "insert",
                "selectIds",
                "selectWithOver",
                "changeOwner",
                "selectOrphans",
                "deleteOrphans",
            ),
            "EpgMatchQueries" to setOf(
                "deleteFoundOtherwise",
                "replaceChosen",
                "selectChosen",
                "selectOfAdults",
                "selectShownAs",
                "selectOne",
                "deleteOne",
                "selectCarried",
                "selectReplay",
                "insert",
                "selectBySource",
                "selectHints",
                "selectGuideOf",
                "selectShown",
                "selectShownOf",
                "selectUnmatched",
                "deleteBySource",
                "deleteByGuide",
                "deleteByLink",
            ),
            "EpgSourceQueries" to setOf(
                "insert",
                "selectById",
                "selectAll",
                "selectAbandoned",
                "selectPlans",
                "updateRefreshed",
                "updateValidators",
                "forgetValidatorsOf",
                "forgetAllValidators",
                "updateFailed",
                "expire",
                "expireNow",
                "updateSettings",
                "replaceAddress",
                "updateAnnouncedBy",
                "deleteById",
            ),
            "GroupTurnoverQueries" to setOf("replace", "selectBySource", "deleteOne", "deleteBefore", "deleteBySource"),
            "RenameProposalQueries" to setOf("insert", "selectAll", "selectOne", "selectIsAdultChannel", "selectIsAdultGroup", "deleteOne", "deleteBefore", "deleteBySource"),
            "EntrySeenQueries" to setOf("insert", "selectHash", "selectAllCounters", "deleteAll"),
            "CountersCoveredQueries" to setOf("selectAll", "replace", "deleteAll"),
            "SnapshotReadQueries" to setOf("selectOne", "replace", "insertNone", "count", "markPartial", "forgetHeader", "deleteAll"),
            "SyncCursorQueries" to setOf("selectPosition", "replace", "forget", "selectUpdatedAt", "touch", "deleteAll"),
            "KeyringQueries" to setOf("insert", "selectVersion", "selectAll", "deleteAfter", "selectLatest", "deleteAll"),
            "OutboxQueries" to setOf(
                "note",
                "noteOverlayFields",
                "noteOverlaySets",
                "noteMissing",
                "selectWaiting",
                "selectUndated",
                "markDated",
                "noteDated",
                "selectWaitingOf",
                "selectWaitingItem",
                "selectLastWaiting",
                "selectWaitingMentioning",
                "countAmong",
                "deleteAmong",
                "insertSealed",
                "selectSealed",
                "selectSealedAfter",
                "updateSealed",
                "deleteSealed",
            ),
            "VaultQueries" to setOf("updateRecovery", "insert", "selectOne", "updateLastCounter", "deleteAll"),
            "MovieQueries" to setOf(
                "selectCategoryName",
                "insertStaged",
                "countStaged",
                "countBySource",
                "deleteStagedBySource",
                "deleteAllStaged",
                "promoteStaged",
                "deleteBySource",
                "insertCategory",
                "deleteCategoriesBySource",
                "selectCategories",
                "selectByCategory",
                "selectByNameDown",
                "selectByAdded",
                "selectByYear",
                "selectByYearDown",
                "selectByRating",
                "selectByRank",
                "selectNames",
                "selectByKey",
                "selectAmong",
                "selectPoster",
                "selectKeys",
                "replace",
                "deleteOne",
            ),
            "MovieSeenQueries" to setOf("write", "selectBySource", "selectOne", "selectByProfile", "deleteOne", "deleteBySource", "deleteByProfile"),
            "MovieResumeQueries" to setOf("write", "selectOne", "selectLatest", "selectBegun", "deleteOne", "deleteBySource", "deleteByProfile"),
            "SeriesQueries" to setOf(
                "selectCategoryName",
                "insertStaged",
                "countStaged",
                "countBySource",
                "deleteStagedBySource",
                "deleteAllStaged",
                "promoteStaged",
                "deleteBySource",
                "insertCategory",
                "deleteCategoriesBySource",
                "selectCategories",
                "selectByCategory",
                "selectByNameDown",
                "selectByAdded",
                "selectByYear",
                "selectByYearDown",
                "selectByRating",
                "selectByRank",
                "selectNames",
                "selectByKey",
                "selectAmong",
                "selectPoster",
                "selectKeys",
                "replace",
                "deleteOne",
            ),
            "EpisodeQueries" to setOf(
                "insert",
                "selectBySeries",
                "selectByKey",
                "selectImage",
                "deleteBySeries",
                "deleteBySource",
                "deleteLeft",
                "noteRead",
                "selectRead",
                "forgetReads",
                "forgetReadsLeft",
            ),
            "EpisodeResumeQueries" to setOf("write", "selectOne", "selectBySeries", "selectByProfile", "deleteOne", "deleteBySource", "deleteByProfile"),
            "EpisodeSeenQueries" to setOf("write", "selectBySeries", "selectDates", "selectOne", "selectByProfile", "deleteOne", "deleteBySource", "deleteByProfile"),
            "EpisodeSummaryQueries" to setOf("write", "selectOne", "deleteBySeries", "deleteBySource", "deleteLeft"),
            "SeriesSummaryQueries" to setOf("write", "selectOne", "deleteOne", "deleteBySource", "deleteLeft"),
            "WatchedTitleQueries" to setOf("selectMovies", "selectEpisodes"),
            "SeriesWatchedQueries" to setOf("write", "selectLast", "selectOne", "selectBegun", "selectByProfile", "deleteOne", "deleteBySource", "deleteByProfile"),
            "HistoryQueries" to setOf("replace", "deleteOne", "insertMissing", "addWatched", "selectLatest", "selectRow", "selectProfilesOf", "addWatchedOf", "moveToChannel", "deleteByChannel", "deleteBySource", "deleteByProfile"),
            "ReminderQueries" to setOf("insert", "selectByProfile", "deleteOne", "deleteBySource", "deleteByProfile"),
            "OverlayFieldQueries" to setOf(
                "selectBytes",
                "selectBytesBetween",
                "selectAll",
                "selectByRecord",
                "selectField",
                "selectFieldAmong",
                "replace",
                "selectBetween",
                "selectNext",
                "selectMentioning",
                "selectGivenMentioning",
                "selectTexts",
                "sealText",
                "updateClock",
                "selectAfter",
                "selectLatestTime",
                "selectLatestUntil",
                "selectSealed",
                "deleteField",
            ),
            "OverlaySetQueries" to setOf(
                "selectBytes",
                "selectAll",
                "selectByRecord",
                "selectElements",
                "selectAdditions",
                "selectAdditionsBetween",
                "selectEntry",
                "selectByElement",
                "replace",
                "removeStanding",
                "selectMentioning",
                "selectStandingMentioning",
                "deleteElement",
                "deleteOldTombstones",
                "selectAfter",
                "selectLatestTag",
                "selectLatestTagUntil",
                "selectLatestRemoval",
                "updateTag",
                "bringRemovalsBack",
            ),
            "ProfileQueries" to setOf("deleteById", "insert", "insertChild", "insertIfEmpty", "rename", "selectAll", "selectById", "selectIsChild", "selectPin", "receive", "setColors", "setPin", "setPinTries", "setRatingCap", "setTrackLanguages", "setUiLanguage"),
            "ProgrammeFtsQueries" to setOf(
                "insert",
                "insertLines",
                "selectStepEnd",
                "selectMissing",
                "deleteFirstByChannel",
                "deleteOver",
                "selectOnAir",
                "selectComing",
                "selectPast",
                "selectChannelsOf",
            ),
            "ProgrammeQueries" to setOf(
                "selectEnds",
                "selectLastId",
                "insert",
                "insertFive",
                "selectIdsAfter",
                "insertText",
                "insertFiveTexts",
                "selectCategories",
                "selectTextHeads",
                "selectLastStart",
                "selectAnyByChannel",
                "selectFrom",
                "selectAround",
                "selectWindow",
                "selectNextStart",
                "selectTexts",
                "deleteFirstTextsByChannel",
                "deleteFirstByChannel",
                "deleteOverTexts",
                "deleteOver",
            ),
            "ProviderGroupQueries" to setOf("selectAdults", "selectIndexed", "updateAdultFound", "replace", "selectBySource", "deleteBySource"),
            "SourceEpgQueries" to setOf("replace", "selectAll", "selectBySource", "selectByGuide", "selectUnmatched", "delete", "deleteBySource", "deleteByGuide"),
            "SourceGuideQueries" to setOf("insert", "selectBySource", "deleteBySource"),
            "SourceQueries" to setOf(
                "insert",
                "selectById",
                "selectAll",
                "update",
                "updateOffset",
                "updateRefreshInterval",
                "updateMaxConnections",
                "updateAccount",
                "updateExpired",
                "updateRefreshedAt",
                "updateMatched",
                "updateCheckedAt",
                "updateValidators",
                "updateOutcome",
                "forgetAllValidators",
                "forgetLastFetch",
                "countSources",
                "deleteById",
                "replaceSecret",
                "selectSecret",
                "selectSecretUpdatedAt",
                "selectAllSecrets",
                "deleteSecret",
            ),
        )
    }
}
