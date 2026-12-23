package io.github.zimbrel.qorvel.benchmark

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import io.github.zimbrel.qorvel.teststreams.serveStreams
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest
import java.io.Closeable

/** The package of the app measured: the benchmark build of app-tv. */
internal const val PACKAGE = "io.github.zimbrel.qorvel"

/**
 * The list of the test streams, a blue channel over HLS and a red one over TS, and [longListAddress], served from the
 * benchmark's own process: the app reaches them at 127.0.0.1 on the same device. Never a real source.
 */
internal class LocalSource : Closeable {
    private val server = serveStreams(0).also { server ->
        val streams = server.dispatcher
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.url.encodedPath == LONG_LIST) MockResponse(body = longList("http://${request.headers["Host"]}")) else streams.dispatch(request)
        }
    }

    val listAddress: String = "http://127.0.0.1:${server.port}/list.m3u"

    /** 10 000 fictive channels as a large provider delivers them, some 7 000 lines once their qualities are one. */
    val longListAddress: String = "http://127.0.0.1:${server.port}$LONG_LIST"

    override fun close() = server.close()

    internal companion object {
        /** The first channel of the list, on the first line of the list screen. */
        const val FIRST_CHANNEL = "Blue channel"

        /** What every channel of the long list is called by, once the app took its country and its quality off. */
        const val LONG_LIST_NAME = "Bench "

        private const val LONG_LIST = "/long.m3u"
        private val COUNTRIES = listOf("FR", "BE", "CH", "DE", "ES", "IT", "UK", "NL", "PT", "PL")
        private val THEMES = listOf("Sport", "News", "Movies", "Kids", "Music", "Documentary", "Series", "Cooking", "Travel", "Science")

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
    // Whatever another benchmark left: the first launch shows the form.
    device.executeShellCommand("pm clear $PACKAGE")
    startActivityAndWait()
    // The device bench of the first launch comes before the form.
    device.awaitFocus("the type of source") { it.has(M3U_LINK) }
    device.press("the address field", UiDevice::pressDPadDown) { it.className == EDIT_TEXT }
    device.executeShellCommand("input text $address")
    device.awaitFocus("the address typed") { it.className == EDIT_TEXT && it.text.orEmpty().startsWith(address) }
    device.press("Load", UiDevice::pressDPadDown) { it.has(LOAD) }
    device.pressDPadCenter()
    device.awaitScreen("the list", IMPORT_MS) { hasObject(shown) }
}

/** What has the focus, deepest first: a screen of Compose marks the node and its parents. */
private fun UiDevice.focused(): FocusedNode? =
    findObjects(By.focused(true)).lastOrNull()?.let { node ->
        runCatching { FocusedNode(node.className, node.text, node.findObjects(By.textContains("")).mapNotNull { it.text }) }.getOrNull()
    }

private class FocusedNode(val className: String?, val text: String?, val texts: List<String>) {
    fun has(text: String) = this.text == text || text in texts
}

private fun UiDevice.awaitFocus(what: String, isThere: (FocusedNode) -> Boolean) =
    awaitScreen(what, SCREEN_MS) { focused()?.let(isThere) == true }

/** Sends a key until the focus is where it leads, three times at most: a key the app was not ready for is lost. */
private fun UiDevice.press(what: String, key: UiDevice.() -> Boolean, isThere: (FocusedNode) -> Boolean) {
    repeat(KEY_ATTEMPTS) {
        key()
        if (awaitScreen(KEY_MS) { focused()?.let(isThere) == true }) return
    }
    awaitFocus(what, isThere)
}

internal fun UiDevice.awaitScreen(what: String, limitMs: Long, isThere: UiDevice.() -> Boolean) {
    check(awaitScreen(limitMs, isThere)) { "Not reached within $limitMs ms: $what; focus on ${focused()?.let { it.className + " " + it.texts }}" }
}

private fun UiDevice.awaitScreen(limitMs: Long, isThere: UiDevice.() -> Boolean): Boolean {
    val end = System.currentTimeMillis() + limitMs
    while (System.currentTimeMillis() < end) {
        if (isThere()) return true
        Thread.sleep(POLL_MS)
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
private const val POLL_MS = 500L
