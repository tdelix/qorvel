package io.github.zimbrel.qorvel.core.remote

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RemoteModelTest {

    // Inclusion, not an exact count: live.timeshift comes on top (TimeshiftContextTest).
    @Test
    fun theNineContextsExist() {
        val ids = RemoteContext.entries.map { it.id }
        val expected = listOf(
            "live", "live.overlay", "live.channels", "guide", "browse",
            "vod.browse", "vod.player", "multiview", "settings",
        )
        assertTrue(ids.containsAll(expected), "missing contexts: ${expected - ids.toSet()}")
    }

    @Test
    fun theThreeGesturesExist() {
        assertEquals(listOf(Gesture.SHORT, Gesture.LONG, Gesture.DOUBLE), Gesture.entries)
    }

    @Test
    fun everyActionTheUserMayBindIsAType() {
        val listed = listOf(
            "NEXT_CHANNEL", "PREVIOUS_CHANNEL", "LAST_CHANNEL", "GUIDE", "MINI_GUIDE", "CHANNEL_LIST",
            "FAVORITES", "ADD_TO_FAVORITES", "NEXT_GROUP", "PREVIOUS_GROUP", "MULTIVIEW", "PAUSE_LIVE",
            "SEEK_BACK", "SEEK_FORWARD", "AUDIO_TRACK", "SUBTITLES", "ASPECT_RATIO", "RECORD", "SEARCH",
            "PROGRAM_INFO", "SWITCH_PROFILE", "MENU", "NUMBER_ENTRY", "NONE",
        )
        val names = RemoteAction.entries.map { it.name }.toSet()
        assertTrue(names.containsAll(listed), "missing actions: ${listed - names}")
    }

    /** The names are in the files of the users: a new action comes after the others, which keep theirs. */
    @Test
    fun aNewActionComesAfterTheOthers() {
        assertEquals(listOf("SEEK_TO_PERCENT", "GO_BACK", "QUIT", "QUALITIES"), RemoteAction.entries.map { it.name }.takeLast(4))
    }
}
