package io.github.zimbrel.qorvel.tv.movies

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import coil3.Extras
import coil3.request.allowRgb565
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.NetConfig
import io.github.zimbrel.qorvel.tv.HANG_GUARD_MS
import io.github.zimbrel.qorvel.tv.logo.CoilLogoLoader
import io.github.zimbrel.qorvel.tv.logo.Logo
import io.github.zimbrel.qorvel.tv.logo.LogoBudget
import io.github.zimbrel.qorvel.tv.logo.Logos
import io.github.zimbrel.qorvel.tv.logo.imageResponse
import io.github.zimbrel.qorvel.tv.work.PlaybackPriority
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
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
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

/** What the posters add to the loader of the logos: their size, their place, and the movie that goes first. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PosterLoaderTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val server = MockWebServer()
    private val priority = PlaybackPriority()
    private val inFront = MutableStateFlow(true)
    private val net = NetClient(OkHttpClient(), NetConfig(appVersion = "test"), Dispatchers.IO, inFront)
    private val posters by lazy { Logos(context, net, Dispatchers.IO, folder.root, ::posterBudget, posterGate(priority)) }

    @Before
    fun setUp() = server.start()

    @After
    fun tearDown() {
        posters.close()
        net.close()
        server.close()
    }

    private fun poster(path: String = "/poster.jpg") = checkNotNull(Logo.of(server.url(path).toString()))

    private fun jpeg(width: Int = 200, height: Int = 300): ByteArray = ByteArrayOutputStream().also {
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.DKGRAY) }.compress(Bitmap.CompressFormat.JPEG, 80, it)
    }.toByteArray()

    private fun serve(answer: () -> MockResponse) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = answer()
        }
    }

    private suspend fun awaitRequests(count: Int) = withTimeout(HANG_GUARD_MS) { while (server.requestCount < count) delay(10) }

    @Test
    fun eachLevelHasItsBounds() {
        val mib = 1024L * 1024
        assertEquals(LogoBudget(480, 4 * mib, 24 * mib, 2, inHalf = true), posterBudget(RenderLevel.LIGHT))
        assertEquals(LogoBudget(800, 16 * mib, 64 * mib, 2), posterBudget(RenderLevel.STANDARD))
        assertEquals(LogoBudget(1200, 32 * mib, 128 * mib, 2), posterBudget(RenderLevel.RICH))
    }

    /** In the wall, on the card, and one that is small already. */
    @Test
    fun aPosterIsDecodedAtTheSizeItIsDrawnUpToTheBoundOfItsLevel() = runBlocking {
        val large = jpeg(2_000, 3_000)
        val small = jpeg(60, 90)
        serve { imageResponse(large) }
        val light = posters.at(RenderLevel.LIGHT)
        assertEquals(222 to 333, light.load(poster(), 333)?.let { it.width to it.height })
        assertEquals(320 to 480, light.load(poster(), 738)?.let { it.width to it.height })
        assertTrue("in half the memory", (light as CoilLogoLoader).images.defaults.extras[Extras.Key.allowRgb565] == true)
        serve { imageResponse(small) }
        assertEquals(60 to 90, light.load(poster("/small.jpg"), 333)?.let { it.width to it.height })
    }

    @Test
    fun theMemoryGivenBackThePostersComeFromTheDisk() = runBlocking {
        val picture = jpeg()
        serve { imageResponse(picture) }
        val loader = posters.at(RenderLevel.STANDARD)
        assertNotNull(loader.load(poster(), 300))
        assertNotNull(loader.cached(poster(), 300))
        posters.clearMemory()
        assertNull(loader.cached(poster(), 300))
        assertNotNull(loader.load(poster(), 300))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun aPosterRefusedIsKnownToBeMissing() = runBlocking {
        serve { MockResponse(code = 403) }
        val loader = posters.at(RenderLevel.STANDARD)
        assertFalse(loader.isMissing(poster()))
        assertNull(loader.load(poster(), 300))
        assertTrue(loader.isMissing(poster()))
        repeat(3) { assertNull(loader.load(poster(), 300)) }
        assertEquals(1, server.requestCount)
    }

    /** Stopped, then asked for once nothing plays: the movie had the connection, and the poster did not fail. */
    @Test
    fun aPosterGivesWayToWhatPlaysAndComesAfter() = runBlocking {
        val picture = jpeg()
        serve { imageResponse(picture).newBuilder().headersDelay(30, TimeUnit.SECONDS).build() }
        val loader = posters.at(RenderLevel.STANDARD)
        val waiting = async(Dispatchers.Default) { loader.load(poster(), 300) }
        awaitRequests(1)
        val playing = launch(Dispatchers.Default) { priority.playing() }
        withTimeout(HANG_GUARD_MS) { while (!priority.isPlaying) delay(10) }
        withTimeout(1_500) { priority.awaitYield() }

        serve { imageResponse(picture) }
        delay(700)
        assertEquals("asked for beside what plays", 1, server.requestCount)
        assertFalse(loader.isMissing(poster()))
        playing.cancelAndJoin()
        assertNotNull(withTimeout(HANG_GUARD_MS) { waiting.await() })
    }

    @Test
    fun aPosterOnTheDiskShowsWhileSomethingPlays() = runBlocking {
        val picture = jpeg()
        serve { imageResponse(picture) }
        val loader = posters.at(RenderLevel.STANDARD)
        assertNotNull(loader.load(poster(), 300))
        posters.clearMemory()
        val playing = launch(Dispatchers.Default) { priority.playing() }
        withTimeout(HANG_GUARD_MS) { while (!priority.isPlaying) delay(10) }
        assertNotNull(withTimeout(HANG_GUARD_MS) { loader.load(poster(), 300) })
        playing.cancelAndJoin()
    }

    @Test
    fun aPosterStoppedBehindAnotherAppComesOnceBack() = runBlocking {
        val picture = jpeg()
        serve { imageResponse(picture).newBuilder().headersDelay(30, TimeUnit.SECONDS).build() }
        val loader = posters.at(RenderLevel.STANDARD)
        val waiting = async(Dispatchers.Default) { loader.load(poster(), 300) }
        awaitRequests(1)
        inFront.value = false
        delay(700)
        serve { imageResponse(picture) }
        delay(700)
        val behind = server.requestCount
        inFront.value = true
        assertNotNull(withTimeout(HANG_GUARD_MS) { waiting.await() })
        assertEquals("asked for behind another app", 1, behind)
    }
}
