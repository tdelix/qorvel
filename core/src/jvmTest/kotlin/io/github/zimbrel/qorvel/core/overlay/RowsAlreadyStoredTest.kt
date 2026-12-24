package io.github.zimbrel.qorvel.core.overlay

import app.cash.sqldelight.db.QueryResult
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** Rows as the devices of the users hold them, put there as SQL texts: they are read, merged and written on in the same form. */
class RowsAlreadyStoredTest {

    @Test
    fun theyAreReadAndWrittenOnInTheSameForm() = runTest {
        OverlayTestDevice("device-a", StandardTestDispatcher(testScheduler)).use { device ->
            ROWS.forEach { device.driver.execute(null, it, 0) }

            assertEquals(setOf("channel/S/one"), device.sets.read(FAVOURITES))
            val positions = device.fields.read(ORDER)
            assertEquals(OverlayField(ORDER, "channel/S/one", OverlayValue.Text("VG"), Hlc(1_797_069_599_000, 3, "device-b")), positions["channel/S/one"])
            assertEquals(OverlayValue.Cleared, positions["channel/S/two"]?.value)

            // What the device already holds, received again, changes no row.
            val before = device.setRows() + device.fieldRows()
            device.receive(device.allFields(), device.allEntries())
            assertEquals(before, device.setRows() + device.fieldRows())

            // The last clock value is ahead of the device: the next writes go on from it, merging having taken one or two.
            val removal = device.sets.remove(FAVOURITES, listOf("channel/S/one")).issued()
            assertEquals(LAST_TIME, removal.physicalMillis)
            val added = device.sets.add(FAVOURITES, listOf("channel/S/one")).issued()
            assertEquals(
                setOf(
                    "$FAVOURITES|channel/S/one|001797069599000:0000000001:device-b|$LAST_TIME",
                    "$FAVOURITES|channel/S/one|00$LAST_TIME:${added.counter.toString().padStart(10, '0')}:device-a|null",
                    "$FAVOURITES|channel/S/two|001797069599000:0000000002:device-b|1797069599500",
                ),
                device.setRows(),
            )

            val moved = device.fields.write(ORDER, mapOf("channel/S/one" to OverlayValue.Text("VO"))).issued()
            assertEquals(
                setOf(
                    "$ORDER|channel/S/one|VO|null|$LAST_TIME|${moved.counter}|device-a",
                    "$ORDER|channel/S/two|null|null|1797069599000|4|device-b",
                ),
                device.fieldRows(),
            )
            assertEquals(
                setOf("00$LAST_TIME:${moved.counter.toString().padStart(10, '0')}:device-a"),
                device.rows("SELECT value FROM device_setting WHERE key = 'hlc_last'", columns = 1),
            )
        }
    }

    private fun OverlayTestDevice.setRows() = rows("SELECT record_id, element, tag, removed_at FROM overlay_set", columns = 4)

    private fun OverlayTestDevice.fieldRows() =
        rows("SELECT record_id, field, value_text, value_integer, hlc_time, hlc_counter, device_id FROM overlay_field", columns = 7)

    /** Each row as SQLite writes it in text, its [columns] separated by a bar. */
    private fun OverlayTestDevice.rows(query: String, columns: Int): Set<String> = driver.executeQuery(
        null,
        query,
        { cursor -> QueryResult.Value(buildSet { while (cursor.next().value) add((0 until columns).joinToString("|") { "${cursor.getString(it)}" }) }) },
        0,
    ).value

    private companion object {
        const val FAVOURITES = "favorites/P"
        const val ORDER = "order/P/favorites"

        /** One second later than the clock of the device. */
        const val LAST_TIME = 1_797_069_601_000L

        val ROWS = listOf(
            "INSERT INTO device_setting (key, value, updated_at) VALUES ('hlc_last', '001797069601000:0000000007:device-a', 1797069600000)",
            "INSERT INTO overlay_set VALUES ('favorites/P', 'channel/S/one', '001797069599000:0000000001:device-b', NULL)",
            "INSERT INTO overlay_set VALUES ('favorites/P', 'channel/S/two', '001797069599000:0000000002:device-b', 1797069599500)",
            "INSERT INTO overlay_field (record_id, field, value_text, hlc_time, hlc_counter, device_id) " +
                "VALUES ('order/P/favorites', 'channel/S/one', 'VG', 1797069599000, 3, 'device-b')",
            "INSERT INTO overlay_field (record_id, field, hlc_time, hlc_counter, device_id) " +
                "VALUES ('order/P/favorites', 'channel/S/two', 1797069599000, 4, 'device-b')",
        )
    }
}
