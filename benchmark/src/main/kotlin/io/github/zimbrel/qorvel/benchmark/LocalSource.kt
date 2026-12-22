package io.github.zimbrel.qorvel.benchmark

import android.os.SystemClock
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import io.github.zimbrel.qorvel.teststreams.TestStream
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.teststreams.WatchedConnections
import io.github.zimbrel.qorvel.teststreams.serveStreams
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okio.Buffer
import java.io.Closeable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** The package of the app measured: the benchmark build of app-tv. */
internal const val PACKAGE = "io.github.zimbrel.qorvel"

/**
 * The list of the test streams, a blue channel over HLS and a red one over TS, and [longListAddress], served from the
 * benchmark's own process: the app reaches them at 127.0.0.1 on the same device. Never a real source.
 */
internal class LocalSource : Closeable {
    /** How many times each path was asked for. */
    private val asked = ConcurrentHashMap<String, AtomicInteger>()
    private val server: MockWebServer = serveStreams(0).also { server ->
        val streams = server.dispatcher
        val paced = TestStreams.pacedDispatcher(PACE)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                asked.getOrPut(request.url.encodedPath) { AtomicInteger() }.incrementAndGet()
                return when (request.url.encodedPath) {
                    LONG_LIST -> MockResponse(body = longList("http://${request.headers["Host"]}"))
                    GUIDED_LIST -> MockResponse(body = guidedList("http://${request.headers["Host"]}$GUIDE", "http://${request.headers["Host"]}/streams/ts-red.ts"))
                    GUIDE -> MockResponse.Builder().addHeader("Content-Type", "application/gzip").body(Buffer().write(guide)).build()
                    ZAP_LIST -> MockResponse(body = channelList(ZAP_CHANNELS, streamsOf = connections::url))
                    SUBTITLES_LIST -> MockResponse(body = channelList(SUBTITLED_CHANNELS) { "http://${request.headers["Host"]}$it" })
                    else -> (if (request.url.encodedPath.startsWith(TestStreams.LONG_DIRECTORY)) paced else streams).dispatch(request)
                }
            }
        }
    }

    /** What the streams of [zapListAddress] go through, which counts their connections as a provider does. */
    val connections: WatchedConnections by lazy { WatchedConnections(server.port) }

    /** The guide of [guidedListAddress], made once (some 70 MB of XML, 7 days of 1 000 channels), for the iterations not to wait for it. */
    val guide: ByteArray by lazy { gzippedGuide(System.currentTimeMillis()) }

    val listAddress: String = "http://127.0.0.1:${server.port}/list.m3u"

    /** 10 000 fictive channels as a large provider delivers them, some 7 000 lines once their qualities are one. */
    val longListAddress: String = "http://127.0.0.1:${server.port}$LONG_LIST"

    /** 1 000 fictive channels in 10 groups, playing the red stream, whose header announces [GUIDE]: the app adds that guide and reads it by itself once the list is in. */
    val guidedListAddress: String = "http://127.0.0.1:${server.port}$GUIDED_LIST"

    /**
     * The two channels of [ZAP_CHANNELS], one over HLS and one over TS, that play for minutes and come at the pace of a live one: the
     * bench is not to time a channel that ends and opens again. Their streams are made here, for the app not to wait for them.
     */
    val zapListAddress: String by lazy {
        TestStreams.makeLongStreams()
        "http://127.0.0.1:${server.port}$ZAP_LIST"
    }

    /** The two channels of [SUBTITLED_CHANNELS]. */
    val subtitlesListAddress: String = "http://127.0.0.1:${server.port}$SUBTITLES_LIST"

    /** How many times [stream] was opened, by its playlist or its only file. */
    fun timesOpened(stream: TestStream): Int = asked[stream.path]?.get() ?: 0

    override fun close() {
        connections.close()
        server.close()
    }

    internal companion object {
        /** The first channel of the list, on the first line of the list screen. */
        const val FIRST_CHANNEL = "Blue channel"

        /** What every channel of the long list is called by, once the app took its country and its quality off. */
        const val LONG_LIST_NAME = "Bench "

        /** What every programme of the guide is called by, followed by its channel and its place in the day. */
        const val PROGRAMME_NAME = "Programme "

        val ZAP_CHANNELS = mapOf("Long blue" to TestStreams.longHls, "Long red" to TestStreams.longTs)

        /** With French subtitles, as images then as a text. */
        val SUBTITLED_CHANNELS = mapOf("Subtitled by images" to TestStreams.subtitledByImages, "Subtitled by text" to TestStreams.subtitledByText)

        /** A little faster than it is watched, for what the server takes besides: a live channel keeps up, with little ahead. */
        private const val PACE = 1.25

        private const val ZAP_LIST = "/zap.m3u"
        private const val SUBTITLES_LIST = "/subtitles.m3u"
        private const val LONG_LIST = "/long.m3u"
        private const val GUIDED_LIST = "/guided.m3u"
        private const val GUIDE = "/guide.xml.gz"
        private val COUNTRIES = listOf("FR", "BE", "CH", "DE", "ES", "IT", "UK", "NL", "PT", "PL")
        private val THEMES = listOf("Sport", "News", "Movies", "Kids", "Music", "Documentary", "Series", "Cooking", "Travel", "Science")

        private fun channelList(channels: Map<String, TestStream>, streamsOf: (path: String) -> String): String = buildString {
            appendLine("#EXTM3U")
            for ((name, stream) in channels) {
                appendLine("#EXTINF:-1 group-title=\"Test\",$name")
                appendLine(streamsOf(stream.path))
            }
        }

        /**
         * A group of the provider per country and theme, of 100 channels each: 30 in two qualities, 30 in one, and 5 in two
         * qualities whose name another country prefix shares, which the app tells apart. Every one plays the same red stream.
         */
        private fun longList(server: String): String = buildString {
            appendLine("#EXTM3U")
            val stream = "$server/streams/ts-red.ts"
            fun add(group: String, name: String) {
                appendLine("#EXTINF:-1 group-title=\"$group\",$name")
                appendLine(stream)
            }
            for (country in COUNTRIES) {
                for (theme in THEMES) {
                    val group = "$country | ${theme.uppercase()}"
                    for (number in 1..30) listOf("HD", "SD").forEach { add(group, "$country: $LONG_LIST_NAME$theme $number $it") }
                    for (number in 31..60) add(group, "$country: $LONG_LIST_NAME$theme $number")
                    for (number in 61..65) listOf(country, "LU").forEach { add(group, "$it: $LONG_LIST_NAME$theme $number HD") }
                }
            }
        }
    }
}

/**
 * Imports [address] as the only source of the app, from a first launch, through its screens as the remote would: the device
 * bench of the first launch, then the form, its address field, Load, until [shown] is on the list. Never inside a measured
 * iteration.
 */
internal fun MacrobenchmarkScope.importList(address: String, shown: BySelector = By.text(LocalSource.FIRST_CHANNEL)) {
    openForm()
    typeAddress(address)
    device.pressDPadCenter()
    device.awaitScreen("the list", IMPORT_MS) { hasObject(shown) }
}

/**
 * Waits until the app has done what it does by itself after an import (classifying the channels, making the lists): its process has used
 * under [QUIET_TICKS] ticks of the processor (10 ms each) in each of the last [QUIET_MS], and at least [floorMs] have passed. Never
 * longer than [ceilingMs]: the measure then goes on, as after the fixed wait this replaces. Where the process cannot be read, the whole
 * [ceilingMs] is waited.
 */
internal fun MacrobenchmarkScope.awaitSettled(floorMs: Long, ceilingMs: Long) {
    val start = SystemClock.elapsedRealtime()
    var quietSince = start
    var last = processTicks()
    while (SystemClock.elapsedRealtime() - start < ceilingMs) {
        Thread.sleep(SAMPLE_MS)
        val now = processTicks()
        val now0 = SystemClock.elapsedRealtime()
        if (last == null || now == null || now - last >= QUIET_TICKS) quietSince = now0
        last = now
        if (last != null && now0 - start >= floorMs && now0 - quietSince >= QUIET_MS) return
    }
}

/** The processor time of the app so far, in ticks, or null when it is not running. */
private fun MacrobenchmarkScope.processTicks(): Long? {
    val pid = device.executeShellCommand("pidof $PACKAGE").trim().substringBefore(' ').toIntOrNull() ?: return null
    // After the name of the command, in brackets: state, then the fields 14 and 15 counted from 1, user and system time.
    val fields = device.executeShellCommand("cat /proc/$pid/stat").substringAfterLast(')').trim().split(' ')
    return fields.getOrNull(11)?.toLongOrNull()?.let { user -> fields.getOrNull(12)?.toLongOrNull()?.let { user + it } }
}

private const val SAMPLE_MS = 1_000L
private const val QUIET_MS = 10_000L
private const val QUIET_TICKS = 5L

/** The app from a first launch, on its form of sources: whatever another benchmark left is cleared. */
internal fun MacrobenchmarkScope.openForm() {
    device.executeShellCommand("pm clear $PACKAGE")
    openFirstForm()
}

/** The form of sources of an app never opened yet, its data left as they are. */
internal fun MacrobenchmarkScope.openFirstForm() {
    startActivityAndWait()
    // The device bench of the first launch comes before the form.
    device.awaitFocus("the type of source") { it.has(M3U_LINK) }
}

/** Types [address] in the form and puts the remote on Load, which a press of OK then takes. */
internal fun MacrobenchmarkScope.typeAddress(address: String) {
    device.press("the address field", UiDevice::pressDPadDown) { it.className == EDIT_TEXT }
    device.executeShellCommand("input text $address")
    device.awaitFocus("the address typed") { it.className == EDIT_TEXT && it.text.orEmpty().startsWith(address) }
    device.press("Load", UiDevice::pressDPadDown) { it.has(LOAD) }
}

/** What has the focus, deepest first: a screen of Compose marks the node and its parents. */
internal fun UiDevice.focused(): FocusedNode? =
    findObjects(By.focused(true)).lastOrNull()?.let { node ->
        runCatching { FocusedNode(node.className, node.text, node.findObjects(By.textContains("")).mapNotNull { it.text }) }.getOrNull()
    }

internal class FocusedNode(val className: String?, val text: String?, val texts: List<String>) {
    fun has(text: String) = this.text == text || text in texts
}

internal fun UiDevice.awaitFocus(what: String, isThere: (FocusedNode) -> Boolean) =
    awaitScreen(what, SCREEN_MS) { focused()?.let(isThere) == true }

/** Sends a key until the focus is where it leads, three times at most: a key the app was not ready for is lost. */
private fun UiDevice.press(what: String, key: UiDevice.() -> Boolean, isThere: (FocusedNode) -> Boolean) {
    repeat(KEY_ATTEMPTS) {
        key()
        if (awaitScreen(KEY_MS) { focused()?.let(isThere) == true }) return
    }
    awaitFocus(what, isThere)
}

internal fun UiDevice.awaitScreen(what: String, limitMs: Long, pollMs: Long = POLL_MS, isThere: UiDevice.() -> Boolean) {
    check(awaitScreen(limitMs, pollMs, isThere)) { "Not reached within $limitMs ms: $what; focus on ${focused()?.let { it.className + " " + it.texts }}" }
}

internal fun UiDevice.awaitScreen(limitMs: Long, pollMs: Long = POLL_MS, isThere: UiDevice.() -> Boolean): Boolean {
    val end = System.currentTimeMillis() + limitMs
    while (System.currentTimeMillis() < end) {
        if (isThere()) return true
        Thread.sleep(pollMs)
    }
    return isThere()
}

private const val M3U_LINK = "M3U link"
private const val LOAD = "Load"
private const val EDIT_TEXT = "android.widget.EditText"

// The first launch measures the device before it shows anything; the import reads the list and opens it.
private const val SCREEN_MS = 120_000L
private const val IMPORT_MS = 120_000L
private const val KEY_MS = 20_000L
private const val KEY_ATTEMPTS = 3
internal const val POLL_MS = 500L
