package io.github.zimbrel.qorvel.tv

import android.content.Context
import android.content.ContextWrapper
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.tv.remote.GestureTiming
import io.github.zimbrel.qorvel.tv.work.RefreshTask
import io.github.zimbrel.qorvel.tv.work.RefreshTasks
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import okio.BufferedSink
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * How long a test waits for what a working app always ends up doing. It ends a hang, it measures no speed: the
 * first screens of a process load Compose, then Media3, through Robolectric, up to 2 s of processor time for one
 * wait. Ten seconds were not enough of it on a machine that gives the tests a ninth of a core; this leaves
 * a thirtieth.
 */
internal const val HANG_GUARD_MS = 60_000L

/**
 * The context of a graph a test builds next to the one [QorvelApplication] starts by itself. Two graphs never
 * share a process on a device, and each deletes at startup the lists left in its cache folder, so also the one
 * the other is reading: this one has a cache folder of its own. Its database needs its own name too.
 */
internal class SecondGraphContext(app: Context = ApplicationProvider.getApplicationContext()) : ContextWrapper(app) {
    override fun getApplicationContext(): Context = this

    override fun getCacheDir(): File = File(super.getCacheDir(), "second-graph").apply { mkdirs() }
}

/** Plans nothing: an app whose sources are refreshed by its screens alone. */
internal object NoRefreshTasks : RefreshTasks {
    override suspend fun all(): Map<String, RefreshTask> = emptyMap()
    override suspend fun plan(sourceId: String, interval: Duration, at: Instant) = Unit
    override suspend fun cancel(sourceId: String) = Unit
}

/** Opens the list over the live screen by [back]: once for its banner, once for the list, each past the wait for a double press. */
internal fun leaveLive(compose: ComposeTestRule, back: () -> Unit) = backs(compose, 2, back)

/**
 * Asks to leave the app from a channel of the list by [back]: once for its group, once for the rail, once out of it. By country and theme there
 * is one more, for the country.
 */
internal fun leaveTheList(compose: ComposeTestRule, back: () -> Unit) = backs(compose, 3, back)

/** Leaves the list from one of its channels for the short menu by [back]: once for its group, once out of it. */
internal fun leaveTheListForTheShortMenu(compose: ComposeTestRule, back: () -> Unit) = backs(compose, 2, back)

private fun backs(compose: ComposeTestRule, count: Int, back: () -> Unit) = repeat(count) {
    back()
    compose.mainClock.advanceTimeBy(GestureTiming.DEFAULT_DOUBLE_TAP_MILLIS + 100)
    compose.waitForIdle()
}

/** Watches the channel under the remote on the whole screen by [ok]: a first OK puts it in the window above the list or the guide, a second one gives it the screen. */
internal fun watchFullScreen(ok: () -> Unit) = repeat(2) { ok() }

/**
 * A stream that starts by [start] and sends nothing more until [closing] is down: a channel still loading, which neither fails nor ends. A stream
 * that fails would bring the banner back at a moment the real threads of the player choose, and take a Back meant for the list.
 */
internal fun heldStream(closing: CountDownLatch, start: String = ""): MockResponse = MockResponse.Builder().body(object : MockResponseBody {
    override val contentLength = -1L
    override fun writeTo(sink: BufferedSink) {
        sink.writeUtf8(start)
        sink.flush()
        closing.await(HANG_GUARD_MS, TimeUnit.MILLISECONDS)
    }
}).build()
