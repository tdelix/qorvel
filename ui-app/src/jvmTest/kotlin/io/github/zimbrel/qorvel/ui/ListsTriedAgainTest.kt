package io.github.zimbrel.qorvel.ui

import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer

/** The lists and the classification that failed, once: nothing that changes asks for them, the return of the viewer does. Fictive values only. */
class ListsTriedAgainTest {
    private val front = MutableStateFlow(true)
    private val support = TestAppData(inFront = front)
    private val data get() = support.data
    private val server = MockWebServer().apply {
        enqueue(MockResponse.Builder().body("#EXTM3U\n#EXTINF:-1 group-title=\"FR | Sport\",Alpha\nhttp://s.invalid/1\n").build())
        start()
    }

    @AfterTest
    fun stop() {
        support.close()
        server.close()
    }

    /** The channel, once the list has it as [isMade] says; null when it does not in a while. */
    private suspend fun shown(isMade: (LiveChannel) -> Boolean) = withTimeoutOrNull(5_000) { data.liveGroups().first { groups -> groups.orEmpty().any { it.channels.any(isMade) } } }

    private fun failedThenBack(statement: String, isMade: (LiveChannel) -> Boolean) = runBlocking {
        withTimeout(60_000) {
            data.importer.await().import(data.sources.await().add("List", null, SourceSecrets.M3u(server.url("/a.m3u").toString())))
            val refusals = AtomicInteger()
            support.refuses = { sql -> (statement in sql).also { if (it) refusals.incrementAndGet() } }
            assertNull(shown(isMade), "refused")
            while (refusals.get() == 0) delay(20)
            support.refuses = { false }
            assertNull(shown(isMade), "nothing asks for it")
            front.value = false
            delay(200)
            front.value = true
            assertNotNull(shown(isMade), "the viewer is back")
            assertEquals(1, server.requestCount, "no provider is asked for it")
        }
    }

    @Test
    fun aListThatCouldNotBeMadeIsMadeOnceTheAppIsBack() = failedThenBack("INSERT INTO effective_channel") { true }

    @Test
    fun channelsThatCouldNotBeClassifiedAreOnceTheAppIsBack() = failedThenBack("UPDATE channel SET country") { it.place?.country == "FR" }
}
