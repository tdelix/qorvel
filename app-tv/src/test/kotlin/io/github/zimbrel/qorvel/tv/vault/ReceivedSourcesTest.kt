package io.github.zimbrel.qorvel.tv.vault

import android.os.Looper
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.refresh.ImportResult
import io.github.zimbrel.qorvel.core.refresh.KeptRefusals
import io.github.zimbrel.qorvel.core.refresh.RefreshFailure
import io.github.zimbrel.qorvel.core.refresh.SetAside
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.core.sync.DepositedLists
import io.github.zimbrel.qorvel.core.sync.DepositedSources
import io.github.zimbrel.qorvel.core.sync.HouseholdSources
import io.github.zimbrel.qorvel.core.sync.SourceDeposits
import io.github.zimbrel.qorvel.core.sync.SourceIndexPublisher
import io.github.zimbrel.qorvel.tv.AppGraph
import io.github.zimbrel.qorvel.tv.sources.SavedSource
import io.github.zimbrel.qorvel.tv.sources.SourceField
import io.github.zimbrel.qorvel.tv.sources.SourceFlow
import io.github.zimbrel.qorvel.tv.sources.SourceState
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.work.TestClock
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.io.Buffer
import kotlinx.io.IOException
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** What the app does of the sources that another device of the household added, up to the player. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
class ReceivedSourcesTest {
    @get:Rule
    val app = SourceTestApp()

    private val key = AesGcmCipher.sessionKey()

    private fun launch(offersVault: Boolean = true) = app.start(key, offersVault = offersVault)

    /** As the reception leaves it: what is kept of the source, and who said it. */
    private suspend fun AppGraph.receive(path: String = "/list.m3u", shown: SourceAddress? = null, id: String? = null): String {
        val typed = SourceEntry.M3u(app.address(path)).resolve()
        val (address, secrets) = (shown ?: typed.addresses.single()) to typed.secrets
        val source = id?.also { sources.await().update(it, "Left by the site", address, null, secrets) } ?: sources.await().add("Left by the site", address, secrets)
        database.await().overlayFieldQueries.replace(SharedRecord.Source(source).encode(), "access", "fictive", null, clock.now().toEpochMilliseconds(), 0, SITE, null, null)
        return source
    }

    private suspend fun SourceFlow.watching() = withTimeout(TIMEOUT_MS) { state.first { it is SourceState.Watching } as SourceState.Watching }

    private suspend fun SourceFlow.idle() = withTimeout(TIMEOUT_MS) { state.first { it is SourceState.Editing && it.progress == null } as SourceState.Editing }

    /** It was added longer ago than its interval: a launch would find it due each time. */
    @Test
    fun whatAProviderRefusedIsNotAskedAgainByTheNextLaunches() = runBlocking<Unit> {
        val clock = TestClock(Clock.System.now())
        app.clock = clock
        app.answer("/list.m3u") { MockResponse(code = 403) }
        val id = launch().receive()
        clock.instant += 2.days
        launch().refreshSource(id)
        assertEquals(listOf("/list.m3u"), app.routes())
        repeat(3) {
            clock.instant += 1.hours
            val graph = launch()
            graph.sourceFlow.start("")
            val form = graph.sourceFlow.idle()
            assertNull(form.form.renewed)
            assertEquals(listOf(SavedSource(id, "Left by the site", SetAside.Failed(RefreshFailure.REFUSED))), form.saved)
            graph.refreshSource(id)
        }
        assertEquals(emptyList<String>(), app.routes())
        clock.instant += 1.days
        app.serveList()
        val graph = launch()
        graph.refreshSource(id)
        assertEquals(listOf("/list.m3u"), app.routes())
        assertEquals(2, graph.channels.await().names(id).size)
    }

    /** One source that is refused does not keep the others from being opened. */
    @Test
    fun aLaunchOpensWhatIsHereRatherThanWhatIsRefused() = runBlocking<Unit> {
        app.serveList()
        app.answer("/other.m3u") { MockResponse(code = 403) }
        val read = launch().run {
            runCatching { importer.await().import(receive("/other.m3u")) }
            receive().also { assertTrue(importer.await().import(it) is ImportResult.Imported) }
        }
        app.routes()
        val graph = launch()
        graph.sourceFlow.start("")
        assertEquals(read, graph.sourceFlow.watching().source.id)
        assertEquals(emptyList<String>(), app.routes())
    }

    /** What was read of the former address is still shown: none of it is to be asked for with what replaced it. */
    @Test
    fun noChannelIsPlayedFromAnAddressThatWasRefusedInThePlaceOfAnother() = runBlocking<Unit> {
        app.serveList()
        val graph = launch()
        val id = graph.receive()
        graph.sourceFlow.start("")
        val watching = graph.sourceFlow.watching()
        val item = Channel(id, graph.channels.await().names(id).first().key)
        assertEquals("http://stream.invalid/Alpha", watching.playbacks.channel(item).streamUrl)
        app.routes()

        graph.receive(shown = SourceAddress("shown.example.invalid"), id = id)
        graph.sourceFlow.reopened(id)
        assertTrue(runCatching { watching.playbacks.channel(item) }.isFailure)
        assertEquals(ImportResult.MissingSecrets, graph.importer.await().import(id))
        val next = launch()
        next.sourceFlow.start("")
        val waiting = next.sourceFlow.idle()
        assertNull("nothing is asked for before it is chosen", waiting.form.renewed)
        assertEquals(listOf(SavedSource(id, "Left by the site", SetAside.AddressRefused)), waiting.saved)
        next.sourceFlow.open(id)
        assertEquals("its address is to be typed", id, next.sourceFlow.idle().form.renewed?.id)
        assertEquals(emptyList<String>(), app.routes())
    }

    /** The television was waiting on an empty form while someone typed on the site. */
    @Test
    fun aListThatArrivesIsShownInThePlaceOfAnEmptyForm() = runBlocking<Unit> {
        app.serveList()
        val graph = launch()
        graph.sourceFlow.start("")
        val form = graph.sourceFlow.idle().form
        val id = graph.receive()
        graph.importer.await().import(id)

        form[SourceField.NAME].edit { append("A") }
        graph.sourceFlow.arrived(id)
        assertEquals("what is being typed stays", form, graph.sourceFlow.idle().form)
        assertEquals(listOf(id), graph.sourceFlow.idle().saved.map { it.id })
        form[SourceField.NAME].edit { replace(0, length, "") }
        graph.sourceFlow.arrived(id)
        assertEquals(id, graph.sourceFlow.watching().source.id)

        // One that comes later takes the place of nothing.
        val other = graph.receive()
        graph.importer.await().import(other)
        graph.sourceFlow.arrived(other)
        assertEquals(id, graph.sourceFlow.watching().source.id)
    }

    /** Of an empty form, only what the viewer left alone is taken: it is looked at where the viewer acts, and as it is then. */
    @Test
    fun aListThatArrivesTakesNothingFromWhoeverIsAtTheForm() = runBlocking<Unit> {
        app.serveList()
        val graph = launch()
        graph.sourceFlow.start("")
        val form = graph.sourceFlow.idle().form
        val id = graph.receive()
        graph.importer.await().import(id)
        suspend fun arrives(meanwhile: () -> Unit = {}) {
            val telling = launch(Dispatchers.IO) { graph.sourceFlow.arrived(id) }
            delay(100)
            meanwhile()
            while (!telling.isCompleted) {
                shadowOf(Looper.getMainLooper()).idle()
                delay(5)
            }
        }
        suspend fun assertStays(why: String) {
            assertEquals(why, form, graph.sourceFlow.idle().form)
            assertEquals(why, listOf(id), graph.sourceFlow.idle().saved.map { it.id })
        }

        arrives { form[SourceField.NAME].edit { append("A") } }
        assertStays("typed since")
        form[SourceField.NAME].edit { replace(0, length, "") }
        form.onFocus(SourceField.LIST_URL, isIn = true)
        arrives()
        assertStays("the remote is in a field")
        form.onFocus(SourceField.LIST_URL, isIn = false)
        graph.sourceFlow.isManaging = true
        arrives()
        assertStays("the sources are being managed")
        graph.sourceFlow.isManaging = false
        form.choose(SourceType.M3U)
        arrives()
        assertStays("a type was chosen")
    }

    /** Another device deleted what is watched here: nothing of it is left in use, as when it is deleted here. */
    @Test
    fun aSourceDeletedElsewhereIsLeft() = runBlocking<Unit> {
        app.serveList()
        val graph = launch()
        val (id, other) = graph.receive() to graph.receive()
        listOf(id, other).forEach { graph.importer.await().import(it) }
        graph.sourceFlow.start("")
        val watching = graph.sourceFlow.watching()
        assertEquals(id, watching.source.id)
        val item = Channel(id, graph.channels.await().names(id).first().key)
        watching.playbacks.channel(item)
        val work = graph.exchangeParts().sources!!()
        graph.sources.await().delete(id)

        work.onGone(id)
        withTimeout(TIMEOUT_MS) { graph.sourceFlow.state.first { it is SourceState.Watching && it.source.id == other } }
        assertTrue("its account stays in no player", runCatching { watching.playbacks.channel(item) }.isFailure)
    }

    /** What the exchange is given to import and to tell is what the app does it with, and nothing plays beside. */
    @Test
    fun theExchangeImportsByTheImporterOfTheAppUnlessSomethingPlays() = runBlocking<Unit> {
        assertNull(launch(offersVault = false).exchangeParts().sources)
        val graph = launch()
        val work = graph.exchangeParts().sources!!()
        assertSame(graph.importer.await(), work.importer)
        var runs = 0
        assertTrue(work.unlessPlaying { runs++ })
        val playing = launch(start = CoroutineStart.UNDISPATCHED) { graph.whilePlaying() }
        assertTrue(work.plays.first())
        assertFalse(work.unlessPlaying { runs++ })
        playing.cancelAndJoin()
        assertEquals(1, runs)
        // Nothing is asked without a place on a storage, nor once the app is left.
        assertTrue(runCatching { work.attachments.read("00", Buffer(), 1) }.exceptionOrNull() is IOException)
        graph.activityStarted()
        graph.activityStopped()
        graph.inFront.first { !it }
        assertTrue(runCatching { work.attachments.read("00", Buffer(), 1) }.exceptionOrNull() is NetException.Behind)
        assertEquals(emptyList<String>(), app.routes())
    }

    /** As the app is built today: the sources are read, played and refreshed without a question about another device. */
    @Test
    fun nothingLooksForWhatOthersAddedAsLongAsTheVaultIsNotOffered() = runBlocking<Unit> {
        val queries = AtomicInteger()
        val theirs = listOf(SourceDeposits::class, KeptRefusals::class, DepositedLists::class, DepositedSources::class, HouseholdSources::class, SourceIndexPublisher::class, ReceivedSources::class)
            .map { it.java.name }
        fun watch() {
            app.beforeQuery = { if (Throwable().stackTrace.any { call -> theirs.any { call.className == it || call.className.startsWith("$it\$") } }) queries.incrementAndGet() }
        }
        app.serveList()
        watch()
        suspend fun use(graph: AppGraph): String {
            graph.start()
            graph.activityStarted()
            graph.firstScreenShown()
            graph.sourceFlow.start(app.address("/list.m3u"))
            val watching = graph.sourceFlow.watching()
            val id = watching.source.id
            assertNotNull(watching.playbacks.channel(Channel(id, graph.channels.await().names(id).first().key)))
            graph.refreshSource(id)
            app.awaitIdle()
            return id
        }
        val graph = launch(offersVault = false)
        val id = use(graph)
        assertNull(graph.importer.await().asideOf(graph.sources.await().all().single()))
        app.answer("/list.m3u") { MockResponse(code = 403) }
        runCatching { graph.importer.await().import(id) }
        app.awaitIdle()
        assertEquals(0, queries.get())
        app.beforeQuery = {}
        assertNull(DeviceSettingStore(graph.database.await(), graph.clock).get("source_refused:$id"))

        // Offered, the same looks for it: what is watched here is what tells.
        app.serveList()
        watch()
        use(launch())
        assertTrue(queries.get() > 0)
    }

    private companion object {
        const val SITE = "7b1de0c4-5a2f-4c38-9b6e-0d9f8a7c6b51"
    }
}
