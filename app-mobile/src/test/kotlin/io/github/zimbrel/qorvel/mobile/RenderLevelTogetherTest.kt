package io.github.zimbrel.qorvel.mobile

import android.app.ActivityManager
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.performClick
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.device.RenderSetting
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The level of a powerful device, chosen in the settings while a channel of two qualities plays. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "en-rGB-w360dp-h1200dp", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class RenderLevelTogetherTest : OpenedAppTest() {
    private lateinit var sourceId: String

    override fun beforeTheProcess() =
        shadowOf(application.getSystemService(ActivityManager::class.java)).setMemoryInfo(ActivityManager.MemoryInfo().apply { totalMem = 8L shl 30 })

    override suspend fun SourceRegistry.addList(): String {
        val list = """
            #EXTM3U
            #EXTINF:-1 group-title="News",Mike
            http://stream.invalid/3
            #EXTINF:-1 group-title="News",Kilo 4K
            http://stream.invalid/1
            #EXTINF:-1 tvg-id="kilo.invalid" group-title="News",Kilo HD
            http://stream.invalid/2
        """.trimIndent() + "\n"
        server.enqueue(MockResponse.Builder().body(list).build())
        server.start()
        return add("List", null, SourceSecrets.M3u(server.url("/a.m3u").toString())).also { sourceId = it }
    }

    private fun press(text: String) {
        compose.onNode(hasText(text) and hasClickAction()).performClick()
        compose.waitForIdle()
    }

    /** The channel of two qualities, which is not the first of the list, plays. */
    private fun watchKilo() {
        watch()
        press("Kilo")
        waitFor("its first quality plays") { engine.state.value == PlaybackState.Playing && engine.item?.url == "http://stream.invalid/1" }
    }

    private fun openLevels() {
        goTo("Settings")
        press("Appearance")
        waitFor("the level the hardware gives") { "Automatic (Rich)" in words() }
        press("Visual effects")
        waitFor("it is the one in place") { compose.onAllNodes(hasText("Automatic (Rich)") and isSelected()).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun setting() = runBlocking { graph.data.renderSetting().first() }

    private fun firstQuality() =
        runBlocking { graph.data.effectiveList(ListGrouping.PROVIDER).first { it != null } }!!.channels.values.first { it.variants.size == 2 }.quality

    @Test
    fun whatPlaysGoesOnAsItIsAndTheNextStreamHasTheLevelChosen() {
        watchKilo()
        val its = engine
        val item = its.item
        val streams = its.preparations
        val channel = checkNotNull(graph.live.session).state.value.channel
        val logos = graph.logos.value
        val asked = server.requestCount
        assertEquals("4K", firstQuality())
        assertEquals(RenderLevel.RICH, graph.streamLevel)

        openLevels()
        press("Light")
        waitFor("it is chosen") { compose.onAllNodes(hasText("Light") and isSelected()).fetchSemanticsNodes().isNotEmpty() }
        waitFor("the light quality comes first") { firstQuality() == "HD" }
        waitFor("the logos are loaded within its budget") { graph.logos.value !== logos }
        goTo("TV")
        moment()
        assertEquals("one engine", 1, application.engines.size)
        assertEquals("no other stream", streams, its.preparations)
        assertSame(item, its.item)
        assertEquals(PlaybackState.Playing, its.state.value)
        assertEquals(channel, graph.live.session?.state?.value?.channel)
        assertEquals("its decoders are chosen as it goes", RenderLevel.RICH, graph.streamLevel)
        assertEquals("no provider hears of it", asked, server.requestCount)

        controller.pause().stop()
        controller.restart().resume()
        waitFor("it plays again") { engine !== its && engine.state.value == PlaybackState.Playing }
        assertEquals(RenderLevel.LIGHT, graph.streamLevel)
    }

    /** The guide covers the second quality alone: the line shows it, whichever plays. */
    private fun importGuide() = runBlocking {
        fun at(minutes: Long) = DateTimeFormatter.ofPattern("yyyyMMddHHmmss +0000").withZone(ZoneOffset.UTC).format(Instant.now().plusSeconds(minutes * 60))
        val guide = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tv>
              <channel id="kilo.invalid"><display-name>Station</display-name></channel>
              <programme start="${at(-60)}" stop="${at(120)}" channel="kilo.invalid"><title>Evening Crime</title><rating system="CSA"><value>-16</value></rating></programme>
            </tv>
        """.trimIndent()
        server.enqueue(MockResponse.Builder().body(guide).build())
        val id = graph.data.guides.await().add(server.url("/g.xml").toString())
        graph.data.guides.await().link(sourceId, id, GuideOrigin.MANUAL)
        graph.data.guideImporter.await().import(id)
    }

    private fun lines() = runBlocking { graph.data.liveGroups().first { it != null } }!!.flatMap { it.channels }

    @Test
    fun theLineOfTheChannelThatPlaysStaysItsOwnAsAnotherQualityLeadsIt() {
        importGuide()
        watchKilo()
        val channel = checkNotNull(graph.live.session).state.value.channel
        val streams = engine.preparations
        fun isTheSame(where: String) {
            goTo("TV")
            waitFor("$where: the line and the banner tell what is on") { words().count { "Evening Crime" in it } >= 2 }
            assertEquals(where, listOf(false, true), lines().map { it.has(channel) })
            assertEquals(where, "Kilo", graph.live.nameOf(channel))
            assertEquals("$where: its rating", 16, runBlocking { graph.data.rated(channel, null).first { !it.isAwaited } }.age)
            assertEquals(where, channel to streams, graph.live.session?.state?.value?.channel to engine.preparations)
        }
        isTheSame("at first")
        listOf(RenderSetting.LIGHT to "HD", RenderSetting.AUTOMATIC to "4K").forEach { (level, quality) ->
            assertEquals(SettingEnd.DONE, runBlocking { graph.data.chooseRendering(level).await() })
            waitFor("$quality comes first") { firstQuality() == quality }
            isTheSame("$quality first")
            // The programme is that of the line for the other screens too.
            goTo("Guide")
            waitFor("$quality first: the guide names what plays") { words().any { "Evening Crime" in it } && words().any { "Kilo" in it } }
        }
        assertEquals("one engine", 1, application.engines.size)
    }

    /** Closed on the 4K one: its line is found again, by the quality that leads it since. */
    @Test
    fun openedAgainAfterTheLevelChangedItPlaysTheQualityThatLeads() {
        watchKilo()
        val channel = checkNotNull(graph.live.session).state.value.channel
        keepsAsWatched(channel)
        assertEquals(SettingEnd.DONE, runBlocking { graph.data.chooseRendering(RenderSetting.LIGHT).await() })
        waitFor("the light quality comes first") { firstQuality() == "HD" }
        val engines = application.engines.size
        openOnceKilled()
        waitFor("it plays") { application.engines.size > engines && engine.state.value == PlaybackState.Playing }
        assertEquals("http://stream.invalid/2", engine.item?.url)
    }

    @Test
    fun aChildIsAskedForThePin() {
        runBlocking {
            val viewers = graph.data.viewers
            assertTrue(viewers.source.create("Tim", checkNotNull(Pin.of("1379")), null).await().isMade)
            assertTrue(viewers.use(viewers.all.first { it.size == 2 }.single { it.isChild }.id).await())
        }
        watch()
        openLevels()
        press("Light")
        waitFor("it is asked for") { isAsked("The PIN of this profile") }
        moment()
        assertEquals("nothing changes before it", RenderSetting.AUTOMATIC, setting())
        typePin("1379")
        waitFor("it is kept") { setting() == RenderSetting.LIGHT }
        assertEquals(1, engine.preparations)
    }
}
