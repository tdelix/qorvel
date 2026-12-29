package io.github.zimbrel.qorvel.mobile

import io.github.zimbrel.qorvel.tv.player.PlaybackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the app comes back to once it was left, or closed by the system. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w360dp-h740dp", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class LastChannelTogetherTest : OpenedAppTest() {
    private fun channel(name: String) = graph.live.names.entries.first { it.value == name }.key

    private fun plays(address: String) = engine.state.value == PlaybackState.Playing && engine.item?.url == "http://stream.invalid/$address"

    @Test
    fun theLastChannelWatchedPlaysOnceTheSystemClosedTheApp() {
        watch()
        val group = (1..3).map { channel("Channel $it") }
        graph.watch(group[2], group)
        waitFor("it plays") { plays("3") }
        keepsAsWatched(group[2])
        // Only passed by, on the way to nothing.
        graph.watch(group[1], group)
        waitFor("it plays") { plays("2") }

        val engines = application.engines.size
        openOnceKilled()
        waitFor("a channel plays") { application.engines.size > engines && engine.state.value == PlaybackState.Playing }
        assertTrue("the last one watched: ${engine.item?.url}", plays("3"))
        assertEquals("no other was opened before it", 1 to 1, application.engines.size - engines to engine.preparations)
    }

    /** The TV says it the same way. */
    @Test
    fun aPausedChannelIsSaidSoOnceTheAppIsBackAndPlaysAsAsked() {
        watch()
        graph.live.session!!.togglePause()
        controller.pause().stop()
        controller.restart().resume()
        waitFor("it is said") { "Paused" in words() }
        moment()
        assertEquals("nothing was opened for it", 0, engine.preparations)
        assertTrue("${words()}", "Play" in words() && words().none { it.startsWith("Loading") })
        graph.live.session!!.togglePause()
        waitFor("it plays") { plays("1") }
    }
}
