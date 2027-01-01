package io.github.zimbrel.qorvel.ui

import app.cash.sqldelight.db.SqlDriver
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.db.desktopStorageMayPass
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.refresh.ImportResult
import io.github.zimbrel.qorvel.core.refresh.refreshPlan
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.DeviceKey
import io.github.zimbrel.qorvel.core.secret.VaultCipher
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.io.files.Path
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient

/** The desktop data on a database in a file and a local server: fictive values only, real sockets, a clock the test sets. */
class AppDataTest {
    private val server = MockWebServer()
    private val folder: File = Files.createTempDirectory("app-data-test").toFile()
    private val databaseFile = File(folder, "qorvel.db")
    private val arrivals = CopyOnWriteArrayList<Pair<String, Long>>()
    private val clock = SettableClock(Instant.fromEpochMilliseconds(1_797_069_600_000))
    private val opened = mutableListOf<AppData>()
    private val warnings = CopyOnWriteArrayList<String>()
    private val key = object : DeviceKey {
        private var stored: VaultCipher? = null
        override fun existing(): VaultCipher? = stored
        override fun create(): VaultCipher = AesGcmCipher.sessionKey().also { stored = it }
    }

    /** What the server answers, 200 with the list. */
    @Volatile
    private var status = 200

    private class SettableClock(@Volatile var instant: Instant) : Clock {
        override fun now(): Instant = instant
    }

    @BeforeTest
    fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                arrivals += request.url.encodedPath to System.nanoTime() / 1_000_000
                return if (status == 200) MockResponse.Builder().body(LIST).build() else MockResponse(code = status)
            }
        }
        server.start()
    }

    @AfterTest
    fun stop() {
        opened.forEach { it.close() }
        server.close()
        folder.deleteRecursively()
    }

    private fun appData(mayUpdate: MutableStateFlow<Boolean> = MutableStateFlow(true), driver: () -> SqlDriver = { DriverFactory(databaseFile.path).createDriver() }) =
        AppData(
            openDriver = driver,
            deviceKey = key,
            okHttp = OkHttpClient(),
            cacheFolder = Path(File(folder, "lists").also { it.mkdirs() }.path),
            ioDispatcher = Dispatchers.IO.limitedParallelism(1),
            clock = clock,
            appVersion = "1.0",
            storageMayPass = ::desktopStorageMayPass,
            inFront = MutableStateFlow(true),
            mayUpdate = mayUpdate,
            warn = { warnings += it },
        ).also { opened += it }

    /** A day and an hour on: what a source added now is then late. */
    private fun aDayPasses() {
        clock.instant += 25.hours
    }

    private fun url(name: String) = server.url("/$name").toString()

    private fun test(body: suspend () -> Unit) = runBlocking { withTimeout(60_000) { body() } }

    private suspend fun until(what: String, condition: suspend () -> Boolean) {
        if (!comes({ delay(50) }) { condition() }) error("never: $what; asked ${arrivals.map { it.first }}, told $warnings")
    }

    @Test
    fun aListIsImportedIntoTheFileAndReadAgainWithoutARequestAfterReopening() = test {
        val first = appData()
        val id = first.sources.await().add("List", null, SourceSecrets.M3u(url("a.m3u")))
        assertEquals(ImportResult.Imported(channels = 2, skipped = 0), first.importer.await().import(id))
        val profile = first.profileId()
        first.effectiveLists.await().compute(profile)
        assertEquals(1, arrivals.size)
        first.close()

        val second = appData()
        second.database.await()
        val list = second.effectiveLists.await().read(profile, ListGrouping.PROVIDER)

        assertTrue(list != null, "the list is read from the file")
        assertEquals(1, arrivals.size, "no request to read it again")
    }

    @Test
    fun aLateSourceIsRefreshedAsTheAppOpensAndAnotherOneIsNot() = test {
        val first = appData()
        val id = first.sources.await().add("List", null, SourceSecrets.M3u(url("a.m3u")))
        aDayPasses()
        first.open()
        until("refreshed at opening") { arrivals.size == 1 }
        until("its refresh is over") { !first.sources.await().all().single().refreshPlan(failed = null).isDue(clock.now()) }
        first.close()

        // Opened again within its interval: nothing asked.
        val interval = first.sources.await().all().single().refreshPlan(failed = null).interval
        clock.instant += interval / 2
        val soon = appData()
        soon.open()
        delay(1_500)
        assertEquals(listOf("/a.m3u"), arrivals.map { it.first })
        soon.close()

        clock.instant += interval
        val late = appData()
        late.open()
        until("refreshed once late again") { arrivals.size == 2 }
        assertEquals(id, late.sources.await().all().single().id)
    }

    /** A quarter of an hour after a first failure, neither sooner nor a whole day later: its task and its importer go by the same wait. */
    @Test
    fun aSourceThatFailedOnceIsAskedForAgainOnceItsWaitIsOver() = test {
        val may = MutableStateFlow(true)
        val data = appData(may)
        data.sources.await().add("List", null, SourceSecrets.M3u(url("a.m3u")))
        aDayPasses()
        status = 500
        data.open()
        until("asked for once") { arrivals.size == 1 && warnings.any { it.startsWith("not refreshed") } }
        status = 200

        // The app is left and opened again, which has its tasks look at the clock.
        suspend fun after(minutes: Int) {
            may.value = false
            delay(200)
            clock.instant += minutes.minutes
            may.value = true
        }
        after(minutes = 11)
        delay(1_000)
        assertEquals(1, arrivals.size, "not before its wait is over")
        after(minutes = 5)
        until("asked for again") { arrivals.size == 2 }
    }

    @Test
    fun nothingIsRefreshedWhileTheAppMayNotUpdate() = test {
        val may = MutableStateFlow(false)
        val data = appData(may)
        data.sources.await().add("List", null, SourceSecrets.M3u(url("a.m3u")))
        aDayPasses()
        data.open()
        delay(1_500)
        assertEquals(0, arrivals.size)

        may.value = true
        until("refreshed once it may") { arrivals.size == 1 }
    }

    @Test
    fun closingStopsEveryRefresh() = test {
        val data = appData()
        data.sources.await().add("List", null, SourceSecrets.M3u(url("a.m3u")))
        aDayPasses()
        data.open()
        until("refreshed") { arrivals.size == 1 }
        data.close()
        clock.instant += 72.hours
        delay(1_500)
        assertEquals(1, arrivals.size)
    }

    @Test
    fun twoSourcesOfOneHostAreNotAskedAtTheSameInstant() = test {
        val data = appData()
        data.sources.await().add("One", null, SourceSecrets.M3u(url("a.m3u")))
        data.sources.await().add("Two", null, SourceSecrets.M3u(url("b.m3u")))
        aDayPasses()
        data.open()
        until("both refreshed") { arrivals.size == 2 }

        val gap = arrivals[1].second - arrivals[0].second
        assertTrue(gap >= 200, "the second waited its turn: $gap ms")
    }

    private companion object {
        val LIST = """
            #EXTM3U
            #EXTINF:-1 group-title="Sport",Alpha
            http://s.invalid/1
            #EXTINF:-1 group-title="News",Mike
            http://s.invalid/2
        """.trimIndent() + "\n"
    }
}
