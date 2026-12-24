package io.github.zimbrel.qorvel.core.overlay

import app.cash.sqldelight.db.QueryResult
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.RecordingDriver
import io.github.zimbrel.qorvel.core.db.SourceStore
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import kotlinx.coroutines.CoroutineDispatcher
import kotlin.test.assertIs
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/** A device with its own database and every store of the overlay on one clock, which the tests set. */
internal class OverlayTestDevice(id: String, io: CoroutineDispatcher) : AutoCloseable {
    var now: Instant = FIXED_INSTANT
    val driver = RecordingDriver(inMemoryDriver())
    private val database = createDatabase(driver)
    private val wall = object : Clock {
        override fun now() = this@OverlayTestDevice.now
    }
    private val clock = HybridLogicalClock(id, wall, BUILD, DeviceSettingHlcStore(DeviceSettingStore(database, wall), io))
    private val vault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io)
    val fields = OverlayStore(database, vault, clock, io)
    val sets = OverlaySetStore(database, clock, io)
    val editor = OverlayEditor(database, vault, clock, io)
    val sources = SourceStore(database, wall)

    /** The profile of a child, its PIN being none that could be typed. */
    fun insertChild(id: String) = database.profileQueries.insertChild(id, id, ByteArray(32), ByteArray(16), 1L, 1L)

    private val fieldRows get() = database.overlayFieldQueries.selectMentioning("").executeAsList()
    private val setRows get() = database.overlaySetQueries.selectMentioning("").executeAsList()

    /** Every field, as another device receives it. */
    suspend fun allFields(): Set<OverlayField> = fieldRows.map { it.record_id }.distinct().flatMap { fields.read(it).values }.toSet()

    /** Every addition, tombstones included, as another device receives them. */
    fun allEntries(): Set<OverlaySetEntry> = setRows.flatMap { (recordId, element) ->
        rawTags(recordId, element).map { tag ->
            val row = database.overlaySetQueries.selectEntry(recordId, element, tag).executeAsOne()
            OverlaySetEntry(recordId, element, checkNotNull(Hlc.decode(tag)), row.removed_at)
        }
    }.toSet()

    private fun rawTags(recordId: String, element: String): List<String> = driver.executeQuery(
        null,
        "SELECT tag FROM overlay_set WHERE record_id = ? AND element = ?",
        { cursor ->
            QueryResult.Value(buildList { while (cursor.next().value) add(cursor.getString(0)!!) })
        },
        2,
    ) {
        bindString(0, recordId)
        bindString(1, element)
    }.value

    suspend fun receive(fields: Collection<OverlayField>, entries: Collection<OverlaySetEntry>) {
        if (fields.isNotEmpty()) this.fields.merge(fields).issued()
        if (entries.isNotEmpty()) sets.merge(entries).issued()
    }

    /** Makes every write of [table] in [event] (`INSERT`, `DELETE`…) fail where [condition] holds. */
    fun failOn(event: String, table: String, condition: String = "1") {
        driver.execute(null, "CREATE TRIGGER fail_here BEFORE $event ON $table WHEN $condition BEGIN SELECT RAISE(ABORT, 'fictive'); END", 0)
    }

    override fun close() = driver.close()

    companion object {
        val BUILD = FIXED_INSTANT - 1.days
    }
}

internal fun HlcResult?.issued(): Hlc = assertIs<HlcResult.Issued>(this).hlc
