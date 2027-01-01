package io.github.zimbrel.qorvel.ui

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.core.device.EngineChoiceStore
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.organize.Unlocked
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.SourceChange
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer

/** What reads each channel, as the app keeps it: for the device and for a whole line. Fictive values only. */
class EngineChoiceDataTest {
    private val server = MockWebServer().apply { enqueue(MockResponse.Builder().body(LIST).build()); start() }
    private val support = TestAppData()
    private val data get() = support.data
    private lateinit var sourceId: String

    /** The two qualities of a line, the one that leads it first, and a channel alone. */
    private lateinit var kilo: List<Channel>
    private lateinit var mike: Channel

    @AfterTest
    fun stop() {
        support.close()
        server.close()
    }

    private fun test(body: suspend () -> Unit) = runBlocking {
        withTimeout(60_000) {
            sourceId = data.sources.await().add("List", null, SourceSecrets.M3u(server.url("/a.m3u").toString()))
            data.importer.await().import(sourceId)
            val list = data.effectiveList(ListGrouping.PROVIDER).first { list -> list != null && list.channels.values.any { it.variants.size == 2 } }!!
            val (lead, line) = list.channels.entries.first { it.value.variants.size == 2 }
            kilo = (listOf(lead) + line.variants.map { it.channel }).distinct()
            mike = list.channels.entries.first { it.value.name == "Mike" }.key
            assertEquals(2, kilo.size)
            body()
        }
    }

    private suspend fun kept(of: AppData = data) = EngineChoiceStore(DeviceSettingStore(of.database.await(), of.clock)).all()

    private fun toLibVlc(channel: Channel = kilo.first()) = OrganizeGesture.ChooseEngine(listOf(channel), EngineChoice.LIBVLC)

    @Test
    fun aChoiceIsForAllTheQualitiesOfTheLineAndHoldsAtTheNextLaunch() = test {
        assertEquals(EngineChoice.AUTOMATIC, data.engines.engineOf(kilo.first()).first())
        assertEquals(GestureEnd.Done, data.organize(toLibVlc()).await())
        kilo.forEach { assertEquals(EngineChoice.LIBVLC, data.engines.engineOf(it).first()) }
        assertEquals(EngineChoice.AUTOMATIC, data.engines.engineOf(mike).first())

        data.close()
        TestAppData(former = support).use { next ->
            next.data.database.await()
            assertEquals(kilo.associateWith { EngineChoice.LIBVLC }, next.data.engines.chosen.value, "read by the time the database is open")
            assertEquals(GestureEnd.Done, next.data.organize(OrganizeGesture.ChooseEngine(listOf(kilo.first()), EngineChoice.AUTOMATIC)).await())
            assertEquals(emptyMap(), next.data.engines.chosen.value)
            assertEquals(emptyMap(), kept(next.data))
        }
    }

    /** Chosen while it was alone, its line having got a better quality since, which leads it. */
    @Test
    fun aQualityThatJoinedTheLineSinceIsReadAsTheOthers() = test {
        EngineChoiceStore(DeviceSettingStore(data.database.await(), data.clock)).save(listOf(kilo.last()), EngineChoice.LIBVLC)
        data.close()
        TestAppData(former = support).use { next ->
            next.data.database.await()
            assertEquals(EngineChoice.LIBVLC, next.data.engines.engineOf(kilo.first()).first())
            assertEquals(EngineChoice.AUTOMATIC, next.data.engines.engineOf(mike).first())
        }
    }

    @Test
    fun theChoicesGoWithTheirSource() = test {
        data.organize(toLibVlc()).await()
        assertEquals(kilo.toSet(), kept().keys)
        assertEquals(SettingEnd.DONE, data.sourceManager.changeSource(sourceId, SourceChange.Delete, null).await())
        assertEquals(emptyMap(), kept())
        assertEquals(emptyMap(), data.engines.chosen.value)
    }

    /** As every setting of the device; but to have the channel it watches play, a child needs nobody. */
    @Test
    fun aChildGivesThePinInTheMenuAndNotOverTheChannel() = test {
        assertTrue(data.viewers.source.create("Child", PIN, null).await().isMade)
        val child = data.viewers.all.first().single { it.isChild }.id
        assertTrue(data.viewers.use(child).await())
        assertEquals(GestureEnd.Locked, data.organize(toLibVlc()).await())
        assertEquals(emptyMap(), data.engines.chosen.value)
        assertEquals(emptyMap(), kept())
        val pass = (data.viewers.pin(child).attempt(PIN) as PinAttempt.Right).pass
        assertEquals(GestureEnd.Done, data.organize(Unlocked(toLibVlc(), pass)).await())
        assertEquals(EngineChoice.LIBVLC, data.engines.choiceOf(kilo.first()).first())

        data.useLibVlc(mike).join()
        assertEquals(EngineChoice.LIBVLC, data.engines.choiceOf(mike).first())
    }

    /** libVLC would ask the proxy for the address of this device; the choice stays for when there is none. */
    @Test
    fun behindAProxyMedia3ReadsWhatLibVlcWasChosenFor() = test {
        data.organize(toLibVlc()).await()
        System.setProperty("http.proxyHost", "proxy.invalid")
        try {
            assertEquals(EngineChoice.MEDIA3, data.engines.engineOf(kilo.first()).first())
            assertEquals(EngineChoice.LIBVLC, data.engines.choiceOf(kilo.first()).first())
        } finally {
            System.clearProperty("http.proxyHost")
        }
    }

    private companion object {
        val PIN = checkNotNull(Pin.of("1379"))
        val LIST = """
            #EXTM3U
            #EXTINF:-1 group-title="News",Kilo HD
            http://s.invalid/1
            #EXTINF:-1 group-title="News",Kilo SD
            http://s.invalid/2
            #EXTINF:-1 group-title="News",Mike
            http://s.invalid/3
        """.trimIndent() + "\n"
    }
}
