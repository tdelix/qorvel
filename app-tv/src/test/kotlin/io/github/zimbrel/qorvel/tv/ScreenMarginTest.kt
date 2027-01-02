package io.github.zimbrel.qorvel.tv

import android.graphics.Rect as ViewRect
import androidx.activity.ComponentDialog
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.device.ScreenMarginStore
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.tv.guide.GUIDE_TAG
import io.github.zimbrel.qorvel.tv.live.INSET_TAG
import io.github.zimbrel.qorvel.tv.search.SEARCH_TAG
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.SOURCES_TAG
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.ui.language.LocaleFormats
import io.github.zimbrel.qorvel.tv.ui.theme.ChosenColors
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

/** The margins of the screen, over the whole app: at 5 %, 48 pixels on a side of the 960 there are, and 27 of the 540. */
@OptIn(ExperimentalTestApi::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenMarginTest : ProfilesAppTest() {

    private fun margin(percent: Int) {
        runBlocking { assertEquals(SettingEnd.DONE, graph.chooseScreenMargin(percent).await()) }
        compose.waitForIdle()
    }

    private fun stored() = runBlocking { DeviceSettingStore(graph.database.await(), app.clock).get(ScreenMarginStore.SETTING_KEY) }

    /** Every text, and all that can have the remote, with its place in its window; the player aside, which has the whole screen. */
    private fun elements(where: SemanticsMatcher = isOne): List<Pair<String, Rect>> =
        compose.onAllNodes(where, useUnmergedTree = true).fetchSemanticsNodes().filterNot(SemanticsNode::isCovered).map { it.name() to it.boundsInWindow }

    private val isOne: SemanticsMatcher get() {
        val isOne = SemanticsMatcher("a text or a button") { node ->
            val its = node.config
            its.getOrNull(SemanticsProperties.TestTag) != PLAYER_TAG &&
                (SemanticsProperties.Text in its || SemanticsProperties.EditableText in its || SemanticsActions.OnClick in its || its.getOrNull(SemanticsProperties.TestTag) == INSET_TAG)
        }
        return isOne
    }

    private fun SemanticsNode.name() = config.getOrNull(SemanticsProperties.Text)?.joinToString()?.let { "$TEXT$it" } ?: config.getOrNull(SemanticsProperties.TestTag) ?: "button"

    private fun windowOf(node: SemanticsMatcher = isRoot()) = compose.onAllNodes(node).onFirst().fetchSemanticsNode().size

    /**
     * At 5 %, all that [screen] shows is within the margin, and no two texts that were apart meet: the screen is reduced as a whole. A
     * text is drawn in whole pixels of a smaller size, its width and its lines are its own: they are not compared one by one.
     *
     * @param lastRead what [screen] says once it has read all it shows, null for one that reads nothing: it must not come between two measures.
     */
    private fun assertKeptWithin(screen: String, atLeast: Int = 3, lastRead: String? = null) {
        compose.waitUntil(TIMEOUT_MS) { elements().size >= atLeast && (lastRead == null || compose.onAllNodes(hasText(lastRead)).fetchSemanticsNodes().isNotEmpty()) }
        compose.waitForIdle()
        val before = elements()
        assertTrue("$screen shows ${before.size}", before.size >= atLeast)
        margin(5)
        val after = elements()
        // The settings say which margin is in use.
        assertEquals(screen, before.map { it.first }, after.map { it.first.replace(percent(5), percent(0)) })
        assertEquals(screen, emptyList<Any>(), after.filterNot { (_, at) -> at.isEmpty || at.left >= 48 && at.top >= 27 && at.right <= 912 && at.bottom <= 513 })
        val texts = before.indices.filter { before[it].first.startsWith(TEXT) && !before[it].second.isEmpty }
        val met = texts.flatMap { one -> texts.filter { it > one }.map { one to it } }
            .filter { (one, other) -> !before[one].second.meets(before[other].second) && after[one].second.meets(after[other].second) }
            .map { (one, other) -> after[one] to after[other] }
        assertEquals(screen, emptyList<Any>(), met)
        // What plays in the corner keeps its place against the list and the guide, reduced as they are.
        before.zip(after).filter { (was, _) -> was.first == INSET_TAG }.forEach { (was, now) ->
            val on = was.second
            val expected = Rect(48 + on.left * 0.9f, 27 + on.top * 0.9f, 48 + on.right * 0.9f, 27 + on.bottom * 0.9f)
            assertTrue("$screen: ${now.second}, not $expected", listOf(now.second.left - expected.left, now.second.top - expected.top, now.second.right - expected.right, now.second.bottom - expected.bottom).all { it in -2f..2f })
        }
        assertTrue("$screen is reduced", before.zip(after).any { (was, now) -> !was.second.isEmpty && now.second.width < was.second.width })
        margin(0)
        assertEquals("$screen, back without a margin", before, elements())
    }

    /** By more than the pixel that two places side by side may share once rounded. */
    private fun Rect.meets(other: Rect) = intersect(other).let { it.width > 1.5f && it.height > 1.5f }

    /** Over the screens, in a window of its own, which starts again from the density of the device. */
    private fun assertDialogKeptWithin(dialog: String) {
        val inDialog = isOne and hasAnyAncestor(isDialog())
        val before = elements(inDialog)
        assertTrue(dialog, before.isNotEmpty())
        margin(5)
        val window = ShadowDialog.getLatestDialog().window!!.decorView
        val at = IntArray(2).also(window::getLocationOnScreen)
        val after = elements(inDialog).map { (name, it) -> name to it.translate(at[0].toFloat(), at[1].toFloat()) }
        assertEquals(dialog, before.map { it.first }, after.map { it.first })
        assertEquals(dialog, emptyList<Any>(), after.filterNot { (_, it) -> it.isEmpty || it.left >= 48 && it.top >= 27 && it.right <= 912 && it.bottom <= 513 })
        assertTrue("$dialog is reduced", after.zip(before).any { (now, was) -> now.second.width < was.second.width })
        margin(0)
    }

    private fun key(key: Key) {
        compose.onNode(isFocused()).performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun awaitTag(tag: String) = compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }

    private fun everyScreen() {
        graph = app.start()
        showPortal()
        assertKeptWithin("list", lastRead = NO_PROGRAMME)
        key(Key.Guide)
        awaitTag(GUIDE_TAG)
        assertKeptWithin("guide", lastRead = NO_PROGRAMME)
        repeat(2) { back() }
        fromTheRailToTheList()
        awaitCursor("Delta")
        openSettings()
        listOf("Lecture", "Rangement", "Liste et guide", "Apparence", "Boutons et gestes", "Profils et sources", "Application").forEach {
            toSection(it)
            assertKeptWithin("settings, $it")
            press(Remote.RIGHT)
            assertKeptWithin("settings, in $it")
            press(Remote.LEFT)
            awaitFocus(it)
        }
        press(Remote.UP, Remote.RIGHT)
        awaitFocus("Profils")
        press(Remote.DOWN, Remote.OK)
        awaitTag(SOURCES_TAG)
        assertKeptWithin("sources")
        back()
        awaitFocus("Sources et guides")
        leaveSettings("Profils et sources")
        key(Key.Search)
        awaitTag(SEARCH_TAG)
        assertKeptWithin("search", atLeast = 2)
        back()
        assertKeptWithin("rail")
        fromTheRailToTheList()
        awaitCursor("Delta")

        press(Remote.OK)
        awaitTag(PLAYER_TAG)
        key(Key.DirectionCenter)
        assertKeptWithin("live", atLeast = 2)
        press(Remote.LEFT)
        awaitCursor("Delta")
        compose.onNodeWithTag(INSET_TAG).assertExists()
        // The test server refuses the stream: its message comes once the player gave up, and must not come between two measures.
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasText(REFUSED)).fetchSemanticsNodes().isNotEmpty() }
        assertKeptWithin("list over what plays", lastRead = NO_PROGRAMME)
        key(Key.Guide)
        awaitTag(GUIDE_TAG)
        compose.onNodeWithTag(INSET_TAG).assertExists()
        assertKeptWithin("guide over what plays", lastRead = NO_PROGRAMME)
    }

    @Test
    fun everyScreenIsReducedWithinTheMargin() = everyScreen()

    /** The largest the device offers. */
    @Test
    fun soIsItInLargeTexts() {
        RuntimeEnvironment.setFontScale(2f)
        everyScreen()
    }

    @Test
    fun soAreTheWindowsOverThem() {
        graph = app.start()
        showPortal()
        openProfiles("Profil principal")
        assertDialogKeptWithin("profiles")
        back()
    }

    @Test
    fun thePictureAndTheBackgroundReachTheEdges() {
        graph = app.start()
        showPortal()
        margin(5)
        val drawn = compose.onAllNodes(isRoot()).onFirst().captureToImage().toPixelMap()
        listOf(0 to 0, 959 to 0, 0 to 539, 959 to 539).forEach { (x, y) -> assertEquals("$x, $y", ChosenColors().background.color, drawn[x, y]) }

        watchFullScreen { press(Remote.OK) }
        awaitTag(PLAYER_TAG)
        compose.waitForIdle()
        assertEquals(Rect(0f, 0f, 960f, 540f), compose.onNodeWithTag(PLAYER_TAG).fetchSemanticsNode().boundsInRoot)
        assertEquals(ViewRect(0, 0, 960, 540), picture())
    }

    /** The screens show it while the remote goes from one to the other; nothing is stored before OK. */
    @Test
    fun aMarginIsSeenBeforeItIsChosenAndIsKept() {
        val key = AesGcmCipher.sessionKey()
        graph = app.start(key)
        showPortal()
        openSettings("Apparence")
        press(Remote.RIGHT)
        downTo("Marges d’écran")
        val title = { compose.onNode(hasContentDescription("QorveL"), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.left }
        val before = title()
        press(Remote.OK)
        awaitMargin(0)
        press(Remote.DOWN, Remote.DOWN)
        awaitMargin(2)
        assertTrue("the screen under them moved", title() > before + 15)
        assertFrame(19, 10)
        assertEquals(null, stored())
        compose.runOnIdle { (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed() }
        awaitNoDialog()
        assertEquals("as it was", before, title())

        press(Remote.OK)
        repeat(5) { press(Remote.DOWN) }
        awaitMargin(5)
        press(Remote.OK)
        awaitNoDialog()
        compose.onNode(isFocused() and hasText("Marges d’écran") and hasText(percent(5))).assertExists()
        assertEquals("5", stored())
        val chosen = title()
        assertTrue(chosen > 48)

        close()
        graph = app.start(key)
        // Before any screen that waits for the database.
        runBlocking { graph.database.await() }
        assertEquals(5, graph.screenMargin.value)
        show()
        awaitCursor("Delta")
        assertTrue(elements().all { (_, at) -> at.isEmpty || at.left >= 48 && at.top >= 27 })
    }

    /** It is that of the device, not of the profile. */
    @Test
    fun aChildChangesItWithThePinAlone() {
        graph = app.start()
        showPortal()
        val child = child()
        runBlocking { assertTrue(graph.useProfile(child).await()) }
        awaitCursor("Delta")
        assertEquals(SettingEnd.LOCKED, runBlocking { graph.chooseScreenMargin(3).await() })
        openSettings("Apparence")
        press(Remote.RIGHT)
        downTo("Marges d’écran")
        press(Remote.OK)
        press(Remote.DOWN, Remote.OK)
        awaitPin()
        assertEquals(null, stored())
        pin(CODE)
        awaitNoDialog()
        compose.waitUntil(TIMEOUT_MS) { stored() == "1" }
        assertEquals(1, graph.screenMargin.value)
    }

    private fun percent(value: Int) = LocaleFormats(Locale.FRENCH, is24Hour = true).percent(value)

    /** In the window of the choice: the line of the setting under it has the focus of its own. */
    private fun awaitMargin(value: Int) = compose.waitUntilExactlyOneExists(isFocused() and hasText(percent(value)) and hasAnyAncestor(isDialog()), TIMEOUT_MS)

    /** At the limit, [x] and [y] pixels from the edges: its colour there, that of the background beyond. */
    private fun assertFrame(x: Int, y: Int) {
        val drawn = compose.onAllNodes(isRoot()).onFirst().captureToImage().toPixelMap()
        val accent = ChosenColors().drawnAccent
        assertEquals(accent, drawn[x + 1, 270])
        assertEquals(accent, drawn[959 - x - 1, 270])
        assertEquals(accent, drawn[480, y + 1])
        assertEquals(accent, drawn[480, 539 - y - 1])
        assertEquals(ChosenColors().background.color, drawn[x - 2, 270])
    }

    private companion object {
        const val REFUSED = "Le fournisseur ne délivre pas cette chaîne."

        /** Neither the list nor the guide says it before the programmes of the channel were read. */
        const val NO_PROGRAMME = "Aucun programme dans le guide"

        const val TEXT = "text: "
    }
}
