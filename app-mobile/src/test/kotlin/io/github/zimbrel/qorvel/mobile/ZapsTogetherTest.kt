package io.github.zimbrel.qorvel.mobile

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectiveList
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.ui.live.Touch
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The next and the previous channels, on every screen, as a key asks for them: those of the group the channel was launched from. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w360dp-h740dp", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class ZapsTogetherTest : OpenedAppTest() {
    @Volatile
    private var delivered = (1..6).toList()
    private lateinit var source: String

    /** Six channels of one group, an adult one after them; no known channel has their names, or the list would put it with its country. */
    override suspend fun SourceRegistry.addList(): String {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse.Builder().body(
                delivered.joinToString("\n", "#EXTM3U\n", "\n") { "#EXTINF:-1 group-title=\"News\",Lumo $it\nhttp://stream.invalid/$it" } +
                    "#EXTINF:-1 group-title=\"News\",Night XXX\nhttp://stream.invalid/9\n",
            ).build()
        }
        server.start()
        return add("List", null, SourceSecrets.M3u(server.url("/a.m3u").toString())).also { source = it }
    }

    private fun named(name: String): Channel = runBlocking {
        graph.data.effectiveList(ListGrouping.COUNTRY).first { !it?.groups.isNullOrEmpty() }!!.channels.entries.single { it.value.name == name }.key
    }

    /** The second, the fourth and the fifth channels are the favourites. */
    private fun chooseFavourites() = runBlocking {
        val channels = listOf(2, 4, 5).map { named("Lumo $it") }
        val found = graph.data.effectiveLists.await().delivered(channels)
        graph.data.overlayEditor.await().profile(graph.data.profileId()).addFavourites(channels.map(found::getValue))
    }.also { awaitList { list -> list.groups.any { it.container == OrderContainer.Favourites && it.channels.size == 3 } } }

    private fun awaitList(isReached: (EffectiveList) -> Boolean) = runBlocking {
        var last = ""
        withTimeoutOrNull(20_000) {
            graph.data.effectiveList(ListGrouping.COUNTRY).filterNotNull().first { list -> last = list.groups.joinToString { "${it.key} ${it.channels.size}" }; isReached(list) }
        } ?: throw AssertionError("the list never came: $last")
    }

    private fun assertPlays(number: Int, where: String) {
        waitFor("$where: plays") { engine.state.value == PlaybackState.Playing && engine.item != null }
        // What follows from the channel that plays has the time to.
        moment()
        assertEquals(where, "http://stream.invalid/$number", engine.item?.url)
        assertEquals("$where: engines", 1, application.engines.size)
    }

    private fun zap(forward: Boolean, number: Int, where: String) {
        val before = engine.preparations
        graph.live.session!!.zap(forward)
        assertPlays(number, where)
        assertEquals("$where: one stream after the other", before + 1, engine.preparations)
    }

    private val playsIt = SemanticsMatcher("it plays the channel") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "Watch" }

    private fun chooseInGuide(group: String) {
        compose.onNode(hasContentDescription(", ", substring = true) and hasContentDescription("Group", substring = true)).performClick()
        compose.waitForIdle()
        compose.onNode(hasText(group, substring = true) and isSelectable() and hasClickAction()).performClick()
        compose.waitForIdle()
    }

    private fun launchInGuide(number: Int) {
        waitFor("its line") { passes(); compose.onAllNodes(hasText("Lumo $number", substring = true) and playsIt).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText("Lumo $number", substring = true) and playsIt).performClick()
        assertPlays(number, "launched from the guide")
    }

    private fun openInList(group: String) {
        waitFor("the list") { compose.onAllNodes(hasScrollToNodeAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(group, substring = true))
        waitFor("the group $group") { compose.onAllNodes(hasText(group, substring = true) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        // Unless it opened already, for the channel that plays.
        val closed = hasText(group, substring = true) and SemanticsMatcher.keyIsDefined(SemanticsActions.Expand)
        if (compose.onAllNodes(closed).fetchSemanticsNodes().isNotEmpty()) compose.onNode(closed).performClick()
        moment()
    }

    private fun launchedFromTheFavouritesOfTheGuide() {
        watch()
        chooseFavourites()
        openGuide()
        waitFor("the favourites are there") { runCatching { chooseInGuide("Favourites") }.isSuccess }
        launchInGuide(2)
    }

    @Test
    fun launchedFromTheGuideItZapsInTheGroupOfTheGuideOnEveryScreen() {
        launchedFromTheFavouritesOfTheGuide()
        val session = graph.live.session
        goSmall()
        zap(forward = true, 4, "small window")
        comeBack()
        goTo("TV")
        zap(forward = true, 5, "TV")
        graph.live.session!!.touched(Touch.ENTER_FULLSCREEN)
        compose.waitForIdle()
        zap(forward = true, 2, "fullscreen, round the end")
        zap(forward = false, 5, "fullscreen, backwards")
        assertSame("the same session", session, graph.live.session)
    }

    private fun press(button: String, number: Int, where: String) {
        val before = engine.preparations
        waitFor("the button: $button") { compose.onAllNodes(hasContentDescription(button) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasContentDescription(button) and hasClickAction()).performClick()
        assertPlays(number, where)
        assertEquals("$where: one stream after the other", before + 1, engine.preparations)
    }

    /** Those under the picture: in the group of the launch. */
    @Test
    fun theButtonsGoToTheNeighbours() {
        launchedFromTheFavouritesOfTheGuide()
        goTo("TV")
        press("Next channel", 4, "next")
        press("Previous channel", 2, "previous")
    }

    @Test
    fun theLastLaunchDecidesAndAGroupOnlyLookedAtChangesNothing() {
        launchedFromTheFavouritesOfTheGuide()
        val every = words().first { it.contains("Favourites") }
        assertEquals("the guide shows them: $every", true, every.contains("Group"))
        // Another group of the guide, only looked at.
        chooseInGuide("Unknown country")
        zap(forward = true, 4, "another group of the guide is shown")

        goTo("TV")
        waitFor("the list") { "Fullscreen" in words() }
        openInList("Unknown country")
        zap(forward = true, 5, "another group of the list is open")
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Lumo 3"))
        compose.onAllNodes(hasText("Lumo 3") and hasClickAction()).onFirst().performClick()
        assertPlays(3, "launched from the list")
        zap(forward = true, 4, "the group of the list")
        openInList("Favourites")
        zap(forward = true, 5, "the favourites are only looked at")
        zap(forward = true, 6, "the group of the list still")
        zap(forward = true, 1, "never the adult channel")
    }

    @Test
    fun leftThenOpenedAgainTheGroupIsKeptAsLongAsTheAppLives() {
        launchedFromTheFavouritesOfTheGuide()
        goTo("TV")
        openInList("Unknown country")
        controller.pause().stop()
        controller.start().resume()
        waitFor("it plays again") { application.engines.size == 2 && engine.state.value == PlaybackState.Playing }
        moment()
        graph.live.session!!.zap(forward = true)
        waitFor("a favourite, not ${engine.item?.url}") { engine.item?.url == "http://stream.invalid/4" }
    }

    private fun refresh() {
        val before = engine.preparations
        graph.data.sourceManager.refreshSource(source, null)
        waitFor("the list is made again") { engine.preparations > before && engine.state.value == PlaybackState.Playing }
        moment()
    }

    @Test
    fun aFavouriteGoneIsSkippedAndAllOfThemGoneTheGroupOfTheChannelIsGoneRound() {
        launchedFromTheFavouritesOfTheGuide()
        delivered = listOf(1, 2, 3, 5, 6)
        refresh()
        zap(forward = true, 5, "the fourth is gone")
        runBlocking { graph.data.overlayEditor.await().profile(graph.data.profileId()).removeFavourites(listOf(2, 5).map { named("Lumo $it") }) }
        awaitList { list -> list.groups.none { it.container == OrderContainer.Favourites } }
        moment()
        zap(forward = true, 6, "no favourites any more")
    }

    @Test
    fun aChannelFoundZapsInItsOwnGroupAndNotInThatOfTheGuide() {
        launchedFromTheFavouritesOfTheGuide()
        goTo("Search")
        waitFor("the field") { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasSetTextAction()).performTextInput("Lumo 4")
        val found = hasText("Lumo 4", substring = true) and hasClickAction() and !hasSetTextAction() and !hasText("Back", substring = true)
        waitFor("it is found") { passes(); compose.onAllNodes(found).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(found).performClick()
        assertPlays(4, "found")
        zap(forward = false, 3, "its own group")
    }
}
