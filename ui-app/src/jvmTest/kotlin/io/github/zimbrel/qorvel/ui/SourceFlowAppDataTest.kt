package io.github.zimbrel.qorvel.ui

import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.db.SourceStore
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.refresh.ImportResult
import io.github.zimbrel.qorvel.core.refresh.SourceSetup
import io.github.zimbrel.qorvel.core.sources.InvalidEntry
import io.github.zimbrel.qorvel.core.sources.SourceReaders
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.sources.DataFailure
import io.github.zimbrel.qorvel.tv.sources.SourceFailure
import io.github.zimbrel.qorvel.tv.sources.SourceField
import io.github.zimbrel.qorvel.tv.sources.SourceFlow
import io.github.zimbrel.qorvel.tv.sources.SourceParts
import io.github.zimbrel.qorvel.tv.sources.SourceProgress
import io.github.zimbrel.qorvel.tv.sources.SourceState
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import kotlin.coroutines.CoroutineContext
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.io.files.Path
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
        var last = flow.state.value
        if (!comes({ delay(50) }) { last = flow.state.value; condition(last) }) error("never: $last")
        return last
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

    /** What is told of a saved list once it is given [address], cancelled as it is about to be written when [isCancelled]. */
    private suspend fun toldOf(address: String, isCancelled: Boolean = false): List<String> {
        val data = support.data
        val id = data.sources.await().add("Salon", null, SourceSecrets.M3u(server.url("/list.m3u").toString()))
        val told = CopyOnWriteArrayList<String>()
        var flow: SourceFlow? = null
        var stops = false
        val io = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                if (stops) flow?.cancel()
                Dispatchers.IO.dispatch(context, block)
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val readers = SourceReaders(data.net, Path(support.folder.path), support.clock, Dispatchers.IO)
        val registry = SourceRegistry(SourceStore(data.database.await(), support.clock), data.vault.await(), io)
        val parts = SourceParts(
            registry, SourceSetup(registry, readers), data.importer.await(), data.channels.await(), data.movies.await(), data.series.await(),
            readers, memoryOnly = false,
        )
        flow = SourceFlow(scope, { DataFailure.OTHER }, onChanged = { told += if (it == id) "it" else "another" }) { parts }
        try {
            // On its channels first: nothing is asked of a flow that has not opened.
            flow.start("")
            flow.state.first { it is SourceState.Watching }
            flow.renew(id)
            val form = flow.state.first { it is SourceState.Editing && it.progress == null && it.form.renewed?.id == id } as SourceState.Editing
            type(form, SourceField.LIST_URL, address)
            stops = isCancelled
            flow.submit()
            flow.state.first { it is SourceState.Watching || it is SourceState.Editing && it.progress == null && (it.failure != null || stops) }
        } finally {
            scope.cancel()
        }
        return told
    }

    @Test
    fun aSourceWhoseAddressIsKeptIsToldOfOnce() = test {
        assertEquals(listOf("it"), toldOf(server.url("/other.m3u").toString()))
    }

    /** What plays of it stays as it was, a portal's session with it. */
    @Test
    fun aSourceWhoseNewAddressIsRefusedIsNotToldOf() = test {
        assertEquals(emptyList(), toldOf("not an address"))
    }

    @Test
    fun aSourceWhoseChangeIsCancelledIsToldOfAsItMayBeWritten() = test {
        assertEquals(listOf("it"), toldOf(server.url("/other.m3u").toString(), isCancelled = true))
    }

    /** A television imports the sources of its household by itself, the one that is opened too: the account and the list are two connections. */
    @Test
    fun theAccountIsNotAskedForBesideAnImportThatBegins() = test {
        val answered = CountDownLatch(1)
        val questions = CopyOnWriteArrayList<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val action = request.url.queryParameter("action") ?: "account"
                questions += action
                if (action == "account" && questions.size == 1) answered.await()
                val body = when (action) {
                    "account" -> """{"user_info":{"auth":1,"status":"Active"}}"""
                    "get_live_categories" -> """[{"category_id":"1","category_name":"Fictive"}]"""
                    "get_live_streams" -> """[{"num":1,"name":"Alpha","stream_id":1,"category_id":"1"}]"""
                    else -> "[]"
                }
                return MockResponse.Builder().body(body).build()
            }
        }
        val address = SourceAddress("${server.hostName}:${server.port}")
        val id = support.data.sources.await().add("Panel", address, SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        try {
            flow.start("")
            assertTrue(comes({ delay(50) }) { questions.isNotEmpty() })
            coroutineScope {
                val import = async { support.data.importer.await().import(id) }
                delay(500)
                assertEquals(listOf("account"), questions.toList())
                assertEquals(SourceProgress.Checking, (flow.state.value as SourceState.Editing).progress)
                answered.countDown()
                assertEquals(ImportResult.Unchanged, import.await(), "the list that came meanwhile does")
            }
            withTimeoutState { it is SourceState.Watching }
            assertEquals(1, questions.count { it == "get_live_streams" })
        } finally {
            answered.countDown()
        }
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
