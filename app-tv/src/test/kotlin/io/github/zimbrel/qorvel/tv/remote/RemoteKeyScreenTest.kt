package io.github.zimbrel.qorvel.tv.remote

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.remote.Gesture
import io.github.zimbrel.qorvel.core.remote.KeyBinding
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.core.remote.RemoteMapping
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/**
 * A screen declares its context and receives the action core/remote resolves. The fake
 * screen is hosted by a ComponentActivity built by Robolectric: app-tv has no ui-test-manifest.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class RemoteKeyScreenTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val received = mutableListOf<Pair<RemoteAction, Int>>()

    @Composable
    private fun FakeScreen(context: RemoteContext, mapping: RemoteMapping) {
        val detector = rememberGestureDetector(mapping) { action, keyCode -> received += action to keyCode }
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) { focus.requestFocus() }
        Box(
            Modifier.size(100.dp)
                .testTag(SCREEN)
                .remoteKeys(context, detector)
                .focusRequester(focus)
                .focusable(),
        )
    }

    private fun pressChannelUpOn(context: RemoteContext, mapping: RemoteMapping = RemoteMapping()): List<Pair<RemoteAction, Int>> {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent { FakeScreen(context, mapping) }
        compose.onNodeWithTag(SCREEN).assertIsFocused()
        compose.onNodeWithTag(SCREEN).performKeyInput { pressKey(Key.ChannelUp) }
        compose.waitForIdle()
        return received
    }

    @Test
    fun liveReceivesNextChannel() {
        assertEquals(listOf(RemoteAction.NEXT_CHANNEL to RemoteKeys.CHANNEL_UP), pressChannelUpOn(RemoteContext.LIVE))
    }

    @Test
    fun theGuideReceivesItsOwnAction() {
        assertEquals(listOf(RemoteAction.NEXT_GROUP to RemoteKeys.CHANNEL_UP), pressChannelUpOn(RemoteContext.GUIDE))
    }

    @Test
    fun anOverrideChangesTheActionReceived() {
        val mapping = RemoteMapping(
            overrides = mapOf(KeyBinding(RemoteContext.LIVE, RemoteKeys.CHANNEL_UP, Gesture.SHORT) to RemoteAction.GUIDE),
        )
        assertEquals(listOf(RemoteAction.GUIDE to RemoteKeys.CHANNEL_UP), pressChannelUpOn(RemoteContext.LIVE, mapping))
    }

    /** The delay is that of the remote in use. */
    @Test
    fun aDelayThatChangesServesAtOnce() {
        val red = RemoteKeys.COLOURS.first()
        val mapping = RemoteMapping(
            mapOf(
                KeyBinding(RemoteContext.LIVE, red, Gesture.SHORT) to RemoteAction.GUIDE,
                KeyBinding(RemoteContext.LIVE, red, Gesture.DOUBLE) to RemoteAction.SEARCH,
            ),
        )
        var remote by mutableStateOf(RemoteControls(mapping, GestureTiming(doubleTapMillis = 200)))
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            CompositionLocalProvider(LocalRemoteControls provides remote) { FakeScreen(RemoteContext.LIVE, LocalRemoteControls.current.mapping) }
        }
        fun pressTwice() = compose.onNodeWithTag(SCREEN).performKeyInput {
            pressKey(Key(red))
            advanceEventTime(400)
            pressKey(Key(red))
        }.also { compose.mainClock.advanceTimeBy(1_000) }
        pressTwice()
        assertEquals(listOf(RemoteAction.GUIDE to red, RemoteAction.GUIDE to red), received)

        received.clear()
        compose.runOnIdle { remote = remote.copy(timing = GestureTiming(doubleTapMillis = 600)) }
        compose.waitForIdle()
        pressTwice()
        assertEquals(listOf(RemoteAction.SEARCH to red), received)
    }

    private companion object {
        const val SCREEN = "screen"
    }
}
