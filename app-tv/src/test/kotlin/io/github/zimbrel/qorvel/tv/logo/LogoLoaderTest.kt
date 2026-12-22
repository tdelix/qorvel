package io.github.zimbrel.qorvel.tv.logo

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.tv.HANG_GUARD_MS
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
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
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LogoLoaderTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val server = MockWebServer()
    private val loaders = mutableListOf<AutoCloseable>()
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
    ) = CoilLogoLoader(context, testNet(okHttp), Dispatchers.IO, directory, budget, downloadLimit).also(loaders::add)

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
        listOf(RenderLevel.LIGHT to 64, RenderLevel.STANDARD to 128, RenderLevel.RICH to 256).forEach { (level, size) ->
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

    /** Nothing of a failure is kept: the logo comes back with the server. */
    @Test
    fun whatIsNoLogoIsNeitherShownNorStored() = runBlocking {
        val whole = png(64)
        val failures = mapOf(
            "missing" to MockResponse(code = 404, body = "gone"),
            "cut" to imageResponse(whole).newBuilder().onResponseBody(SocketEffect.CloseSocket()).build(),
            "page" to MockResponse.Builder().setHeader("Content-Type", "image/png").body("<html>sign in</html>").build(),
            "huge" to imageResponse(whole + ByteArray(LogoFetcher.MAX_BYTES)),
            "empty" to MockResponse(),
        )
        val loader = loader()
        failures.forEach { (name, response) ->
            server.enqueue(response)
            assertNull(name, loader.load(logo("/$name.png"), 44))
            assertEquals(name, emptyList<File>(), storedFiles(directory))
            server.enqueue(imageResponse(whole))
            assertNotNull("$name, then served", loader.load(logo("/$name.png"), 44))
            directory.deleteRecursively()
        }
    }

    /** The row that waits for it is still on the screen: it is told, one way or the other. */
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

    @Test
    fun noMoreDownloadsAtOnceThanTheLevelAllows() = runBlocking {
        val running = AtomicInteger()
        val most = AtomicInteger()
        val picture = png(16)
        // Each request waits for another: they end only if two run at once.
        val pair = CyclicBarrier(2)
        serve {
            val now = running.incrementAndGet()
            most.updateAndGet { max -> maxOf(max, now) }
            pair.await()
            // Long enough for a third to be counted, were it let through.
            Thread.sleep(50)
            running.decrementAndGet()
            imageResponse(picture)
        }
        val loader = loader()

        val pictures = List(10) { async(Dispatchers.Default) { loader.load(logo("/$it.png"), 44) } }.awaitAll()

        assertTrue(pictures.all { it != null })
        assertEquals(2, most.get())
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
            while (loader.load(logo(), 44) == null) delay(10)
        }
    }

    @Test
    fun aFolderThatCannotBeWrittenLeavesTheLogos() = runBlocking {
        server.enqueue(imageResponse(png(64)))
        val file = folder.newFile("taken")
        assertNotNull(loader(directory = file).load(logo(), 44))
    }
}
