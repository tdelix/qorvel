package io.github.zimbrel.qorvel.core.remote

import io.github.zimbrel.qorvel.core.remote.RemoteContext.BROWSE
import io.github.zimbrel.qorvel.core.remote.RemoteContext.LIVE
import io.github.zimbrel.qorvel.core.remote.RemoteContext.LIVE_OVERLAY
import io.github.zimbrel.qorvel.core.remote.RemoteContext.VOD_BROWSE
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Truth table of the inheritance: own override, own default, parent, then the global setting. */
class RemoteInheritanceTest {

    private val red = RemoteKeys.COLOURS.first()

    private fun RemoteMapping.short(context: RemoteContext, key: Int) = actionFor(context, key, Gesture.SHORT)

    @Test
    fun liveOverlayTakesTheDefaultOfLive() {
        assertEquals(RemoteAction.NEXT_CHANNEL, RemoteMapping().short(LIVE_OVERLAY, RemoteKeys.CHANNEL_UP))
    }

    @Test
    fun anOverrideInLiveReachesLiveOverlay() {
        val mapping = RemoteMapping(mapOf(KeyBinding(LIVE, RemoteKeys.CHANNEL_UP, Gesture.SHORT) to RemoteAction.GUIDE))

        assertEquals(RemoteAction.GUIDE, mapping.short(LIVE_OVERLAY, RemoteKeys.CHANNEL_UP))
    }

    @Test
    fun anOverrideInLiveOverlayWinsAndStaysThere() {
        val mapping = RemoteMapping(
            mapOf(
                KeyBinding(LIVE, RemoteKeys.CHANNEL_UP, Gesture.SHORT) to RemoteAction.GUIDE,
                KeyBinding(LIVE_OVERLAY, RemoteKeys.CHANNEL_UP, Gesture.SHORT) to RemoteAction.FAVORITES,
            ),
        )

        assertEquals(RemoteAction.FAVORITES, mapping.short(LIVE_OVERLAY, RemoteKeys.CHANNEL_UP))
        assertEquals(RemoteAction.GUIDE, mapping.short(LIVE, RemoteKeys.CHANNEL_UP))
    }

    @Test
    fun aKeyFreeInTheChainTakesTheGlobalSetting() {
        val mapping = RemoteMapping(global = mapOf(KeyPress(red, Gesture.SHORT) to RemoteAction.SEARCH))

        assertEquals(RemoteAction.SEARCH, mapping.short(LIVE_OVERLAY, red))
        assertEquals(RemoteAction.SEARCH, mapping.short(LIVE, red))
        assertNull(RemoteMapping().short(LIVE_OVERLAY, red))
    }

    @Test
    fun vodBrowseInheritsBrowse() {
        val inBrowse = KeyBinding(BROWSE, RemoteKeys.CHANNEL_UP, Gesture.SHORT)
        val inVodBrowse = KeyBinding(VOD_BROWSE, RemoteKeys.CHANNEL_UP, Gesture.SHORT)

        assertEquals(RemoteAction.NEXT_GROUP, RemoteMapping(mapOf(inBrowse to RemoteAction.NEXT_GROUP)).short(VOD_BROWSE, RemoteKeys.CHANNEL_UP))
        val both = RemoteMapping(mapOf(inBrowse to RemoteAction.NEXT_GROUP, inVodBrowse to RemoteAction.SEARCH))
        assertEquals(RemoteAction.SEARCH, both.short(VOD_BROWSE, RemoteKeys.CHANNEL_UP))
        assertEquals(RemoteAction.NEXT_GROUP, both.short(BROWSE, RemoteKeys.CHANNEL_UP))
        val global = RemoteMapping(global = mapOf(KeyPress(RemoteKeys.CHANNEL_UP, Gesture.SHORT) to RemoteAction.FAVORITES))
        assertEquals(RemoteAction.FAVORITES, global.short(VOD_BROWSE, RemoteKeys.CHANNEL_UP))
    }

    @Test
    fun noneInTheParentSilencesTheChildWithoutFallingToTheGlobal() {
        val mapping = RemoteMapping(
            overrides = mapOf(KeyBinding(LIVE, red, Gesture.SHORT) to RemoteAction.NONE),
            global = mapOf(KeyPress(red, Gesture.SHORT) to RemoteAction.SEARCH),
        )

        assertEquals(RemoteAction.NONE, mapping.short(LIVE_OVERLAY, red))
    }

    @Test
    fun theGlobalSettingNeverBeatsADefault() {
        val mapping = RemoteMapping(global = mapOf(KeyPress(RemoteKeys.DPAD_UP, Gesture.SHORT) to RemoteAction.GUIDE))

        assertEquals(RemoteAction.PREVIOUS_CHANNEL, mapping.short(LIVE, RemoteKeys.DPAD_UP))
        assertEquals(RemoteAction.PREVIOUS_CHANNEL, mapping.short(LIVE_OVERLAY, RemoteKeys.DPAD_UP))
    }
}
