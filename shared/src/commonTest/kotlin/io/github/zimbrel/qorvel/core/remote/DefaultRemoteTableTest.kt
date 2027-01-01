package io.github.zimbrel.qorvel.core.remote

import io.github.zimbrel.qorvel.core.remote.RemoteAction.*
import io.github.zimbrel.qorvel.core.remote.RemoteContext.GUIDE as GUIDE_CTX
import io.github.zimbrel.qorvel.core.remote.RemoteContext.LIVE
import io.github.zimbrel.qorvel.core.remote.RemoteContext.LIVE_CHANNELS
import io.github.zimbrel.qorvel.core.remote.RemoteContext.VOD_PLAYER
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The default table, row by row (columns: live, live.channels, guide, vod.player). */
class DefaultRemoteTableTest {

    private val mapping = RemoteMapping()

    private data class Row(val key: Int, val gesture: Gesture, val cells: List<RemoteAction?>)

    private fun row(key: Int, gesture: Gesture, live: RemoteAction?, channels: RemoteAction?, guide: RemoteAction?, player: RemoteAction?) =
        Row(key, gesture, listOf(live, channels, guide, player))

    private val contexts = listOf(LIVE, LIVE_CHANNELS, GUIDE_CTX, VOD_PLAYER)

    private val rows = listOf(
        row(RemoteKeys.DPAD_UP, Gesture.SHORT, PREVIOUS_CHANNEL, NAVIGATE, NAVIGATE, SHOW_PLAYBACK_BAR),
        row(RemoteKeys.DPAD_DOWN, Gesture.SHORT, NEXT_CHANNEL, NAVIGATE, NAVIGATE, SHOW_PLAYBACK_BAR),
        // In live.channels Left and Right move one column.
        row(RemoteKeys.DPAD_LEFT, Gesture.SHORT, CHANNEL_LIST, COLUMN_LEFT, NAVIGATE, SHOW_PLAYBACK_BAR),
        row(RemoteKeys.DPAD_RIGHT, Gesture.SHORT, MINI_GUIDE, COLUMN_RIGHT, NAVIGATE, SHOW_PLAYBACK_BAR),
        row(RemoteKeys.DPAD_CENTER, Gesture.SHORT, INFO_BANNER, PLAY_CHANNEL, PLAY_OR_PROGRAM_DETAILS, PLAY_PAUSE),
        // In the guide, OK puts the channel in the corner, then on the whole screen; a long OK opens the sheet of the programme.
        row(RemoteKeys.DPAD_CENTER, Gesture.LONG, QUALITIES, MENU, PROGRAM_INFO, MENU),
        // Channel +/- changes group in live.channels and in the guide.
        row(RemoteKeys.CHANNEL_UP, Gesture.SHORT, NEXT_CHANNEL, NEXT_GROUP, NEXT_GROUP, NEXT_EPISODE),
        row(RemoteKeys.CHANNEL_DOWN, Gesture.SHORT, PREVIOUS_CHANNEL, PREVIOUS_GROUP, PREVIOUS_GROUP, PREVIOUS_EPISODE),
        row(RemoteKeys.GUIDE, Gesture.SHORT, GUIDE, GUIDE, null, null),
        row(RemoteKeys.SEARCH, Gesture.SHORT, SEARCH, SEARCH, SEARCH, null),
        // Play/Pause pauses live (time-shift); OK long stays the channel menu.
        row(RemoteKeys.MEDIA_PLAY_PAUSE, Gesture.SHORT, PAUSE_LIVE, null, null, PLAY_PAUSE),
        row(RemoteKeys.MEDIA_PLAY, Gesture.SHORT, null, null, null, PLAY_PAUSE),
        row(RemoteKeys.MEDIA_PAUSE, Gesture.SHORT, null, null, null, PLAY_PAUSE),
        row(RemoteKeys.MEDIA_STOP, Gesture.SHORT, null, null, null, STOP),
        row(RemoteKeys.MEDIA_REWIND, Gesture.SHORT, null, null, null, SEEK_BACK),
        row(RemoteKeys.MEDIA_FAST_FORWARD, Gesture.SHORT, null, null, null, SEEK_FORWARD),
        // Back in live hides the banner if shown, otherwise opens the channel list.
        row(RemoteKeys.BACK, Gesture.SHORT, HIDE_OVERLAY_OR_CHANNEL_LIST, GO_BACK, GO_BACK, STOP),
        row(RemoteKeys.BACK, Gesture.DOUBLE, EXIT, null, null, null),
        // A long Back goes back to live, and asks from there whether to leave the app.
        row(RemoteKeys.BACK, Gesture.LONG, QUIT, BACK_TO_LIVE, BACK_TO_LIVE, BACK_TO_LIVE),
    ) + RemoteKeys.DIGITS.map { row(it, Gesture.SHORT, NUMBER_ENTRY, NUMBER_ENTRY, NUMBER_ENTRY, SEEK_TO_PERCENT) }

    @Test
    fun everyRowOfTheTableResolvesToItsCell() {
        for (r in rows) {
            contexts.forEachIndexed { i, context ->
                // A guarded key with a free cell is left to the screen, never unbound.
                val guarded = NavigationGuard.isProtected(KeyBinding(context, r.key, r.gesture))
                assertEquals(
                    r.cells[i] ?: NAVIGATE.takeIf { guarded },
                    mapping.actionFor(context, r.key, r.gesture),
                    "key ${r.key} ${r.gesture} in ${context.id}",
                )
            }
        }
    }

    @Test
    fun theDefaultTableHoldsNothingElse() {
        val expected = rows.flatMap { r ->
            contexts.mapIndexedNotNull { i, c -> r.cells[i]?.let { KeyBinding(c, r.key, r.gesture) to it } }
        }.toMap() + outsideTheTable
        assertEquals(expected, DefaultRemoteTable.bindings)
    }

    // The time-shift Back and the navigation defaults of the protected contexts; vod.browse
    // and live.overlay inherit, so they hold no default of their own.
    private val outsideTheTable: Map<KeyBinding, RemoteAction> = buildMap {
        put(KeyBinding(RemoteContext.LIVE_TIMESHIFT, RemoteKeys.BACK, Gesture.SHORT), BACK_TO_LIVE)
        put(KeyBinding(RemoteContext.LIVE_TIMESHIFT, RemoteKeys.BACK, Gesture.LONG), QUIT)
        for (c in listOf(RemoteContext.BROWSE, RemoteContext.SETTINGS)) {
            for (k in listOf(RemoteKeys.DPAD_UP, RemoteKeys.DPAD_DOWN, RemoteKeys.DPAD_LEFT, RemoteKeys.DPAD_RIGHT, RemoteKeys.DPAD_CENTER)) {
                put(KeyBinding(c, k, Gesture.SHORT), NAVIGATE)
            }
            put(KeyBinding(c, RemoteKeys.BACK, Gesture.SHORT), GO_BACK)
        }
        put(KeyBinding(RemoteContext.BROWSE, RemoteKeys.DPAD_CENTER, Gesture.LONG), MENU)
        for (c in listOf(RemoteContext.BROWSE, RemoteContext.SETTINGS)) put(KeyBinding(c, RemoteKeys.BACK, Gesture.LONG), BACK_TO_LIVE)
        put(KeyBinding(RemoteContext.MULTIVIEW, RemoteKeys.BACK, Gesture.LONG), QUIT)
    }

    /** The user gives it a key, or not: none is free enough to be taken for it. */
    @Test
    fun noKeyGoesToTheLastChannelByDefault() {
        assertEquals(emptyList(), DefaultRemoteTable.bindings.filterValues { it == LAST_CHANNEL }.keys.toList())
    }

    // Settings is guarded on every key: its colour keys are left to the screen.
    @Test
    fun colourKeysAreFree() {
        for (key in RemoteKeys.COLOURS) for (c in RemoteContext.entries - RemoteContext.SETTINGS) for (g in Gesture.entries) {
            assertNull(mapping.actionFor(c, key, g), "colour key $key bound in ${c.id}")
        }
    }

    /** The banner over the live takes it from the live. */
    @Test
    fun aLongOkOverTheLiveChoosesTheQualityBannerOrNot() {
        for (context in listOf(RemoteContext.LIVE, RemoteContext.LIVE_OVERLAY)) {
            assertEquals(QUALITIES, mapping.actionFor(context, RemoteKeys.DPAD_CENTER, Gesture.LONG), context.id)
        }
    }
}
