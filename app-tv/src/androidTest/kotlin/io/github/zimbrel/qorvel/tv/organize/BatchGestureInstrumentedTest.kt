package io.github.zimbrel.qorvel.tv.organize

import android.content.Context
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.cash.sqldelight.db.SqlDriver
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.db.EffectiveListStore
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.device.RecentRemovals
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.DeviceIdentity
import io.github.zimbrel.qorvel.core.overlay.DeviceSettingHlcStore
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.core.overlay.OverlayEditor
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTimedValue

/** Hundreds of channels ticked in a list of ten thousand, hidden then taken back on the system SQLite, each in its budget. */
@RunWith(AndroidJUnit4::class)
class BatchGestureInstrumentedTest {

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
                "SELECT 's', i, 'Channel ' || i, i, 'G' || (i % 20), i FROM n",
        )
    }

    @After
    fun closeDatabase() {
        driver.close()
        context.deleteDatabase(DB_NAME)
    }

    @Test
    fun hundredsTickedAreHiddenAndTakenBackWithinTheirBudget() = runBlocking {
        val database = createDatabase(driver)
        val io = Dispatchers.IO
        val clock = Clock.System
        val hlc = HybridLogicalClock(DeviceIdentity("device"), clock, clock.now() - 1.days, DeviceSettingHlcStore(DeviceSettingStore(database, clock), io))
        val vault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io)
        val profile = ProfileStore(database, clock).run { ensureDefault(); current().id }
        val overlay = OverlayEditor(database, vault, hlc, io).profile(profile)
        val writer = GestureWriter(overlay, EffectiveListStore(database, vault, io), RecentRemovals(DeviceSettingStore(database, clock)), keepsSecrets = true)
        // Scattered over the list.
        val ticked = (0..<TICKED).map { Channel("s", "${it * (CHANNELS / TICKED) + 7}") }.toSet()
        val hide = OrganizeGesture.HideAll(ticked, emptySet())

        val (hidden, hiding) = measureTimedValue { writer.write(hide) }
        assertEquals(GestureEnd.Done, hidden)
        assertEquals(ticked, overlay.hidden())
        val (undone, undoing) = measureTimedValue { writer.write(OrganizeGesture.Undo(hide)) }
        assertEquals(GestureEnd.Done, undone)
        assertEquals(emptySet<ListItem>(), overlay.hidden())

        Log.i("QorvelBench", "$TICKED of $CHANNELS channels: hidden in $hiding, taken back in $undoing")
        assertTrue("hidden in $hiding", hiding < BUDGET)
        assertTrue("taken back in $undoing", undoing < BUDGET)

        // The whole list at once.
        val all = OrganizeGesture.HideAll((0..<CHANNELS).map { Channel("s", "$it") }.toSet(), emptySet())
        val (_, hidingAll) = measureTimedValue { assertEquals(GestureEnd.Done, writer.write(all)) }
        val (_, undoingAll) = measureTimedValue { assertEquals(GestureEnd.Done, writer.write(OrganizeGesture.Undo(all))) }
        assertEquals(emptySet<ListItem>(), overlay.hidden())
        Log.i("QorvelBench", "all $CHANNELS channels: hidden in $hidingAll, taken back in $undoingAll")
        assertTrue("taken back in $undoingAll", undoingAll < WHOLE_BUDGET)
    }

    private companion object {
        const val DB_NAME = "batch-gesture-test.db"
        const val CHANNELS = 10_000
        const val TICKED = 500
        val BUDGET = 1.seconds
        val WHOLE_BUDGET = 5.seconds
    }
}
