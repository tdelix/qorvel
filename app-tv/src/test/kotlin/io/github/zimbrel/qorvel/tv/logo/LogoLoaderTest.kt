package io.github.zimbrel.qorvel.tv.logo

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.NetConfig
import io.github.zimbrel.qorvel.tv.HANG_GUARD_MS
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LogoLoaderTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val server = MockWebServer()
    private val loaders = mutableListOf<AutoCloseable>()
    private val time = TestTimeSource()
    private val directory get() = File(folder.root, "logos")

    @Before
    fun setUp() = server.start()

    @After
    fun tearDown() {
        loaders.forEach { it.close() }
        server.close()
    }

    private fun loader(
        budget: LogoBudget = LogoBudget.of(RenderLevel.LIGHT),
        okHttp: OkHttpClient = OkHttpClient(),
        directory: File = this.directory,
        downloadLimit: Duration = CoilLogoLoader.DOWNLOAD_LIMIT,
        net: NetClient = testNet(okHttp),
    ) = CoilLogoLoader(context, net, Dispatchers.IO, directory, budget, downloadLimit, LogoFailures(time)).also(loaders::add)

    private fun logos() = Logos(context, testNet(), Dispatchers.IO, directory).also(loaders::add)

    private fun logo(path: String = "/logo.png") = checkNotNull(Logo.of(server.url(path).toString()))

    private fun serve(answer: (RecordedRequest) -> MockResponse) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = answer(request)
        }
    }

    @Test
    fun aLogoIsDecodedAtTheBoundOfItsLevel() = runBlocking {
        server.enqueue(imageResponse(png(512)))
        val logos = logos()
        listOf(RenderLevel.LIGHT to 96, RenderLevel.STANDARD to 128, RenderLevel.RICH to 256).forEach { (level, size) ->
            val picture = logos.at(level).load(logo(), 1000)
            assertEquals(level.name, size to size, picture?.let { it.width to it.height })
        }
    }

    @Test
    fun aLogoIsDecodedAtTheSizeItIsDrawnAndNeverEnlarged() = runBlocking {
        server.enqueue(imageResponse(png(512, 256)))
        server.enqueue(imageResponse(png(20)))
        val loader = loader()

        assertEquals(44 to 22, loader.load(logo("/wide.png"), 44)?.let { it.width to it.height })
        assertEquals(20 to 20, loader.load(logo("/small.png"), 44)?.let { it.width to it.height })
    }

    @Test
    fun theCachesHaveTheBoundsOfTheLevel() {
        val logos = logos()
        RenderLevel.entries.forEach {
            val budget = LogoBudget.of(it)
            val images = (logos.at(it) as CoilLogoLoader).images
            assertEquals(budget.memoryBytes, images.memoryCache?.maxSize)
            assertEquals(budget.diskBytes, images.diskCache?.maxSize)
        }
    }

    @Test
    fun theDiskForgetsTheOldestLogosPastItsBound() = runBlocking {
        serve { imageResponse(png(64, seed = it.url.encodedPath.hashCode())) }
        val bound = 4L * png(64).size
        val loader = loader(LogoBudget(64, 1L shl 20, bound, 2))

        repeat(8) { assertNotNull(loader.load(logo("/$it.png"), 44)) }

        withTimeout(HANG_GUARD_MS) { while (storedFiles(directory).sumOf { it.length() } > bound) delay(10) }
        assertTrue(storedFiles(directory).isNotEmpty())
    }

    @Test
    fun aLowerLevelBringsTheDiskBackUnderItsBound() = runBlocking {
        serve { imageResponse(png(64, seed = it.url.encodedPath.hashCode())) }
        val large = loader()
        repeat(8) { assertNotNull(large.load(logo("/$it.png"), 44)) }
        val before = storedFiles(directory).sumOf { it.length() }
        large.close()
        val bound = before / 2

        // A lower level opens the folder a higher one filled: the first logo it stores makes it fit.
        val small = loader(LogoBudget(64, 1L shl 20, bound, 2))
        assertNotNull(small.load(logo("/8.png"), 44))

        withTimeout(HANG_GUARD_MS) { while (storedFiles(directory).sumOf { it.length() } > bound) delay(10) }
        assertTrue(storedFiles(directory).isNotEmpty())
    }

    @Test
    fun aLogoIsAskedOnceThenReadFromMemoryThenFromTheDisk() = runBlocking {
        server.enqueue(imageResponse(png(64)))
        val first = loader()
        assertNull(first.cached(logo(), 44))
        val picture = first.load(logo(), 44)
        assertNotNull(picture)
        assertNotNull("drawn at once the second time", first.cached(logo(), 44))
        assertNull("another size is another picture", first.cached(logo(), 20))
        assertNotNull(first.load(logo(), 20))
        first.close()

        val next = loader()
        assertNull(next.cached(logo(), 44))
        assertNotNull(next.load(logo(), 44))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun oneLoaderAtATimeForTheLevelAsked() = runBlocking {
        server.enqueue(imageResponse(png(64)))
        val logos = logos()
        val light = logos.at(RenderLevel.LIGHT)
        assertNotNull(light.load(logo(), 44))
        assertSame(light, logos.at(RenderLevel.LIGHT))

        val rich = logos.at(RenderLevel.RICH)
        assertNotSame(light, rich)
        assertNotNull("the folder is the same", rich.load(logo(), 44))
        assertEquals(1, server.requestCount)

        // A row still on the former one gets its logo, without the folder it no longer owns.
        server.enqueue(imageResponse(png(64)))
        val files = storedFiles(directory).size
        assertNotNull(light.load(logo("/late.png"), 44))
        assertEquals(files, storedFiles(directory).size)
    }

    @Test
    fun theRequestGoesThroughTheOkHttpOfTheAppWithItsUserAgent() = runBlocking {
        val okHttp = OkHttpClient()
        server.enqueue(imageResponse(png(64)))
        assertNotNull(loader(okHttp = okHttp).load(logo(), 44))
        assertEquals(1, okHttp.connectionPool.connectionCount())
        assertEquals("QorveL/test", server.takeRequest().headers["User-Agent"])
    }

    @Test
    fun aRedirectToAnotherHostIsFollowed() = runBlocking {
        val elsewhere = server.url("/moved.png").newBuilder().host(if (server.hostName == "localhost") "127.0.0.1" else "localhost").build()
        server.enqueue(MockResponse.Builder().code(302).setHeader("Location", elsewhere).build())
        server.enqueue(imageResponse(png(64)))
        assertNotNull(loader().load(logo(), 44))
    }

    @Test
    fun aRedirectFromHttpsToHttpIsRefused() = runBlocking {
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val trust = HandshakeCertificates.Builder().heldCertificate(certificate).addTrustedCertificate(certificate.certificate).build()
        server.enqueue(imageResponse(png(64)))
        MockWebServer().use { secure ->
            secure.useHttps(trust.sslSocketFactory())
            secure.start()
            secure.enqueue(MockResponse.Builder().code(302).setHeader("Location", server.url("/plain.png")).build())
            val okHttp = OkHttpClient.Builder().sslSocketFactory(trust.sslSocketFactory(), trust.trustManager).build()
            val logo = checkNotNull(Logo.of(secure.url("/logo.png").newBuilder().host("localhost").build().toString()))

            assertNull(loader(okHttp = okHttp).load(logo, 44))

            assertEquals(1, secure.requestCount)
            assertEquals(0, server.requestCount)
        }
    }

    /** Asking again would give the same: a server is not asked in vain each time a row comes back. */
    @Test
    fun whatIsNoLogoIsNeitherShownNorStoredNorAskedAgain() = runBlocking {
        val whole = png(64)
        val failures = mapOf(
            "missing" to MockResponse(code = 404, body = "gone"),
            "gone" to MockResponse(code = 410),
            "huge" to imageResponse(whole + ByteArray(LogoFetcher.MAX_BYTES)),
        )
        failures.forEach { (name, response) ->
            // Each on a loader of its own: a 410 is a refusal, after which the server is left alone.
            val loader = loader(directory = File(folder.root, name))
            serve { response }
            val before = server.requestCount
            repeat(10) { assertNull(name, loader.load(logo("/$name.png"), 44)) }
            time += 60.minutes
            assertNull(name, loader.load(logo("/$name.png"), 44))
            assertEquals(name, before + 1, server.requestCount)
            assertEquals(name, emptyList<File>(), storedFiles(File(folder.root, name)))
        }
    }

    @Test
    fun aLogoItsServerCouldNotGiveIsAskedAgainMuchLater() = runBlocking {
        val whole = png(64)
        val failures = mapOf(
            "refused" to MockResponse(code = 403),
            "down" to MockResponse(code = 503),
            "token" to MockResponse(code = 401),
            // A server that limits what it gives may answer with a page, or with nothing, where the image should be.
            "page" to MockResponse.Builder().setHeader("Content-Type", "image/png").body("<html>sign in</html>").build(),
            "empty" to MockResponse(),
            "cut" to imageResponse(whole).newBuilder().onResponseBody(SocketEffect.CloseSocket()).build(),
        )
        failures.forEach { (name, response) ->
            val held = LogoFailures(time)
            fun asked() = CoilLogoLoader(context, testNet(), Dispatchers.IO, File(folder.root, name), LogoBudget.of(RenderLevel.LIGHT), failures = held)
            serve { response }
            val before = server.requestCount
            asked().use { loader -> repeat(5) { assertNull(name, loader.load(logo("/$name.png"), 44)) } }
            serve { imageResponse(whole) }
            time += 5.minutes - 1.seconds
            // Another client, whose pacer holds nothing back: what is known of the logo does.
            asked().use { loader ->
                assertNull(name, loader.load(logo("/$name.png"), 44))
                assertEquals(name, before + 1, server.requestCount)
                time += 1.seconds
                assertNotNull(name, loader.load(logo("/$name.png"), 44))
            }
        }
    }

    @Test
    fun aNewLevelDoesNotAskForWhatFailed() = runBlocking {
        serve { MockResponse(code = 404) }
        val logos = logos()
        RenderLevel.entries.forEach { assertNull(logos.at(it).load(logo(), 44)) }
        assertEquals(1, server.requestCount)
    }

    /** Neither a row that left nor an app that went behind tells anything of the logo. */
    @Test
    fun aLogoStoppedHalfwayIsAskedAgain() = runBlocking {
        val inFront = MutableStateFlow(true)
        val picture = png(16)
        serve { imageResponse(picture).newBuilder().headersDelay(1, TimeUnit.SECONDS).build() }
        NetClient(OkHttpClient(), NetConfig(appVersion = "test"), Dispatchers.IO, inFront).use { net ->
            val loader = loader(net = net)
            val row = launch(Dispatchers.Default) { loader.load(logo(), 44) }
            withTimeout(HANG_GUARD_MS) { while (server.requestCount < 1) delay(10) }
            row.cancelAndJoin()

            val behind = async(Dispatchers.Default) { loader.load(logo(), 44) }
            withTimeout(HANG_GUARD_MS) { while (server.requestCount < 2) delay(10) }
            inFront.value = false
            assertNull(behind.await())

            inFront.value = true
            assertNotNull(loader.load(logo(), 44))
        }
    }

    @Test
    fun aRowThatLeavesBeforeTheRemoteRestsAsksNothing() = runBlocking {
        serve { imageResponse(png(16)) }
        val loader = loader()
        val waits = CompletableDeferred<Unit>()
        val row = launch(Dispatchers.Default) { loader.load(logo(), 44) { waits.complete(Unit); awaitCancellation() } }
        withTimeout(HANG_GUARD_MS) { waits.await() }
        row.cancelAndJoin()
        assertEquals(0, server.requestCount)

        assertNotNull(loader.load(logo(), 44))
        assertNotNull("what is on the disk waits for nothing", loader.load(logo(), 20) { awaitCancellation() })
    }

    @Test
    fun aLogoOnItsWayWhenTheLevelChangesStillEndsItsWait() = runBlocking {
        val gate = CountDownLatch(1)
        val picture = png(64)
        serve {
            gate.await()
            imageResponse(picture)
        }
        val logos = logos()
        val light = logos.at(RenderLevel.LIGHT)
        val waiting = async(Dispatchers.Default) { light.load(logo(), 44) }
        server.takeRequest()

        val rich = logos.at(RenderLevel.RICH)
        gate.countDown()

        withTimeout(HANG_GUARD_MS) { assertNotNull(waiting.await()) }
        assertEquals("stored by the loader that left", emptyList<File>(), storedFiles(directory))
        assertNotNull(rich.load(logo(), 44))
    }

    /** A row scrolled away during the download takes nothing from the other that shows the same logo. */
    @Test
    fun aRowThatLeavesDoesNotTakeTheLogoFromAnother() = runBlocking {
        val gate = CountDownLatch(1)
        val picture = png(64)
        serve {
            gate.await()
            imageResponse(picture)
        }
        val loader = loader()
        val leaving = async(Dispatchers.Default) { loader.load(logo(), 44) }
        server.takeRequest()
        val staying = async(Dispatchers.Default) { loader.load(logo(), 44) }
        leaving.cancel()
        gate.countDown()

        withTimeout(HANG_GUARD_MS) { assertNotNull(staying.await()) }
    }

    @Test
    fun onlyWebAddressesAreLogos() {
        listOf(null, "", "  ", "logo.png", "file:///data/secret.png", "content://x/1", "data:image/png;base64,AAAA", "http://").forEach {
            assertNull(it, Logo.of(it))
        }
        assertEquals(Logo.of("http://h.invalid/a.png"), Logo.of(" HTTP://h.invalid/a.png "))
        assertNotNull(Logo.of("https://h.invalid/a.png"))
    }

    /** The level bounds them whatever their servers, and each server gives one at a time: its other places are for the lists. */
    @Test
    fun noMoreDownloadsAtOnceThanTheLevelAllowsNorThanOneAServer() = runBlocking {
        val picture = png(16)
        val running = AtomicInteger()
        val most = AtomicInteger()
        val mostOfAServer = AtomicInteger()
        val servers = List(3) { MockWebServer() }
        try {
            servers.forEach { server ->
                val here = AtomicInteger()
                server.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        most.accumulateAndGet(running.incrementAndGet(), ::maxOf)
                        mostOfAServer.accumulateAndGet(here.incrementAndGet(), ::maxOf)
                        // Longer than between two starts at one server.
                        Thread.sleep(400)
                        here.decrementAndGet()
                        running.decrementAndGet()
                        return imageResponse(picture)
                    }
                }
                server.start()
            }
            val loader = loader()

            val logos = List(9) { checkNotNull(Logo.of(servers[it % 3].url("/$it.png").toString())) }
            assertTrue(logos.map { async(Dispatchers.Default) { loader.load(it, 44) } }.awaitAll().all { it != null })

            assertEquals(2, most.get())
            assertEquals(1, mostOfAServer.get())
        } finally {
            servers.forEach { it.close() }
        }
    }

    /** Only one of its pictures would be read at a time: another waiting for its turn is not to keep the place of a server that is free. */
    @Test
    fun aSlowServerLeavesAPlaceToTheOthers() = runBlocking {
        val picture = png(16)
        val slow = CountDownLatch(1)
        serve {
            slow.await()
            imageResponse(picture)
        }
        MockWebServer().use { other ->
            other.start()
            other.enqueue(imageResponse(picture))
            // None is given up meanwhile, however slow the machine: the next one would be asked for.
            val loader = loader(LogoBudget.of(RenderLevel.LIGHT).copy(downloads = 2), downloadLimit = 5.minutes)
            try {
                val waiting = List(3) { async(Dispatchers.Default) { loader.load(logo("/$it.png"), 44) } }
                assertNotNull(server.takeRequest(HANG_GUARD_MS, TimeUnit.MILLISECONDS))
                // Time for the others to take a place, if they were to.
                delay(500)

                assertNotNull(withTimeout(HANG_GUARD_MS) { loader.load(checkNotNull(Logo.of(other.url("/logo.png").toString())), 44) })
                assertEquals(1, server.requestCount)
                slow.countDown()
                assertTrue(waiting.awaitAll().all { it != null })
            } finally {
                slow.countDown()
            }
        }
    }

    /** Whatever their addresses are: here two that any table by their hash would put together. */
    @Test
    fun aLogoOnItsWayHoldsBackNoOtherOne() = runBlocking {
        val picture = png(16)
        val slow = CountDownLatch(1)
        serve {
            slow.await()
            imageResponse(picture)
        }
        MockWebServer().use { other ->
            other.start()
            other.enqueue(imageResponse(picture))
            val loader = loader(LogoBudget.of(RenderLevel.LIGHT).copy(downloads = 2), downloadLimit = 5.minutes)
            try {
                val held = logo()
                val like = generateSequence(0) { it + 1 }.map { checkNotNull(Logo.of(other.url("/$it.png").toString())) }.first { it.hashCode().mod(1 shl 16) == held.hashCode().mod(1 shl 16) }
                val waiting = async(Dispatchers.Default) { loader.load(held, 44) }
                assertNotNull(server.takeRequest(HANG_GUARD_MS, TimeUnit.MILLISECONDS))

                assertNotNull(withTimeout(HANG_GUARD_MS) { loader.load(like, 44) })
                slow.countDown()
                assertNotNull(waiting.await())
            } finally {
                slow.countDown()
            }
        }
    }

    /** Out of sight while its server gives another one, it is not asked for: the one in sight comes next. */
    @Test
    fun aLogoThatLeavesWhileItWaitsForItsServerIsNotAsked() = runBlocking {
        val picture = png(16)
        val slow = CountDownLatch(1)
        serve {
            slow.await()
            imageResponse(picture)
        }
        val loader = loader(LogoBudget.of(RenderLevel.LIGHT).copy(downloads = 2))
        try {
            val first = async(Dispatchers.Default) { loader.load(logo("/first.png"), 44) }
            assertEquals("/first.png", server.takeRequest(HANG_GUARD_MS, TimeUnit.MILLISECONDS)?.url?.encodedPath)
            val gone = List(5) { launch(Dispatchers.Default) { loader.load(logo("/gone-$it.png"), 44) } }
            // Time for them to be in the line.
            delay(500)
            val inSight = async(Dispatchers.Default) { loader.load(logo("/sight.png"), 44) }
            withTimeout(HANG_GUARD_MS) { gone.forEach { it.cancelAndJoin() } }
            slow.countDown()

            assertNotNull(first.await())
            assertNotNull(inSight.await())
            assertEquals("/sight.png", server.takeRequest(HANG_GUARD_MS, TimeUnit.MILLISECONDS)?.url?.encodedPath)
            assertEquals(2, server.requestCount)
        } finally {
            slow.countDown()
        }
    }

    /** `One HD` and `One FHD` often share their logo, one under the other. */
    @Test
    fun twoRowsWithTheSameLogoAskItOnce() = runBlocking {
        server.enqueue(imageResponse(png(64)).newBuilder().headersDelay(100, TimeUnit.MILLISECONDS).build())
        val loader = loader()

        val pictures = List(2) { async(Dispatchers.Default) { loader.load(logo(), 44) } }.awaitAll()

        assertTrue(pictures.all { it != null })
        assertEquals(1, server.requestCount)
    }

    /** Byte after byte: never silent long enough for the read timeout of [io.github.zimbrel.qorvel.core.net.NetConfig]. */
    @Test
    fun aServerThatNeverEndsIsGivenUp() = runBlocking {
        val picture = png(16)
        serve {
            val answer = imageResponse(picture)
            if (it.url.encodedPath == "/slow.png") answer.newBuilder().throttleBody(1, 500, TimeUnit.MILLISECONDS).build() else answer
        }
        val loader = loader(LogoBudget.of(RenderLevel.LIGHT).copy(downloads = 1), downloadLimit = 1.seconds)

        withTimeout(HANG_GUARD_MS) {
            assertNull(loader.load(logo("/slow.png"), 44))
            // Its place is free again; a slow machine may need more than one try within the limit.
            while (loader.load(logo(), 44) == null) time += LogoFailures.REST
        }
    }

    @Test
    fun aFolderThatCannotBeWrittenLeavesTheLogos() = runBlocking {
        server.enqueue(imageResponse(png(64)))
        val file = folder.newFile("taken")
        assertNotNull(loader(directory = file).load(logo(), 44))
    }
}
