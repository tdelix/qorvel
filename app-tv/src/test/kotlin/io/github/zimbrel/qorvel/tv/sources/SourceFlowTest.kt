package io.github.zimbrel.qorvel.tv.sources

import android.content.Context
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteFullException
import android.os.Looper
import androidx.compose.runtime.snapshots.Snapshot
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.db.SourceStore
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.refresh.SourceSetup
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.VaultStorage
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.core.sources.SourceReaders
import io.github.zimbrel.qorvel.tv.AppGraph
import io.github.zimbrel.qorvel.tv.SecondGraphContext
import io.github.zimbrel.qorvel.tv.db.damage
import io.github.zimbrel.qorvel.tv.db.damageTable
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.MAC
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.PASSWORD
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.USER
import io.github.zimbrel.qorvel.tv.work.TestClock
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.io.files.Path
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import org.robolectric.Shadows.shadowOf

/** A step always ends on a screen the user can act on, whenever it is cancelled. */
@RunWith(RobolectricTestRunner::class)
class SourceFlowTest {

    @get:Rule
    val app = SourceTestApp()

    @Test
    fun aStepCancelledBeforeItRunsGivesTheFormBack() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
        val flow = SourceFlow(scope, { DataFailure.OTHER }) { awaitCancellation() }
        flow.start("")

        flow.cancel()
        testScheduler.advanceUntilIdle()

        assertTrue("stuck on ${flow.state.value}", flow.state.value is SourceState.Editing)
        scope.cancel()
    }

    @Test
    fun aCancelWhileAFailureIsBeingShownLeavesTheFormUsable() = runBlocking<Unit> {
        val graph = app.start()
        lateinit var flow: SourceFlow
        var cancels = false
        // Cancels as soon as the saved sources are read again, to be shown with the failure.
        val io = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                if (cancels) flow.cancel()
                Dispatchers.IO.dispatch(context, block)
            }
        }
        val cache = ApplicationProvider.getApplicationContext<Context>().cacheDir
        val readers = SourceReaders(graph.net, Path(cache.path, "flow-lists"), Clock.System, Dispatchers.IO)
        val registry = SourceRegistry(SourceStore(graph.database.await(), Clock.System), graph.vault.await(), io)
        val parts = SourceParts(registry, SourceSetup(registry, readers), graph.importer.await(), graph.channels.await(), graph.movies.await(), graph.series.await(), readers, memoryOnly = false)
        val scope = CoroutineScope(Dispatchers.IO + Job())
        flow = SourceFlow(scope, { DataFailure.OTHER }) { parts }
        flow.start("")
        flow.idle()

        // Nothing was typed: refused before anything is written.
        cancels = true
        flow.submit()

        assertNull(flow.idle().progress)
        scope.cancel()
    }

    /** Tens of thousands of names take a second on a TV, before anything shows. */
    @Test
    fun theListOfASourceIsNotReadWholeForItToOpen() = runBlocking<Unit> {
        val key = AesGcmCipher.sessionKey()
        app.serveList()
        app.start(key).sourceFlow.let { flow ->
            flow.start(app.address("/list.m3u"))
            flow.watching()
        }
        app.stop()
        val reads = CopyOnWriteArrayList<String>()
        app.beforeQuery = { reads += it }

        val flow = app.start(key).sourceFlow
        flow.start("")
        flow.watching()

        assertTrue(reads.isNotEmpty())
        assertEquals(emptyList<String>(), reads.filter { "provider_group.name, channel.number" in it })
    }

    /** Typed credentials are no value of the vault until the source is stored: the journal masks them meanwhile, then the vault does. */
    @Test
    fun theCredentialsBeingTriedAreMaskedInTheJournalFromTheFirstRequest() = runBlocking<Unit> {
        val graph = app.start()
        app.serveXtream()
        app.answer("/panel/player_api.php") {
            graph.journal.add("probe", "login $USER / $PASSWORD / ${PASSWORD.replace("-", "%2D")}")
            MockResponse(body = """{"user_info":{"auth":1,"status":"Active"}}""")
        }
        graph.sourceFlow.start("")
        val form = graph.sourceFlow.idle().form
        val link = app.address("/panel/get.php?username=$USER&password=$PASSWORD&type=m3u_plus")
        form[SourceField.LIST_URL].edit { replace(0, length, link) }

        graph.sourceFlow.submit()
        graph.sourceFlow.watching()
        graph.journal.add("probe", "after $USER")

        val said = graph.journal.lines().filter { " probe " in it }.map { it.substringAfter(" probe ") }
        // The panel is asked more than once; every line is masked, and the vault takes over once the source is stored.
        assertEquals(setOf("login *** / *** / ***", "after ***"), said.toSet())
        assertEquals("after ***", said.last())
    }

    /** The guide is not waited for, whether to show the list, to play a channel or to leave the source. */
    @Test
    fun theGuideOfANewSourceArrivesWithoutBeingWaitedFor() = runBlocking<Unit> {
        val asked = CountDownLatch(1)
        val held = CountDownLatch(1)
        app.serveListWithGuide { asked.countDown(); held.await(); MockResponse(body = GUIDE) }
        val graph = app.start()
        try {
            graph.sourceFlow.start(app.address("/list.m3u"))
            val watching = graph.sourceFlow.watching()

            assertTrue("the guide is not asked for", asked.await(TIMEOUT_MS, TimeUnit.MILLISECONDS))
            val channels = graph.channelsOf(watching)
            assertEquals(listOf("Alpha", "Beta"), channels.map { it.name })
            assertEquals("http://stream.invalid/Alpha", watching.playbacks.channel(Channel(watching.source.id, channels.first().key)).streamUrl)
            graph.sourceFlow.edit()
            graph.sourceFlow.idle()
            assertEquals(emptySet<String>(), graph.matched())
        } finally {
            held.countDown()
        }

        graph.awaitGuide()
    }

    /** The address given at the start may be that of a source already there, whose list the server then says unchanged. */
    @Test
    fun aListThatDidNotChangeIsShownAsItWas() = runBlocking<Unit> {
        val key = AesGcmCipher.sessionKey()
        app.serveList()
        val list = app.server.dispatcher
        val codes = mutableListOf<Int>()
        app.server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val isKnown = request.headers["If-None-Match"] == "\"v1\""
                val answer = if (isKnown) MockResponse(code = 304) else list.dispatch(request).newBuilder().addHeader("ETag", "\"v1\"").build()
                return answer.also { codes += it.code }
            }
        }
        app.start(key).sourceFlow.apply { start(app.address("/list.m3u")) }.watching()

        val graph = app.start(key)
        graph.sourceFlow.start(app.address("/list.m3u"))

        assertEquals(listOf("Alpha", "Beta"), graph.channelsOf(graph.sourceFlow.watching()).map { it.name })
        assertEquals(listOf(200, 304), codes)
        assertEquals(1, graph.sources.await().all().size)
    }

    /** A provider that breaks down may answer with the beginning of its list: the one in place is there to be watched. */
    @Test
    fun aListThatShrinksAllAtOnceLeavesTheOneInPlaceShown() = runBlocking<Unit> {
        val key = AesGcmCipher.sessionKey()
        val names = List(120) { "Channel $it" }
        app.serveList(names = names.toTypedArray())
        app.start(key).sourceFlow.apply { start(app.address("/list.m3u")) }.watching()

        app.serveList(names = arrayOf("Channel 0", "Channel 1"))
        val graph = app.start(key)
        graph.sourceFlow.start(app.address("/list.m3u"))

        assertEquals(names, graph.channelsOf(graph.sourceFlow.watching()).map { it.name })
        assertEquals(listOf("/list.m3u", "/list.m3u"), app.routes())
    }

    @Test
    fun aGuideCutByTheEndOfTheAppArrivesAtTheNextStart() = runBlocking<Unit> {
        val key = AesGcmCipher.sessionKey()
        val asked = CountDownLatch(1)
        val held = CountDownLatch(1)
        app.serveListWithGuide { asked.countDown(); held.await(); MockResponse(body = GUIDE) }
        val restarted = try {
            app.start(key).sourceFlow.start(app.address("/list.m3u"))
            assertTrue("the guide is not asked for", asked.await(TIMEOUT_MS, TimeUnit.MILLISECONDS))
            app.start(key)
        } finally {
            held.countDown()
        }

        restarted.sourceFlow.start("")

        restarted.sourceFlow.watching()
        restarted.awaitGuide()
    }

    /** A guide that always fails may be long to download: opening the app again and again must not ask for it each time. */
    @Test
    fun aGuideThatFailsLeavesTheSourceAndIsAskedAgainByAnActivityOnceItsWaitIsOver() = runBlocking<Unit> {
        val clock = TestClock(Clock.System.now())
        app.clock = clock
        val asked = AtomicInteger()
        var answer = MockResponse(code = 503)
        app.serveListWithGuide { asked.incrementAndGet(); answer }
        val graph = app.start()
        graph.sourceFlow.start(app.address("/list.m3u"))
        withTimeout(TIMEOUT_MS) { while (asked.get() == 0) delay(10) }
        delay(QUIET_MS)
        graph.sourceFlow.start("")
        delay(QUIET_MS)
        assertEquals("a failure is not tried again at once", 1, asked.get())
        assertTrue(graph.sourceFlow.state.value is SourceState.Watching)

        answer = MockResponse(body = GUIDE)
        clock.instant += 15.minutes
        graph.sourceFlow.start(app.address("/list.m3u"))
        graph.awaitGuide()

        delay(QUIET_MS)
        graph.sourceFlow.start("")
        delay(QUIET_MS)
        assertEquals("the guide is there", 2, asked.get())
    }

    /** Cancelled by the user, the source is forgotten even with its channels stored: the form still holds its entry. */
    @Test
    fun aSourceCancelledOnceItsChannelsAreStoredIsForgottenAndItsEntryKept() = runBlocking<Unit> {
        app.serveList()
        val graph = app.start()
        lateinit var flow: SourceFlow
        val cancelling = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                if (graph.isImported()) flow.cancel()
                Dispatchers.IO.dispatch(context, block)
            }
        }
        val readers = SourceReaders(graph.net, Path(SecondGraphContext().cacheDir.path, "flow-lists"), Clock.System, Dispatchers.IO)
        val registry = SourceRegistry(SourceStore(graph.database.await(), Clock.System), graph.vault.await(), cancelling)
        val parts = SourceParts(registry, SourceSetup(registry, readers), graph.importer.await(), graph.channels.await(), graph.movies.await(), graph.series.await(), readers, memoryOnly = false)
        val scope = CoroutineScope(Dispatchers.IO + Job())
        flow = SourceFlow(scope, { DataFailure.OTHER }) { parts }

        flow.start(app.address("/list.m3u"))
        val form = flow.idle()

        assertEquals(emptyList<String>(), registry.all().map { it.id })
        assertEquals("no mark for the other devices", emptySet<String>(), graph.overlaySets.await().read("deleted_sources"))
        assertEquals(app.address("/list.m3u"), form.form[SourceField.LIST_URL].text.toString())
        scope.cancel()
    }

    /** One import at a time, and an opening that comes meanwhile is not lost: the credentials may be new. */
    @Test
    fun theOpeningsThatComeDuringAnImportGiveOneMoreTry() = runBlocking<Unit> {
        app.serveList()
        val graph = app.start()
        val readers = SourceReaders(graph.net, Path(SecondGraphContext().cacheDir.path, "flow-lists"), Clock.System, Dispatchers.IO)
        val registry = graph.sources.await()
        val parts = SourceParts(registry, SourceSetup(registry, readers), graph.importer.await(), graph.channels.await(), graph.movies.await(), graph.series.await(), readers, memoryOnly = false)
        val scope = CoroutineScope(Dispatchers.IO + Job())
        val asked = AtomicInteger()
        val held = CompletableDeferred<Unit>()
        val flow = SourceFlow(scope, { DataFailure.OTHER }, addGuides = { asked.incrementAndGet(); held.await() }) { parts }
        flow.start(app.address("/list.m3u"))
        flow.watching()
        withTimeout(TIMEOUT_MS) { while (asked.get() == 0) delay(10) }

        repeat(3) { flow.start("") }
        delay(QUIET_MS)
        assertEquals(1, asked.get())
        held.complete(Unit)

        withTimeout(TIMEOUT_MS) { while (asked.get() == 1) delay(10) }
        delay(QUIET_MS)
        assertEquals(2, asked.get())
        scope.cancel()
    }

    /** The player that was left may still close its stream: the account, tried before anything is imported, is asked for after it too. */
    @Test
    fun anEntryIsTriedOnceNoStreamIsOpen() = runBlocking<Unit> {
        app.serveXtream()
        val graph = app.start()
        val readers = SourceReaders(graph.net, Path(SecondGraphContext().cacheDir.path, "flow-lists"), Clock.System, Dispatchers.IO)
        val registry = graph.sources.await()
        val parts = SourceParts(registry, SourceSetup(registry, readers), graph.importer.await(), graph.channels.await(), graph.movies.await(), graph.series.await(), readers, memoryOnly = false)
        val scope = CoroutineScope(Dispatchers.IO + Job())
        val waits = AtomicInteger()
        var stream = CompletableDeferred<Unit>()
        val flow = SourceFlow(scope, { DataFailure.OTHER }, closed = { waits.incrementAndGet(); stream.await() }) { parts }

        suspend fun waitsForTheStream(step: String) {
            withTimeout(TIMEOUT_MS) { while (waits.get() == 0) delay(10) }
            assertEquals("$step: asked for beside the stream", emptyList<String>(), app.routes())
            stream.complete(Unit)
            flow.watching()
            assertEquals("$step: the account first", "/panel/player_api.php", app.routes().first())
            stream = CompletableDeferred()
            waits.set(0)
        }

        suspend fun submit() {
            val form = flow.idle().form
            val typed = mapOf(SourceField.SERVER to app.address("/panel"), SourceField.USERNAME to USER, SourceField.PASSWORD to PASSWORD)
            typed.forEach { (field, value) -> form[field].edit { replace(0, length, value) } }
            flow.submit()
        }

        flow.start(app.address("/panel/get.php?username=$USER&password=$PASSWORD&type=m3u_plus"))
        waitsForTheStream("the address of the launch")
        val id = registry.all().single().id

        flow.renew(id)
        submit()
        waitsForTheStream("its account typed again")

        flow.move(id)
        submit()
        waitsForTheStream("another server")

        flow.edit()
        flow.idle().form.type = SourceType.XTREAM
        submit()
        waitsForTheStream("one more")
        scope.cancel()
    }

    /** The list is in place: what fails next must not take the source with it, nor the entry be sent twice. */
    @Test
    fun aSourceThatCannotBeReadOnceImportedIsKept() = runBlocking<Unit> {
        app.serveList()
        val graph = app.start()
        // The first read of the registry past the import fails, and that one alone.
        val ofRegistry = ThreadLocal<Boolean>()
        val failed = AtomicBoolean()
        val marking = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                val imported = graph.isImported()
                Dispatchers.IO.dispatch(context) {
                    ofRegistry.set(imported)
                    try {
                        block.run()
                    } finally {
                        ofRegistry.remove()
                    }
                }
            }
        }
        app.beforeQuery = { if (ofRegistry.get() == true && failed.compareAndSet(false, true)) throw SQLiteException("fictive") }
        val readers = SourceReaders(graph.net, Path(SecondGraphContext().cacheDir.path, "flow-lists"), Clock.System, Dispatchers.IO)
        val registry = SourceRegistry(SourceStore(graph.database.await(), Clock.System), graph.vault.await(), marking)
        val parts = SourceParts(registry, SourceSetup(registry, readers), graph.importer.await(), graph.channels.await(), graph.movies.await(), graph.series.await(), readers, memoryOnly = false)
        val scope = CoroutineScope(Dispatchers.IO + Job())
        val flow = SourceFlow(scope, { DataFailure.OTHER }) { parts }

        flow.start(app.address("/list.m3u"))
        val form = flow.idle()

        val source = registry.all().single()
        assertEquals(listOf("Alpha", "Beta"), graph.channels.await().names(source.id).map { it.name })
        assertTrue("${form.failure}", form.failure is SourceFailure.Failed)
        assertEquals(listOf(source.id), form.saved.map { it.id })
        assertEquals("", form.form[SourceField.LIST_URL].text.toString())
        scope.cancel()
    }

    @Test
    fun aRetryTakesTheStepUpWhereTheDataDidNotOpen() = runBlocking<Unit> {
        app.serveList()
        var failure: Exception? = SQLiteFullException()
        val graph = app.start { failure?.let { throw it } }
        val flow = graph.sourceFlow

        // The address of the launch must not be lost with the first try.
        flow.start(app.address("/list.m3u"))
        assertEquals(DataFailure.STORAGE_FULL, flow.unavailable().reason)

        failure = IllegalStateException()
        flow.retry()
        assertEquals(DataFailure.OTHER, flow.unavailable().reason)

        failure = null
        flow.retry()
        val watching = withTimeout(TIMEOUT_MS) { flow.state.first { it is SourceState.Watching } as SourceState.Watching }
        assertEquals(listOf("Alpha", "Beta"), graph.channelsOf(watching).map { it.name })
    }

    @Test
    fun aRetryAskedTwiceRunsOnce() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
        var tries = 0
        val flow = SourceFlow(scope, { DataFailure.OTHER }) { tries++; error("closed") }
        flow.start("")
        testScheduler.advanceUntilIdle()

        flow.retry()
        flow.retry()
        flow.edit()
        assertTrue((flow.state.value as SourceState.Unavailable).retrying)
        testScheduler.advanceUntilIdle()

        assertEquals(2, tries)
        assertFalse((flow.state.value as SourceState.Unavailable).retrying)
        scope.cancel()
    }

    @Test
    fun onlyADamagedDatabaseIsSetAside() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
        var reason = DataFailure.OTHER
        var asides = 0
        val flow = SourceFlow(scope, { reason }, { asides++ }) { error("closed") }
        flow.start("")
        testScheduler.advanceUntilIdle()

        for (other in listOf(DataFailure.OTHER, DataFailure.STORAGE_FULL, DataFailure.DAMAGED_IN_USE)) {
            reason = other
            flow.retry()
            testScheduler.advanceUntilIdle()
            flow.startOver()
            testScheduler.advanceUntilIdle()
            assertEquals("$other", 0, asides)
        }

        reason = DataFailure.DAMAGED
        flow.retry()
        // Not while it is being opened.
        flow.startOver()
        testScheduler.advanceUntilIdle()
        assertEquals(0, asides)

        flow.startOver()
        flow.startOver()
        testScheduler.advanceUntilIdle()
        assertEquals(1, asides)

        // A new try is no new consent.
        flow.retry()
        testScheduler.advanceUntilIdle()
        assertEquals(1, asides)
        scope.cancel()
    }

    /** No key lost, no memory-only session, and the keys of the old file are not taken up. */
    @Test
    fun startingOverGivesAVaultThatKeepsSecretsUnderANewDataKey() = runBlocking<Unit> {
        app.serveList()
        val key = AesGcmCipher.sessionKey()
        fun AppGraph.envelope() = runBlocking { DeviceSettingStore(database.await(), Clock.System).get("vault_data_key") }
        val first = app.start(key)
        first.vault.await()
        val old = first.envelope()
        app.stop()
        app.database.damage()
        val graph = app.start(key)
        graph.sourceFlow.start(app.address("/list.m3u"))
        assertEquals(DataFailure.DAMAGED, graph.sourceFlow.unavailable().reason)

        graph.sourceFlow.startOver()

        // The address of the launch is taken up in the empty database.
        withTimeout(TIMEOUT_MS) { graph.sourceFlow.state.first { it is SourceState.Watching } }
        assertEquals(VaultStorage.ENCRYPTED_ROWS, graph.vault.await().storage)
        assertNotNull(old)
        assertNotEquals(old, graph.envelope())
        val restarted = app.start(key)
        assertEquals(VaultStorage.ENCRYPTED_ROWS, restarted.vault.await().storage)
        assertNotNull(restarted.sources.await().open(restarted.sources.await().all().single().id)?.secrets)
    }

    /** The file opens, the vault reads the damaged table: moving a database in use is not safe. */
    @Test
    fun aDamageFoundPastTheOpeningIsOfferedAFreshStartByTheNextProcess() = runBlocking<Unit> {
        app.start().vault.await()
        app.stop()
        app.database.damageTable("device_setting")

        val flow = app.start().sourceFlow
        flow.start("")
        assertEquals(DataFailure.DAMAGED_IN_USE, flow.unavailable().reason)

        app.stop()
        val next = app.start().sourceFlow
        next.start("")
        assertEquals(DataFailure.DAMAGED, next.unavailable().reason)
    }

    /** A composition reads the state first long after it began: the form must be readable there all the same. */
    @Test
    fun aFormMadeInTheBackgroundIsReadableByACompositionAlreadyBegun() = runBlocking<Unit> {
        val graph = app.start()
        val resolved = SourceEntry.Stalker("http://portal.invalid/c/", MAC, "").resolve()
        graph.sources.await().add("portal.invalid", resolved.addresses.single(), resolved.secrets)
        val locked = app.start()

        val composition = Snapshot.takeSnapshot()
        try {
            locked.sourceFlow.start("")
            val form = locked.sourceFlow.idle().form
            composition.enter {
                assertEquals(SourceType.STALKER, form.type)
                form.fields.forEach { assertEquals("", form[it].text.toString()) }
            }
        } finally {
            composition.dispose()
        }
    }

    /** A merge is told of from any thread: the screens go to the source that stays from their own, as for one that is deleted. */
    @Test
    fun theScreensGoToTheSourceThatStaysFromTheirOwnThread() = runBlocking<Unit> {
        app.serveList()
        val graph = app.start()
        graph.sourceFlow.start(app.address("/list.m3u"))
        val gone = graph.sourceFlow.watching().source.id
        app.serveList("/other.m3u")
        val other = SourceEntry.M3u(app.address("/other.m3u")).resolve()
        val kept = graph.sources.await().add("other", other.addresses.single(), other.secrets).also { graph.importer.await().import(it) }
        val openedOn = CopyOnWriteArrayList<Thread>()
        val following = launch(Dispatchers.Unconfined) { graph.sourceFlow.state.collect { if (it == SourceState.Opening) openedOn += Thread.currentThread() } }

        val merged = CoroutineScope(Dispatchers.IO).async { graph.sourceFlow.merged(gone, kept) }
        withTimeout(TIMEOUT_MS) {
            while (!merged.isCompleted || (graph.sourceFlow.state.value as? SourceState.Watching)?.source?.id != kept) {
                shadowOf(Looper.getMainLooper()).idle()
                delay(5)
            }
        }
        merged.await()
        following.cancel()
        assertEquals(listOf(Looper.getMainLooper().thread), openedOn.toList())
    }

    private fun SourceTestApp.serveListWithGuide(guide: () -> MockResponse) {
        answer("/list.m3u", "#EXTM3U url-tvg=\"${address("/guide.xml")}\"\n" + listOf("Alpha", "Beta").joinToString("") { "#EXTINF:-1 tvg-id=\"$it\",$it\nhttp://stream.invalid/$it\n" })
        answer("/guide.xml", guide)
    }

    /** The channels of the only source that the stored guide serves. */
    private suspend fun AppGraph.matched(): Set<String> {
        val source = sources.await().all().single().id
        val names = channels.await().names(source).associate { it.key to it.name }
        return guideMatches.await().matches(source).keys.map(names::getValue).toSet()
    }

    private suspend fun AppGraph.awaitGuide() = withTimeout(TIMEOUT_MS) { while (matched() != setOf("Alpha")) delay(10) }

    /** Whether the channels of a source are stored. */
    private fun AppGraph.isImported(): Boolean = runBlocking { sources.await().all().any { channels.await().names(it.id).isNotEmpty() } }

    private suspend fun AppGraph.channelsOf(watching: SourceState.Watching) = channels.await().names(watching.source.id)

    private suspend fun SourceFlow.watching(): SourceState.Watching =
        withTimeout(TIMEOUT_MS) { state.first { it is SourceState.Watching } as SourceState.Watching }

    private suspend fun SourceFlow.unavailable(): SourceState.Unavailable = withTimeout(TIMEOUT_MS) {
        state.first { it is SourceState.Unavailable && !it.retrying } as SourceState.Unavailable
    }

    /** The form, once the step ended. */
    private suspend fun SourceFlow.idle(): SourceState.Editing = withTimeout(TIMEOUT_MS) {
        state.first { it is SourceState.Editing && it.progress == null } as SourceState.Editing
    }

    private companion object {
        /** Long enough for a request that should not be made. */
        const val QUIET_MS = 300L

        const val GUIDE = """<tv><channel id="Alpha"><display-name>Alpha</display-name></channel>
            <programme start="20260101200000 +0000" stop="20260101210000 +0000" channel="Alpha"><title>News</title></programme></tv>"""
    }
}
