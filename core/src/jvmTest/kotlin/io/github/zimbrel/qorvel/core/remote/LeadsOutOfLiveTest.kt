package io.github.zimbrel.qorvel.core.remote

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Whether a remote mapping leaves a way from the picture to a screen that has the standard navigation. */
class LeadsOutOfLiveTest {

    private fun silenced(vararg keys: Int, context: RemoteContext = RemoteContext.LIVE) =
        RemoteMapping(keys.flatMap { key -> Gesture.entries.map { KeyBinding(context, key, it) to RemoteAction.NONE } }.toMap())

    @Test
    fun theDefaultKeysLeadOut() {
        assertTrue(RemoteMapping().leadsOutOfLive())
    }

    @Test
    fun oneKeyLeftIsEnough() {
        // Back, Left, Right and the guide key silenced: the search key remains.
        val mapping = silenced(RemoteKeys.DPAD_LEFT, RemoteKeys.DPAD_RIGHT, RemoteKeys.GUIDE).with(KeyBinding(RemoteContext.LIVE, RemoteKeys.BACK, Gesture.SHORT), RemoteAction.NONE)
            .with(KeyBinding(RemoteContext.LIVE, RemoteKeys.BACK, Gesture.DOUBLE), RemoteAction.NONE)
        assertTrue(mapping.leadsOutOfLive())
    }

    @Test
    fun withoutAKeyToTheListTheGuideOrTheSearchNothingLeadsOut() {
        val keys = intArrayOf(RemoteKeys.BACK, RemoteKeys.DPAD_LEFT, RemoteKeys.DPAD_RIGHT, RemoteKeys.GUIDE, RemoteKeys.SEARCH)
        // Long Back stays what it is: it asks whether to leave the app, which is no way to the list.
        val mapping = RemoteMapping(
            keys.flatMap { key -> listOf(Gesture.SHORT, Gesture.DOUBLE).map { KeyBinding(RemoteContext.LIVE, key, it) to RemoteAction.NONE } }.toMap(),
        )
        assertFalse(mapping.leadsOutOfLive())
    }

    @Test
    fun aKeyOfTheGlobalSettingThatOpensTheListLeadsOut() {
        val keys = intArrayOf(RemoteKeys.BACK, RemoteKeys.DPAD_LEFT, RemoteKeys.DPAD_RIGHT, RemoteKeys.GUIDE, RemoteKeys.SEARCH)
        val silenced = keys.flatMap { key -> listOf(Gesture.SHORT, Gesture.DOUBLE).map { KeyBinding(RemoteContext.LIVE, key, it) to RemoteAction.NONE } }.toMap()
        val mapping = RemoteMapping(silenced, global = mapOf(KeyPress(RemoteKeys.MENU, Gesture.SHORT) to RemoteAction.CHANNEL_LIST))
        assertTrue(mapping.leadsOutOfLive())
    }
}
