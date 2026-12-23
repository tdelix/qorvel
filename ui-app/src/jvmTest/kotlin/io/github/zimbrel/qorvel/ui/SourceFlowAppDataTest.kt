package io.github.zimbrel.qorvel.ui

import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.sources.InvalidEntry
import io.github.zimbrel.qorvel.tv.sources.SourceFailure
import io.github.zimbrel.qorvel.tv.sources.SourceField
import io.github.zimbrel.qorvel.tv.sources.SourceState
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest

/** The form of the sources over the desktop data and a local provider: what the phone's screen does when its buttons are pressed. */
class SourceFlowAppDataTest {
    private val server = MockWebServer()
    private val asked = CopyOnWriteArrayList<String>()
    private val support = TestAppData()
    private val flow get() = support.data.sourceFlow

    @BeforeTest
    fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                asked += request.url.encodedPath
                return MockResponse.Builder().body("#EXTM3U\n#EXTINF:-1,Alpha\nhttp://s.invalid/1\n#EXTINF:-1,Beta\nhttp://s.invalid/2\n").build()
            }
        }
        server.start()
    }

    @AfterTest
    fun stop() {
        support.close()
        server.close()
    }

    private fun test(body: suspend () -> Unit) = runBlocking { withTimeout(60_000) { body() } }

    private suspend fun editing(): SourceState.Editing {
        flow.start("")
        return withTimeoutState { it is SourceState.Editing && it.progress == null } as SourceState.Editing
    }

    private suspend fun withTimeoutState(condition: (SourceState) -> Boolean): SourceState {
        repeat(400) {
            flow.state.value.takeIf(condition)?.let { return it }
            delay(50)
        }
        error("never: ${flow.state.value}")
    }

    private fun type(editing: SourceState.Editing, field: SourceField, text: String) = editing.form[field].setTextAndPlaceCursorAtEnd(text)

    @Test
    fun aListIsAddedAndItsSourceShown() = test {
        val form = editing()
        type(form, SourceField.LIST_URL, server.url("/list.m3u").toString())
        flow.submit()

        val shown = withTimeoutState { it is SourceState.Watching } as SourceState.Watching
        assertEquals(listOf("/list.m3u"), asked.toList())
        assertEquals(2, support.data.channels.await().names(shown.source.id).size)
        assertTrue(support.data.sources.await().all().size == 1)
    }

    @Test
    fun aMissingFieldIsSaidAndNothingIsAsked() = test {
        val form = editing()
        flow.submit()

        val again = withTimeoutState { it is SourceState.Editing && it.failure != null } as SourceState.Editing
        val failure = again.failure
        assertIs<SourceFailure.Failed>(failure)
        assertIs<InvalidEntry>(failure.cause)
        assertEquals(emptyList(), asked.toList())
        assertEquals(form.form, again.form)
    }

    @Test
    fun anAddressWithoutAnAnswerIsSaidAndTheEntryIsKept() = test {
        val form = editing()
        val dead = "http://127.0.0.1:1/list.m3u"
        type(form, SourceField.LIST_URL, dead)
        type(form, SourceField.NAME, "Salon")
        flow.submit()

        val again = withTimeoutState { it is SourceState.Editing && it.failure != null } as SourceState.Editing
        assertIs<NetException>((again.failure as SourceFailure.Failed).cause)
        assertEquals(dead, again.form[SourceField.LIST_URL].text.toString())
        assertEquals("Salon", again.form[SourceField.NAME].text.toString())
        assertEquals(0, support.data.sources.await().all().size)
    }

    @Test
    fun noAddressIsWrittenInTheLogs() = test {
        val form = editing()
        val dead = "http://user:hunter2@127.0.0.1:1/list.m3u"
        type(form, SourceField.LIST_URL, dead)
        flow.submit()
        withTimeoutState { it is SourceState.Editing && it.failure != null }

        val written = synchronized(support.warnings) { support.warnings.joinToString("\n") }
        assertTrue(!written.contains("hunter2") && !written.contains("127.0.0.1"), written)
    }
}
