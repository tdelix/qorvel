package io.github.zimbrel.qorvel.core.sync

import app.cash.sqldelight.db.SqlDriver
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlaySetEntry
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.settings.SettingRegistry
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What a device keeps for the others without using it: their settings, and what a later version writes. Fictive values only. */
class DeviceRecordTest {
    private val drivers = mutableListOf<SqlDriver>()
    private val clock = SettableClock()
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private lateinit var tv: JournalBench

    @AfterTest
    fun closeDrivers() = drivers.forEach { it.close() }

    private fun test(body: suspend () -> Unit) = testScope.runTest {
        tv = JournalBench.launch(inMemoryDriver().also(drivers::add), clock, io)
        tv.makeVault()
        body()
    }

    private fun at(counter: Int = 0) = Hlc(clock.instant.toEpochMilliseconds(), counter, OTHER)

    private fun write(record: String, field: String, value: OverlayValue = OverlayValue.Text("x"), counter: Int = 0) = OverlayField(record, field, value, at(counter))

    private suspend fun hears(vararg fields: OverlayField, entries: List<OverlaySetEntry> = emptyList()) =
        assertEquals(true, tv.receiver.receive(ReceivedRecords(fields.toList(), entries)))

    /** What a snapshot or a backup would hold of [record]. */
    private suspend fun shared(record: String): Map<String, OverlayValue> =
        SharedStateReader(tv.database, tv.secrets, SettingRegistry.ALL, io).read {}.first.fields.filter { it.recordId == record }.associate { it.field to it.value }

    /** A device that is behind would otherwise take it from everybody with its next snapshot. */
    @Test
    fun aSettingThisVersionDoesNotKnowIsKeptForTheOthers() = test {
        hears(write("setting/P/later", "value"), write("setting/P/accent", "later"), write("setting/render_level", "value"), write("setting/device_id", "value"))

        assertEquals(mapOf("value" to OverlayValue.Text("x")), shared("setting/P/later"))
        assertEquals(mapOf("later" to OverlayValue.Text("x")), shared("setting/P/accent"))
        assertEquals(emptyMap(), shared("setting/render_level") + shared("setting/device_id"))
        assertEquals(listOf("0"), tv.texts("SELECT count(*) || '' FROM overlay_field WHERE record_id IN ('setting/render_level', 'setting/device_id')"))
    }

    @Test
    fun theSettingsOfADeviceAreKeptAndChangeNothingOfThisOne() = test {
        val before = tv.texts("SELECT key || '=' || value FROM device_setting WHERE key NOT LIKE 'hlc%' ORDER BY key")
        val kept = mapOf("set/idle_stop_hours" to OverlayValue.Integer(0), "own/profile/P/accent" to OverlayValue.Text("#102030"), "about/later" to OverlayValue.Text("x"))
        val forged = listOf("set/device_id", "set/vault_data_key", "own/profile/P/name", "own/profile/P/is_child", "own/profile/P/pin_hash", "own/profile/P/rating_cap")
        // Even of this very device: nothing is taken from there yet.
        for (record in listOf("device/$OTHER", "device/$DEVICE")) {
            hears(*(kept.map { (field, value) -> write(record, field, value) } + forged.map { write(record, it) }).toTypedArray())
            assertEquals(kept, shared(record))
        }
        assertEquals(before, tv.texts("SELECT key || '=' || value FROM device_setting WHERE key NOT LIKE 'hlc%' ORDER BY key"))
        assertEquals(listOf("0"), tv.texts("SELECT count(*) || '' FROM overlay_field WHERE field IN (${forged.joinToString { "'$it'" }})"))
    }

    /** What names a deleted profile, or a channel of a deleted source, goes from the settings of every device, whichever came first. */
    @Test
    fun aDeletedProfileOrSourceLeavesTheSettingsOfTheDevices() = test {
        val record = "device/$OTHER"
        val gone = listOf("own/profile/P/accent", "own/layout/P/ranking", "set/engine.channel/S/one", "ack/set/engine.channel/S/one", "ack/own/layout/P/ranking")
        val stays = listOf("own/profile/Q/accent", "set/engine.channel/T/one", "set/start_screen")
        val marks = listOf("deleted_profiles" to "P", "deleted_sources" to "S").map { (set, id) -> OverlaySetEntry(set, id, at(), removedAtMillis = null) }

        hears(*(gone + stays).map { write(record, it) }.toTypedArray())
        assertEquals((gone + stays).toSet(), shared(record).keys)
        hears(entries = marks)
        assertEquals(stays.toSet(), shared(record).keys)
        hears(*gone.map { write(record, it, counter = 5) }.toTypedArray())
        assertEquals(stays.toSet(), shared(record).keys)
    }

    @Test
    fun aProfileDeletedHereLeavesTheSettingsOfTheDevices() = test {
        tv.profiles.ensureDefault()
        val gone = tv.profiles.create("Gone")!!
        hears(write("device/$OTHER", "own/profile/$gone/accent"), write("device/$OTHER", "set/start_screen"))
        tv.profiles.delete(gone)
        assertEquals(setOf("set/start_screen"), shared("device/$OTHER").keys)
    }

    /** A later version may put an account anywhere: it says so by the name of the field. */
    @Test
    fun aSecretOfARecordOfAnyTypeIsNeverKeptInClear() = test {
        hears(write("later/x", "secret/token", OverlayValue.Text("fictive-token")), write("later/x", "name"))

        assertEquals(emptyList(), tv.texts("SELECT value_text FROM overlay_field WHERE field = 'secret/token' AND value_text IS NOT NULL"))
        assertEquals(listOf("secret/token"), tv.texts("SELECT field FROM overlay_field WHERE value_cipher IS NOT NULL AND record_id = 'later/x'"))
        // The others are to have it all the same.
        assertEquals(OverlayValue.Text("fictive-token"), shared("later/x")["secret/token"])
    }

    /** One of a type that a later version brought: kept for the devices that know it, and opened by none that does not. */
    @Test
    fun aSourceOfAnUnknownTypeIsKeptWithoutBeingOpened() = test {
        val access = OverlayValue.Text("LATER/https/example.invalid/%2Fpath/fictive-user/fictive-pass")
        val record = "source/later-source"
        val known = tv.secrets.knownValues()
        hears(
            write(record, "name", OverlayValue.Text("Fictive")), write(record, "created_at", OverlayValue.Integer(5)), write(record, "access", access),
            write(record, "secret/token", OverlayValue.Text("fictive-token")),
        )

        assertNull(tv.rows.get("later-source"))
        assertEquals(known, tv.secrets.knownValues())
        assertTrue(tv.texts("SELECT quote(value_text) || quote(value_cipher) FROM overlay_field").none { "fictive-" in it })
        assertEquals(access to OverlayValue.Text("fictive-token"), shared(record).let { it["access"] to it["secret/token"] })
    }

    private companion object {
        const val OTHER = "11111111-2222-4333-8444-555555555555"
    }
}
