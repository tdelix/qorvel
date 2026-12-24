package io.github.zimbrel.qorvel.tv.db

import android.content.Context
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.cash.sqldelight.db.SqlDriver
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.db.EffectiveListStore
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.DeviceIdentity
import io.github.zimbrel.qorvel.core.overlay.DeviceSettingHlcStore
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.overlay.OverlayEditor
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.measureTime
import kotlin.time.measureTimedValue

/** A list of ten thousand channels written anew on the system SQLite: read meanwhile, then what it replaces deleted apart from it. */
@RunWith(AndroidJUnit4::class)
class ListWrittenAnewInstrumentedTest {

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var driver: SqlDriver

    @Before
    fun fillList() {
        context.deleteDatabase(DB_NAME)
        driver = DriverFactory(context, DB_NAME).createDriver()
        fun run(sql: String) = driver.execute(null, sql, 0)
        run("INSERT INTO source (id, type, name, created_at, updated_at) VALUES ('s', 'XTREAM', 'Fictive', 1, 1)")
        run(
            "INSERT INTO channel (source_id, key, name, number, group_key, provider_stream_id) " +
                "WITH RECURSIVE n(i) AS (SELECT 0 UNION ALL SELECT i + 1 FROM n WHERE i < ${CHANNELS - 1}) " +
                "SELECT 's', i, 'Channel ' || i, i, 'G' || (i % 100), i FROM n",
        )
    }

    @After
    fun closeDatabase() {
        driver.close()
        context.deleteDatabase(DB_NAME)
    }

    @Test
    fun aListWrittenAnewIsReadMeanwhileAndDoesNotWaitForWhatItReplaces() = runBlocking<Unit> {
        val database = createDatabase(driver)
        val io = Dispatchers.IO
        val clock = Clock.System
        val hlc = HybridLogicalClock(DeviceIdentity("device"), clock, clock.now() - 1.days, DeviceSettingHlcStore(DeviceSettingStore(database, clock), io))
        val vault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io)
        val profile = ProfileStore(database, clock).run { ensureDefault(); current().id }
        val overlay = OverlayEditor(database, vault, hlc, io).profile(profile)
        // Every list beside the one in place.
        val lists = EffectiveListStore(database, vault, io, inPlaceLimit = -1)
        suspend fun size() = lists.read(profile, ListGrouping.PROVIDER)?.channels?.size
        fun rows() = database.effectiveListQueries.selectListIds().executeAsList().size

        assertTrue(lists.compute(profile))
        val reading = List(3) { measureTimedValue { size() } }.last().also { assertEquals(CHANNELS, it.value) }.duration
        overlay.setVariantsGrouped(false)
        var meanwhile = emptyList<kotlin.time.Duration>()
        val writing = measureTime {
            val written = async(io) { lists.compute(profile) }
            while (!written.isCompleted) {
                meanwhile += measureTimedValue { assertNotNull(lists.read(profile, ListGrouping.PROVIDER)) }.duration
                delay(20)
            }
            assertTrue(written.await())
        }
        overlay.setVariantsGrouped(true)
        val alone = measureTime { assertTrue(lists.compute(profile)) }
        assertEquals("what is replaced waits", 3, rows())
        val purging = measureTime { lists.purgeReplaced() }
        assertEquals(1, rows())
        assertEquals(CHANNELS, size())

        // A new process has nothing in memory; then the next gesture does.
        val started = EffectiveListStore(database, vault, io)
        val gestures = listOf("7", "8").map { key ->
            overlay.addFavourite(Delivered(Channel("s", key), "Channel $key"))
            measureTime { assertTrue(started.compute(profile)) }
        }
        assertEquals(1, rows())
        Log.i("QorvelBench", "a favourite in a list of $CHANNELS: ${gestures.first()} for the first gesture of a process, then ${gestures.last()}")

        Log.i("QorvelBench", "list of $CHANNELS written anew in $alone, what it replaced twice deleted after it in $purging")
        Log.i("QorvelBench", "read in $reading, in $meanwhile while another list is written, itself then in $writing")
    }

    private companion object {
        const val DB_NAME = "list-written-anew-test.db"
        const val CHANNELS = 10_000
    }
}
