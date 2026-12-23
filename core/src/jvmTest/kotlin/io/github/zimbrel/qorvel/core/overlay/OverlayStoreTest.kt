package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.FixedClock
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.secret.SecretVault
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/** The fields of the overlay in a real database. */
class OverlayStoreTest {

    private val driver = inMemoryDriver()
    private val database = createDatabase(driver)
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private val vault: SecretVault = newVault()
    private val store = store()

    @AfterTest
    fun closeDriver() = driver.close()

    private fun test(body: suspend TestScope.() -> Unit) = testScope.runTest { body() }

    private fun newVault() = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io)

    private fun store(clock: Clock = FixedClock(FIXED_INSTANT), build: Instant = BUILD, vault: SecretVault = this.vault): OverlayStore {
        val settings = DeviceSettingStore(database, clock)
        return OverlayStore(database, vault, HybridLogicalClock(DEVICE, clock, build, DeviceSettingHlcStore(settings, io)), io)
    }

    private suspend fun OverlayStore.values(recordId: String) = read(recordId).mapValues { it.value.value }

    private fun received(value: String, hlc: Hlc, field: String = "name") = OverlayField(RECORD, field, OverlayValue.Text(value), hlc)

    private fun hlc(offset: Long, counter: Int = 0, device: String = DEVICE) = Hlc(NOW + offset, counter, device)

    private fun rowCount() = database.overlayFieldQueries.selectByRecord(RECORD).executeAsList().size

    @Test
    fun everyTypeOfValueReadsBackWithTheClockOfItsWrite() = test {
        val values = mapOf("name" to OverlayValue.Text("Une"), "hidden" to OverlayValue.Integer(1), "logo" to OverlayValue.Cleared)

        val hlc = assertIs<HlcResult.Issued>(store.write(RECORD, values)).hlc

        assertEquals(DEVICE, hlc.deviceId)
        assertEquals(values.mapValues { (field, value) -> OverlayField(RECORD, field, value, hlc) }, store.read(RECORD))
        assertEquals(emptyMap(), store.read("another record"))
    }

    @Test
    fun aWriteReplacesItsFieldsAndLeavesTheOthers() = test {
        store.write(RECORD, mapOf("name" to OverlayValue.Text("Une"), "country" to OverlayValue.Text("FR")))
        store.write(RECORD, mapOf("name" to OverlayValue.Text("Deux")))
        assertEquals(mapOf("name" to OverlayValue.Text("Deux"), "country" to OverlayValue.Text("FR")), store.values(RECORD))

        store.write(RECORD, mapOf("name" to OverlayValue.Cleared))
        assertEquals(mapOf("name" to OverlayValue.Cleared, "country" to OverlayValue.Text("FR")), store.values(RECORD))
    }

    @Test
    fun anOlderWriteNeverReplacesALaterOne() = test {
        store.merge(listOf(received("later", hlc(10))))
        store.merge(listOf(received("older", hlc(9, counter = 5))))
        assertEquals(OverlayValue.Text("later"), store.values(RECORD)["name"])

        store.merge(listOf(received("latest", hlc(10, counter = 1))))
        assertEquals(OverlayValue.Text("latest"), store.values(RECORD)["name"])
    }

    @Test
    fun theDeviceBreaksATieWhicheverComesFirst() = test {
        val a = hlc(0, device = "device-a")
        val b = hlc(0, device = "device-b")
        store.merge(listOf(received("a", a, "name"), received("b", b, "logo")))
        store.merge(listOf(received("b", b, "name"), received("a", a, "logo")))

        assertEquals(mapOf("name" to OverlayValue.Text("b"), "logo" to OverlayValue.Text("b")), store.values(RECORD))
    }

    @Test
    fun theSameWritesGiveTheSameRowsInAnyOrderAndHoweverBatched() = test {
        val random = Random(SEED)
        repeat(60) { round ->
            val fields = List(12) {
                OverlayField(
                    "$round",
                    "field-${random.nextInt(3)}",
                    OverlayValue.Text(random.nextInt(3).toString()),
                    hlc(random.nextLong(2), random.nextInt(2), "device-${random.nextInt(2)}"),
                )
            }
            store.merge(fields)
            val expected = store.read("$round")
            assertEquals(fields.map { it.field }.toSet(), expected.keys)

            // Other orders and cuts, some writes delivered twice.
            val replayed = (fields + fields.take(5)).shuffled(random).map { it.copy(recordId = "$round again") }
            replayed.chunked(1 + random.nextInt(5)).forEach { store.merge(it) }

            assertEquals(expected.mapValues { it.value.copy(recordId = "$round again") }, store.read("$round again"))
            store.merge(fields.shuffled(random))
            assertEquals(expected, store.read("$round"))
        }
    }

    /** The address of a logo may hold credentials: its row does not tell it, and nothing else changes. */
    @Test
    fun theLogosAreEncryptedAndMergeAsTheOthers() = test {
        val fields = listOf("logo", "delivered_logo")
        fields.forEach { field ->
            store.merge(listOf(received("http://b.invalid", hlc(0, device = "b"), field)))
            store.merge(listOf(received("http://z.invalid", hlc(0, device = "a"), field)))
            val row = database.overlayFieldQueries.selectField(RECORD, field).executeAsOne()
            assertNull(row.value_text)
            assertNotNull(row.value_cipher)
            assertEquals(received("http://b.invalid", hlc(0, device = "b"), field), store.read(RECORD)[field])

            store.merge(listOf(received("http://b.invalid", hlc(0, device = "b"), field)))
            val again = database.overlayFieldQueries.selectField(RECORD, field).executeAsOne()
            assertContentEquals(row.value_cipher, again.value_cipher, "the same write changes nothing")

            store.write(RECORD, mapOf(field to OverlayValue.Cleared))
            assertNull(database.overlayFieldQueries.selectField(RECORD, field).executeAsOne().value_cipher)
            assertEquals(OverlayValue.Cleared, store.values(RECORD)[field])
        }
    }

    /** Two devices with one identifier, one of them a copy: every device must decide alike, whatever its own key. */
    @Test
    fun theLogosOfOneClockValueAreDecidedByWhatTheySay() = test {
        val writes = listOf("http://a.invalid", "http://c.invalid", "http://b.invalid").map { received(it, hlc(0), "logo") }
        listOf(writes, writes.reversed(), writes.drop(1) + writes.first()).forEachIndexed { index, order ->
            val mine = order.map { it.copy(recordId = "$index") }
            mine.forEach { store.merge(listOf(it)) }
            assertEquals(OverlayValue.Text("http://c.invalid"), store.values("$index")["logo"])
            store.merge(mine)
            assertEquals(OverlayValue.Text("http://c.invalid"), store.values("$index")["logo"])
        }
    }

    @Test
    fun aLogoUnderAnotherKeyIsLeftOutAndStaysForItsOwn() = test {
        store.write(RECORD, mapOf("name" to OverlayValue.Text("a"), "logo" to OverlayValue.Text("http://a.invalid")))
        val other = store(vault = newVault())
        assertEquals(mapOf<String, OverlayValue>("name" to OverlayValue.Text("a")), other.values(RECORD))
        assertEquals(OverlayValue.Text("http://a.invalid"), store.values(RECORD)["logo"])
    }

    /** Those a former version wrote in clear. */
    @Test
    fun aLogoStoredInClearReadsThenIsEncryptedAsItWasWritten() = test {
        listOf("logo" to "http://a.invalid", "delivered_logo" to "http://d.invalid", "name" to "Mine").forEach { (field, text) ->
            driver.execute(null, "INSERT INTO overlay_field (record_id, field, value_text, hlc_time, hlc_counter, device_id) VALUES ('$RECORD', '$field', '$text', $NOW, 2, '$DEVICE')", 0)
        }
        val before = store.read(RECORD)
        assertEquals(OverlayValue.Text("http://a.invalid"), before["logo"]?.value)

        repeat(2) { OverlaySecrets(database, vault, io).sealStored() }

        assertEquals(before, store.read(RECORD))
        assertEquals(listOf("Mine"), database.overlayFieldQueries.selectByRecord(RECORD).executeAsList().mapNotNull { it.value_text })
    }

    @Test
    fun aLocalWriteWinsOverAValueReceivedFarAhead() = test {
        val ahead = hlc(365.days.inWholeMilliseconds, counter = 3, device = "zz")
        store.merge(listOf(received("older", hlc(0, device = "zz"), "logo"), received("ahead", ahead)))

        val next = assertIs<HlcResult.Issued>(store.write(RECORD, mapOf("name" to OverlayValue.Text("mine")))).hlc

        assertTrue(next > ahead)
        assertEquals(OverlayValue.Text("mine"), store.values(RECORD)["name"])
    }

    @Test
    fun aClockBeforeTheBuildWritesNothing() = test {
        val late = store(FixedClock(BUILD - 1.days))

        assertIs<HlcResult.ClockBeforeBuild>(late.write(RECORD, mapOf("name" to OverlayValue.Text("a"))))
        assertIs<HlcResult.ClockBeforeBuild>(late.merge(listOf(received("a", hlc(0)))))

        assertEquals(0, rowCount())
    }

    @Test
    fun aValueTheClockCannotFollowWritesNothing() = test {
        val last = Hlc(Hlc.MAX_PHYSICAL_MILLIS, Int.MAX_VALUE, "zz")

        assertEquals(HlcResult.Exhausted, store.merge(listOf(received("a", hlc(0), "logo"), received("forged", last))))

        assertEquals(0, rowCount())
        assertIs<HlcResult.Issued>(store.write(RECORD, mapOf("name" to OverlayValue.Text("a"))))
    }

    @Test
    fun aGestureIsWrittenWholeOrNotAtAll() = test {
        driver.execute(
            null,
            "CREATE TRIGGER refuse BEFORE INSERT ON overlay_field WHEN NEW.field = 'logo' BEGIN SELECT RAISE(ABORT, 'fictive'); END",
            0,
        )

        assertFailsWith<Exception> { store.write(RECORD, linkedMapOf("name" to OverlayValue.Text("a"), "logo" to OverlayValue.Text("b"))) }

        assertEquals(0, rowCount())
    }

    @Test
    fun concurrentWritesOfOneFieldLeaveTheLatest() = test {
        val written = List(20) { n -> async { assertIs<HlcResult.Issued>(store.write(RECORD, mapOf("name" to OverlayValue.Integer(n.toLong())))).hlc } }
            .awaitAll()

        assertEquals(written.max(), store.read(RECORD).getValue("name").hlc)
    }

    @Test
    fun theDeviceIdIsCreatedOnce() = test {
        val settings = DeviceSettingStore(database, FixedClock(FIXED_INSTANT))
        var created = 0
        fun ids() = DeviceIdStore(settings, io) { "id-${++created}" }

        assertEquals("id-1", ids().loadOrCreate().id)
        assertEquals("id-1", ids().loadOrCreate().id)
        assertEquals("id-1", settings.get("device_id"))
    }

    private companion object {
        const val RECORD = "record"
        const val DEVICE = "device-m"
        const val SEED = 6
        val NOW = FIXED_INSTANT.toEpochMilliseconds()
        val BUILD = FIXED_INSTANT - 30.days
    }
}
