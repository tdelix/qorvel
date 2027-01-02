package io.github.zimbrel.qorvel.mobile

import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.organize.SameGesture
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.ui.live.played
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A channel of another source that may take over, but not for everyone who watches: for adults, or above the cap of the profile. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w360dp-h740dp", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class UnfitStandInTogetherTest : OpenedAppTest() {
    private val viewers get() = graph.data.viewers
    private lateinit var other: Channel

    /** A second source, whose channel in [group] is said to be the first one of the first source. */
    private fun link(group: String) = runBlocking {
        val data = graph.data
        val first = data.sources.await().all().single().id
        server.enqueue(MockResponse.Builder().body("#EXTM3U\n#EXTINF:-1 tvg-id=\"evening.invalid\" group-title=\"$group\",Channel 1\nhttp://other.invalid/1\n").build())
        val second = data.sources.await().add("Travel", null, SourceSecrets.M3u(server.url("/b.m3u").toString()))
        data.importer.await().import(second)
        suspend fun channelOf(source: String) = Channel(source, data.channels.await().names(source).first { it.name == "Channel 1" }.key)
        other = channelOf(second)
        data.organize(SameGesture.Take(listOf(channelOf(first), other), "Channel 1")).await()
        assertEquals("they are one", 1, data.overlayEditor.await().profile(viewers.all.first().first().id).variants.all().size)
    }

    private fun useAChild(cap: Int? = null) = runBlocking {
        assertTrue(viewers.source.create("Tim", PIN, null).await().isMade)
        val child = viewers.all.first().single { it.isChild }.id
        if (cap != null) assertTrue(viewers.source.cap(child, cap, null).await())
        assertTrue(viewers.use(child).await())
    }

    /** The other source has a programme of now meant to be seen from 16 on. */
    private fun rateTheOther() = runBlocking {
        fun at(minutes: Long) = DateTimeFormatter.ofPattern("yyyyMMddHHmmss +0000").withZone(ZoneOffset.UTC).format(Instant.now().plusSeconds(minutes * 60))
        val guide = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tv>
              <channel id="evening.invalid"><display-name>Station</display-name></channel>
              <programme start="${at(-60)}" stop="${at(120)}" channel="evening.invalid"><title>Evening Crime</title><rating system="CSA"><value>-16</value></rating></programme>
            </tv>
        """.trimIndent()
        server.enqueue(MockResponse.Builder().body(guide).build())
        val id = graph.data.guides.await().add(server.url("/g.xml").toString())
        graph.data.guides.await().link(other.sourceId, id, GuideOrigin.MANUAL)
        graph.data.guideImporter.await().import(id)
    }

    @Test
    fun anAdultOneDoesNotTakeOverForAChild() {
        link("Adult XXX")
        useAChild()
        watch()
        assertEquals("http://stream.invalid/1", engine.item?.url)
        engine.fail(PlaybackError.NETWORK)
        waitFor("its own source is tried again") { engine.preparations == 2 && engine.state.value == PlaybackState.Playing }
        assertEquals("http://stream.invalid/1", engine.item?.url)
        moment()
        engine.fail(PlaybackError.NETWORK, httpStatus = 403)
        waitFor("nothing else is tried") { graph.live.session?.playback?.value is LivePlayback.Failed }
        moment()
        assertEquals(2, engine.preparations)
        assertNull(graph.live.session!!.state.value.variant)
    }

    @Test
    fun oneAboveTheCapDoesNotPlayForAChild() {
        link("News")
        rateTheOther()
        useAChild(cap = 12)
        watch()
        engine.fail(PlaybackError.NETWORK)
        waitFor("it is blocked, or plays") { graph.live.session?.playback?.value.let { it is LivePlayback.Blocked || it == LivePlayback.Playing && engine.preparations > 1 } }
        moment()
        assertEquals("the rating of the other one", 16, (graph.live.session?.playback?.value as? LivePlayback.Blocked)?.age)
        assertEquals("the other source is not asked", 1, engine.preparations)
        assertEquals("http://stream.invalid/1", engine.item?.url)
        assertTrue("${words()}", "Enter the PIN" in words())
    }

    /** The line itself is an ordinary one. */
    @Test
    fun anAdultOneThePinOpenedDoesNotStayOverTheOtherApps() {
        link("Adult XXX")
        runBlocking { viewers.showAdults(checkNotNull(viewers.createPin(PIN).await())) }
        watch()
        waitFor("the line is an ordinary one") { graph.mayStayOver.value == graph.live.last && graph.live.last != null }
        engine.fail(PlaybackError.NETWORK)
        waitFor("the other one plays") { graph.live.session?.state?.value?.played == other && engine.state.value == PlaybackState.Playing }
        waitFor("it is known as one for adults") { graph.mayStayOver.value == null }
        moment()
        assertNull(graph.mayStayOver.value)
        assertTrue(graph.showsWhatThePinOpened.value)
    }

    private companion object {
        val PIN = checkNotNull(Pin.of("1379"))
    }
}
