package io.github.zimbrel.qorvel.ui

import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.device.RenderSetting
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer

/** The level of the device, as the app keeps it, and the order it plays the qualities of a channel in. Fictive values only. */
class RenderLevelDataTest {
    private val server = MockWebServer().apply { enqueue(MockResponse.Builder().body(LIST).build()); start() }
    private val support = TestAppData(automaticLevel = RenderLevel.RICH)
    private val data get() = support.data

    @AfterTest
    fun stop() {
        support.close()
        server.close()
    }

    private fun test(body: suspend () -> Unit) = runBlocking { withTimeout(60_000) { body() } }

    private suspend fun importList() {
        data.importer.await().import(data.sources.await().add("List", null, SourceSecrets.M3u(server.url("/a.m3u").toString())))
    }

    /** Waits until the line of two qualities plays [quality] first. */
    private suspend fun leads(quality: String, of: AppData = data) = withTimeout(20_000) {
        of.effectiveList(ListGrouping.PROVIDER).first { list -> list?.channels?.values?.firstOrNull { it.variants.size == 2 }?.variants?.first()?.quality == quality }
    }

    @Test
    fun itIsThatOfTheHardwareUntilOneIsChosenWhichHoldsAtTheNextLaunch() = test {
        assertEquals(RenderSetting.AUTOMATIC to RenderLevel.RICH, data.renderSetting().first() to data.renderLevel().first())
        assertEquals(SettingEnd.DONE, data.chooseRendering(RenderSetting.STANDARD).await())
        assertEquals(RenderSetting.STANDARD to RenderLevel.STANDARD, data.renderSetting().first() to data.renderLevel().first())
        data.close()
        TestAppData(former = support, automaticLevel = RenderLevel.LIGHT).use { next ->
            assertEquals(RenderLevel.STANDARD, next.data.renderLevel().first(), "over that of the hardware")
            assertEquals(SettingEnd.DONE, next.data.chooseRendering(RenderSetting.AUTOMATIC).await())
            assertEquals(RenderLevel.LIGHT, next.data.renderLevel().first())
        }
    }

    @Test
    fun theLightLevelPlaysTheHeavyQualityLastAndTheOthersAsBefore() = test {
        importList()
        leads("4K")
        val asked = server.requestCount
        assertEquals(SettingEnd.DONE, data.chooseRendering(RenderSetting.LIGHT).await())
        leads("HD")
        assertEquals(SettingEnd.DONE, data.chooseRendering(RenderSetting.AUTOMATIC).await())
        leads("4K")
        assertEquals(asked, server.requestCount, "no provider hears of it")
    }

    @Test
    fun aLightDevicePlaysItLastWithoutAnyChoice() = test {
        importList()
        leads("4K")
        data.close()
        TestAppData(former = support, automaticLevel = RenderLevel.LIGHT).use { leads("HD", it.data) }
    }

    /** As every setting of the device. */
    @Test
    fun aChildGivesThePin() = test {
        assertTrue(data.viewers.source.create("Child", PIN, null).await().isMade)
        val child = data.viewers.all.first().single { it.isChild }.id
        assertTrue(data.viewers.use(child).await())
        assertEquals(SettingEnd.LOCKED, data.chooseRendering(RenderSetting.LIGHT).await())
        assertEquals(RenderSetting.AUTOMATIC, data.renderSetting().first())
        val pass = (data.viewers.pin(child).attempt(PIN) as PinAttempt.Right).pass
        assertEquals(SettingEnd.DONE, data.chooseRendering(RenderSetting.LIGHT, pass).await())
        assertEquals(RenderLevel.LIGHT, data.renderLevel().first())
    }

    private companion object {
        val PIN = checkNotNull(Pin.of("1379"))
        val LIST = """
            #EXTM3U
            #EXTINF:-1 group-title="News",Kilo 4K
            http://s.invalid/1
            #EXTINF:-1 group-title="News",Kilo HD
            http://s.invalid/2
            #EXTINF:-1 group-title="News",Mike
            http://s.invalid/3
        """.trimIndent() + "\n"
    }
}
