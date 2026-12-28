package io.github.zimbrel.qorvel.core.remote

import kotlin.test.Test
import kotlin.test.assertEquals

class RemoteMappingTest {

    private val channelUpShort = KeyBinding(RemoteContext.LIVE, RemoteKeys.CHANNEL_UP, Gesture.SHORT)

    @Test
    fun anOverrideReplacesTheDefault() {
        val mapping = RemoteMapping(mapOf(channelUpShort to RemoteAction.GUIDE))

        assertEquals(RemoteAction.GUIDE, mapping.actionFor(RemoteContext.LIVE, RemoteKeys.CHANNEL_UP, Gesture.SHORT))
    }

    @Test
    fun anOverrideToNoneDisablesTheDefault() {
        val mapping = RemoteMapping(mapOf(channelUpShort to RemoteAction.NONE))

        assertEquals(RemoteAction.NONE, mapping.actionFor(RemoteContext.LIVE, RemoteKeys.CHANNEL_UP, Gesture.SHORT))
    }

    @Test
    fun anOverrideOnlyTouchesItsOwnGesture() {
        val longPress = KeyBinding(RemoteContext.LIVE, RemoteKeys.CHANNEL_UP, Gesture.LONG)
        val mapping = RemoteMapping(mapOf(longPress to RemoteAction.FAVORITES))

        assertEquals(RemoteAction.FAVORITES, mapping.actionFor(RemoteContext.LIVE, RemoteKeys.CHANNEL_UP, Gesture.LONG))
        assertEquals(RemoteAction.NEXT_CHANNEL, mapping.actionFor(RemoteContext.LIVE, RemoteKeys.CHANNEL_UP, Gesture.SHORT))
    }

    @Test
    fun anOverrideOnlyTouchesItsOwnContext() {
        val mapping = RemoteMapping(mapOf(channelUpShort to RemoteAction.GUIDE))

        assertEquals(RemoteAction.NEXT_GROUP, mapping.actionFor(RemoteContext.LIVE_CHANNELS, RemoteKeys.CHANNEL_UP, Gesture.SHORT))
    }

    /** What the user set comes before the default, a default that changed since included. */
    @Test
    fun aLongOkSetOverTheLiveIsKept() {
        val longOk = KeyBinding(RemoteContext.LIVE, RemoteKeys.DPAD_CENTER, Gesture.LONG)
        for (action in listOf(RemoteAction.GUIDE, RemoteAction.MENU, RemoteAction.NONE)) {
            val stored = RemoteMapping(mapOf(longOk to action))
            assertEquals(action, stored.actionFor(RemoteContext.LIVE, RemoteKeys.DPAD_CENTER, Gesture.LONG))
            assertEquals(action, stored.actionFor(RemoteContext.LIVE_OVERLAY, RemoteKeys.DPAD_CENTER, Gesture.LONG))
        }
        assertEquals(RemoteAction.QUALITIES, RemoteMapping().actionFor(RemoteContext.LIVE, RemoteKeys.DPAD_CENTER, Gesture.LONG))
    }
}
