package io.github.zimbrel.qorvel.tv.vault

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.newRecordId
import io.github.zimbrel.qorvel.core.overlay.DeviceSettingClockSkewStore
import io.github.zimbrel.qorvel.core.overlay.DeviceIdentity
import io.github.zimbrel.qorvel.core.overlay.WatchedNames
import io.github.zimbrel.qorvel.core.sync.VaultExchange
import io.github.zimbrel.qorvel.core.sync.Viewing
import io.github.zimbrel.qorvel.core.vault.HouseholdVault
import io.github.zimbrel.qorvel.core.vault.StoragePlace
import io.github.zimbrel.qorvel.tv.AppGraph
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What the exchange with the storage of a vault costs an app that has none to exchange with. */
@RunWith(RobolectricTestRunner::class)
class ExchangeAtLaunchTest {
    @get:Rule
    val app = SourceTestApp()

    /** The queries that the vault or its exchange makes, on their own account or by what they open. */
    private val queries = AtomicInteger()

    private fun watch() {
        val theirs = listOf(HouseholdVault::class.java.name, VaultExchange::class.java.name, "io.github.zimbrel.qorvel.tv.vault.")
        fun isTheirs(name: String) = theirs.any(name::startsWith) && !name.startsWith(javaClass.name)
        app.beforeQuery = { if (Throwable().stackTrace.any { isTheirs(it.className) }) queries.incrementAndGet() }
    }

    private fun AppGraph.opened() = apply {
        start()
        activityStarted()
        runBlocking { listOf(database, vault, importer).forEach { it.await() } }
        app.awaitIdle()
    }

    /** As the app is built today: nothing is made, asked nor read, whatever the screens do. */
    @Test
    fun nothingIsMadeOfAnExchangeAsLongAsTheVaultIsNotOffered() {
        watch()
        val graph = app.start(offersVault = false).opened()
        repeat(3) {
            graph.firstScreenShown()
            graph.activityStopped()
            graph.activityStarted()
        }
        app.awaitIdle()
        val held = AppGraph::class.java.getDeclaredField("heldVault").apply { isAccessible = true }
        assertNull(held.get(graph))
        assertNull(graph.householdVault)
        assertFalse(graph.deviceSettings.isOpen)
        assertEquals(0, queries.get())
        assertEquals(emptyList<String>(), app.routes())
    }

    /** Offered, and no vault yet: the exchange and the backup look for it once each, each time that the app is in front, the first screen being there. */
    @Test
    fun theVaultIsLookedForOnceTheFirstScreenIsThere() {
        watch()
        val graph = app.start(offersVault = true).opened()
        assertEquals("before the first screen", 0, queries.get())
        graph.firstScreenShown()
        graph.firstScreenShown()
        app.awaitIdle()
        assertEquals(PER_LOOK, queries.get())
        assertFalse("no folder is made for nothing", File(ApplicationProvider.getApplicationContext<Context>().getExternalFilesDir(null), BackupFolders.OWN).exists())
        assertFalse("there is nobody to tell the settings to", graph.deviceSettings.isOpen)
        graph.activityStopped()
        app.awaitIdle()
        graph.activityStarted()
        app.awaitIdle()
        assertEquals(2 * PER_LOOK, queries.get())
        assertEquals(emptyList<String>(), app.routes())
    }

    private fun Any.held(name: String): Any? = javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this)

    /** A device that has a place on a storage: its settings go with the rest, and all that writes for the others knows the same of its clock. */
    @Test
    fun theExchangeHasTheSettingsOfTheDeviceAndOneGuardOfItsClock() = runBlocking {
        val graph = app.start(offersVault = true).opened()
        val parts = graph.exchangeParts()
        val household = HouseholdVault(parts.database, parts.secrets, DeviceIdentity(newRecordId()), Clock.System, Dispatchers.IO)
        val place = StoragePlace("https://vault.example.org", "00".repeat(16), "fictive-token")
        val journal = changeJournal(parts.database, household, parts.secrets, parts.records, parts.guard, Clock.System, "Living room", Dispatchers.IO)
        val engine = parts.engine(household, StorageClient(graph.okHttp, emptyFlow()).journalAt(place), flowOf(Viewing.NOTHING), Clock.System, Dispatchers.IO, journal, "1")
        val settings = graph.deviceSettings.await()
        assertSame(settings, engine.held("device"))
        val guards = listOf(engine, engine.held("journal")!!, settings).map { it.held("guard") }
        guards.forEach { assertSame(parts.guard, it) }
        assertSame(graph.watchedNames.await(), parts.names!!())
        assertSame("all the names of a source are read while nobody waits", graph.held("behind"), graph.watchedNames.await().held("ioContext"))
    }

    /** Runs beside an exchange that nobody runs what the app does there, but for the sources, with [names] to open; what fails goes to [failures]. */
    private suspend fun CoroutineScope.besideAnExchange(networkChanges: Flow<Unit>, failures: (Exception) -> Unit, names: suspend () -> WatchedNames): Job {
        val graph = app.start(offersVault = true).opened()
        val parts = graph.exchangeParts().run { ExchangeParts(database, secrets, registry, matcher, guides, records, guard, settings, sources = null, names = names) }
        val household = HouseholdVault(parts.database, parts.secrets, DeviceIdentity(newRecordId()), Clock.System, Dispatchers.IO)
        val storages = StorageClient(graph.okHttp, networkChanges)
        val journal = changeJournal(parts.database, household, parts.secrets, parts.records, parts.guard, Clock.System, "Living room", Dispatchers.IO)
        val place = StoragePlace("https://vault.example.org", "00".repeat(16), "fictive-token")
        val engine = parts.engine(household, storages.journalAt(place), flowOf(Viewing.NOTHING), Clock.System, Dispatchers.IO, journal, "1")
        return launch(Dispatchers.IO) { besideExchange(engine, { household }, { parts }, storages, flowOf(Viewing.NOTHING), Clock.System, Dispatchers.IO, failures) }
    }

    /** Those of what was watched before are written with nobody asking for it. */
    @Test
    fun theNamesOfWhatWasWatchedAreFollowedBesideTheExchange() = runBlocking {
        val opened = CompletableDeferred<Unit>()
        val failures = AtomicInteger()
        val beside = besideAnExchange(emptyFlow(), { failures.incrementAndGet() }) {
            opened.complete(Unit)
            awaitCancellation()
        }
        withTimeout(SourceTestApp.TIMEOUT_MS) { opened.await() }
        withTimeout(SourceTestApp.TIMEOUT_MS) { beside.cancelAndJoin() }
        assertEquals("the app was left: nothing failed", 0, failures.get())
    }

    @Test
    fun namesThatCannotBeOpenedStopNothingBesideTheExchange() = runBlocking {
        val networks = MutableSharedFlow<Unit>()
        val failure = CompletableDeferred<Exception>()
        val beside = besideAnExchange(networks, { failure.complete(it) }) { error("closed") }
        withTimeout(SourceTestApp.TIMEOUT_MS) {
            assertEquals("closed", failure.await().message)
            networks.subscriptionCount.first { it == 1 }
        }
        assertTrue(beside.isActive)
        beside.cancelAndJoin()
    }

    /** The clock of the device is an hour ahead of the storage: a reminder is not over for it. */
    @Test
    fun theRemindersKnowWhatTheStorageMakesOfTheClock() = runBlocking {
        val offered = app.start(offersVault = true).opened()
        val earliest = offered.earliest()
        offered.exchangeParts().guard.observe(offered.clock.now() - 1.hours)
        assertTrue(offered.clock.now() - earliest() > 59.minutes)
        assertTrue(app.start(offersVault = false).earliest().let { Clock.System.now() - it() } < 1.minutes)
    }

    /** What the storage said to a former launch counts from the start of the next one, before the storage is heard from again, or without a network. */
    @Test
    fun theRemindersKnowWhatTheStorageMadeOfTheClockBefore() = runBlocking {
        app.start(offersVault = true).opened().run { exchangeParts().guard.observe(clock.now() - 1.hours) }
        val next = app.start(offersVault = true).opened()
        assertTrue(next.clock.now() - next.earliest()() > 59.minutes)
    }

    /** What was kept of it cannot be read: the reminders go on with the time of the device. */
    @Test
    fun theRemindersGoOnWithoutWhatTheStorageMadeOfTheClock() = runBlocking {
        app.start(offersVault = true).opened().run { DeviceSettingStore(database.await(), clock).put(DeviceSettingClockSkewStore.KEY, "?") }
        val next = app.start(offersVault = true).opened()
        assertTrue(next.clock.now() - next.earliest()() < 1.minutes)
    }

    private companion object {
        /** That of the exchange, and what tells the backup under which identifier there is one. */
        const val PER_LOOK = 3
    }
}
