package io.github.zimbrel.qorvel.tv.channels

import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.AccessibilityManager
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.db.HiddenItem
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelCorrections
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.remote.Gesture
import io.github.zimbrel.qorvel.core.remote.KeyBinding
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteMapping
import io.github.zimbrel.qorvel.tv.live.SAMPLE_TIME
import io.github.zimbrel.qorvel.tv.live.passOf
import io.github.zimbrel.qorvel.tv.logo.FakeLogoLoader
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.ListOrganizer
import io.github.zimbrel.qorvel.tv.organize.MENU_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.organize.MENU_TAG
import io.github.zimbrel.qorvel.tv.organize.MenuAction
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import io.github.zimbrel.qorvel.tv.remote.LocalRemoteControls
import io.github.zimbrel.qorvel.tv.remote.RemoteControls
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlin.time.Clock
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/** The list of the channels with two countries of two channels each, and the remote on it. Fictive channels only. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
internal abstract class OrganizedListTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    protected val samples = listOf(
        ListedSample(1, "Canal Meuse", "BE", null), ListedSample(2, "Arena", "BE", "sport"), ListedSample(11, "Hexa", "FR", null), ListedSample(12, "Stade", "FR", "sport"),
    )
    protected var lists by mutableStateOf(listsOf(samples, favourites = listOf(12), personal = mapOf("Soir" to listOf(12, 2), "Nuit" to emptyList())))
    protected val events = mutableListOf<String>()
    protected val gestures = mutableListOf<OrganizeGesture<Channel>>()
    protected var end = CompletableDeferred<GestureEnd>(GestureEnd.Done)
    protected val hidden = MutableStateFlow(emptyList<HiddenItem>())

    /** What the household gave the channels already. */
    protected val corrections = mutableMapOf<Channel, ChannelCorrections>()

    protected lateinit var activity: ActivityController<ComponentActivity>

    protected fun channel(number: Int) = Channel("s", "$number")

    protected fun show(
        number: Int = 11,
        ranking: ChannelRanking = ChannelRanking.COUNTRY,
        group: String? = null,
        actions: Set<MenuAction> = MenuAction.entries.toSet(),
        onGuide: () -> Unit = {},
        onSearch: () -> Unit = {},
        remote: RemoteControls = RemoteControls(),
        direction: LayoutDirection = LayoutDirection.Ltr,
        hasEmptyWindow: Boolean = false,
        lastPlaylist: String? = null,
        accessibility: AccessibilityManager? = null,
    ) {
        val source = ChannelListSource(
            onAir = { _, _ -> flowOf(OnAir.NOTHING) },
            programmes = { _, _ -> flowOf(emptyList()) },
            logoUrl = { null },
            logos = { FakeLogoLoader() },
            clock = object : Clock { override fun now() = SAMPLE_TIME },
            renderLevel = flowOf(RenderLevel.STANDARD),
            organizer = ListOrganizer(actions, hidden, { corrections[it] }, pin = PinSource({ PinAttempt.Right(passOf("child")) }, { Duration.ZERO })) { gesture -> end.also { gestures += gesture } },
            providers = flowOf(mapOf("s" to "Lumen", "t" to "Orage")),
        )
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent {
            InterfaceLanguage("fr") {
                CompositionLocalProvider(
                    LocalRemoteControls provides remote, LocalLayoutDirection provides direction,
                    LocalAccessibilityManager provides (accessibility ?: LocalAccessibilityManager.current),
                ) {
                    QorvelTheme {
                        ChannelListScreen(
                            lists, ChannelListState(ranking, ChannelListFocus.CHANNELS, channel(number), group), source,
                            onPlay = { channel, _ -> events += "play ${channel.key}" }, onClose = { events += "close" },
                            onGuide = { onGuide() }, onSearch = { onSearch() },
                            inset = LIST_INSET.takeIf { hasEmptyWindow }, isWindowEmpty = hasEmptyWindow, lastPlaylist = lastPlaylist,
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    protected fun press(vararg keys: Any) = keys.forEach { key ->
        compose.onNodeWithTag(CHANNEL_LIST_TAG).performKeyInput { pressKey(key as Key) }
        compose.waitForIdle()
    }

    protected fun holdOk() {
        compose.onNodeWithTag(CHANNEL_LIST_TAG).performKeyInput { pressKey(Key.DirectionCenter, pressDurationMillis = 700) }
        compose.waitForIdle()
    }

    protected fun textsOf(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes()
        .map { node -> node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.joinToString(" ") { it.text } }

    protected fun isMenuShown() = compose.onAllNodesWithTag(MENU_TAG).fetchSemanticsNodes().isNotEmpty()

    /** Every entry of the open menu, going down it. */
    protected fun entries(): List<String> = buildList {
        while (lastOrNull() != textsOf(MENU_CURSOR_TAG).single()) {
            add(textsOf(MENU_CURSOR_TAG).single())
            press(Key.DirectionDown)
        }
    }

    /** Goes to [entry] in the open menu, what hides a channel or what holds it being behind one line, and chooses it. */
    protected fun choose(entry: String) {
        repeat(20) {
            val on = textsOf(MENU_CURSOR_TAG).single()
            if (on != entry) press(if (on == "Masquer…" && entry.startsWith("Masquer ")) Key.DirectionCenter else Key.DirectionDown)
        }
        assertEquals(entry, textsOf(MENU_CURSOR_TAG).single())
        press(Key.DirectionCenter)
    }

    protected val field get() = compose.onNode(hasSetTextAction())

    protected fun typed() = field.fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    protected fun isAsking() = compose.onAllNodes(isDialog()).fetchSemanticsNodes().isNotEmpty()

    protected fun pressInDialog(vararg keys: Any) = keys.forEach { key ->
        compose.onNode(isFocused() and hasAnyAncestor(isDialog())).performKeyInput { pressKey(key as Key) }
        compose.waitForIdle()
    }

    /** Its window takes Back itself. */
    protected fun backInDialog() {
        ShadowDialog.getLatestDialog().onBackPressed()
        compose.waitForIdle()
    }

    protected fun type(text: String) {
        field.performTextInput(text)
        compose.waitForIdle()
    }

    protected fun assertFocused(button: String) =
        compose.onNode(isFocused() and hasAnyAncestor(isDialog()) and (hasText(button) or hasAnyDescendant(hasText(button)))).assertExists()

    protected fun assertTold(text: String, offersUndo: Boolean) {
        compose.onNodeWithText(text, substring = true).assertIsDisplayed()
        assertEquals(text, if (offersUndo) 1 else 0, compose.onAllNodesWithText(UNDO, substring = true).fetchSemanticsNodes().size)
    }

    protected companion object {
        const val UNDO = "Retour : annuler"
    }
}

/** The red key set to close the list. */
internal val CLOSING = RemoteControls(RemoteMapping(mapOf(KeyBinding(RemoteContext.LIVE_CHANNELS, KeyEvent.KEYCODE_PROG_RED, Gesture.SHORT) to RemoteAction.CLOSE_CHANNEL_LIST)))
