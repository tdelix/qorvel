package io.github.zimbrel.qorvel.core.remote

import io.github.zimbrel.qorvel.core.remote.RemoteContext.BROWSE
import io.github.zimbrel.qorvel.core.remote.RemoteContext.GUIDE
import io.github.zimbrel.qorvel.core.remote.RemoteContext.LIVE
import io.github.zimbrel.qorvel.core.remote.RemoteContext.LIVE_CHANNELS
import io.github.zimbrel.qorvel.core.remote.RemoteContext.SETTINGS
import io.github.zimbrel.qorvel.core.remote.RemoteContext.VOD_BROWSE
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The guard: navigation keys of browse, vod.browse, guide and settings cannot be remapped. */
class NavigationGuardTest {

    private val navigationContexts = listOf(BROWSE, VOD_BROWSE, GUIDE)
    private val protectedContexts = navigationContexts + SETTINGS
    private val arrowsAndBack = listOf(
        RemoteKeys.DPAD_UP, RemoteKeys.DPAD_DOWN, RemoteKeys.DPAD_LEFT, RemoteKeys.DPAD_RIGHT, RemoteKeys.BACK,
    )
    private val knownKeys = listOf(
        RemoteKeys.BACK, RemoteKeys.DPAD_UP, RemoteKeys.DPAD_DOWN, RemoteKeys.DPAD_LEFT, RemoteKeys.DPAD_RIGHT,
        RemoteKeys.DPAD_CENTER, RemoteKeys.MEDIA_PLAY_PAUSE, RemoteKeys.CHANNEL_UP, RemoteKeys.CHANNEL_DOWN,
    ) + RemoteKeys.DIGITS + RemoteKeys.COLOURS

    /** What Back must resolve to in each protected context: an action that leaves the screen. */
    private val leaving = mapOf(
        BROWSE to RemoteAction.GO_BACK,
        VOD_BROWSE to RemoteAction.GO_BACK,
        SETTINGS to RemoteAction.GO_BACK,
        GUIDE to RemoteAction.GO_BACK,
    )

    private fun refused(binding: KeyBinding, action: RemoteAction) {
        assertFalse(NavigationGuard.allows(binding), "guard allows $binding")
        val error = assertFailsWith<IllegalArgumentException>("$binding → $action accepted") {
            RemoteMapping(mapOf(binding to action))
        }
        val message = error.message.orEmpty()
        assertTrue(binding.context.id in message && "key ${binding.keyCode} (${binding.gesture})" in message, message)
    }

    @Test
    fun arrowsAndBackCannotBeRemappedInNavigationContexts() {
        for (c in navigationContexts) for (k in arrowsAndBack) for (g in Gesture.entries) for (a in RemoteAction.entries) {
            refused(KeyBinding(c, k, g), a)
        }
    }

    @Test
    fun okShortAndDoubleCannotBeRemappedInNavigationContexts() {
        for (c in navigationContexts) for (g in listOf(Gesture.SHORT, Gesture.DOUBLE)) for (a in RemoteAction.entries) {
            refused(KeyBinding(c, RemoteKeys.DPAD_CENTER, g), a)
        }
    }

    /** The way to the settings, where the remote is reset. */
    @Test
    fun theShortPressesThatMoveInTheChannelListStayAndTheRestDoesNot() {
        for (k in RemoteKeys.ARROWS + RemoteKeys.DPAD_CENTER + RemoteKeys.BACK) {
            for (a in RemoteAction.entries) refused(KeyBinding(LIVE_CHANNELS, k, Gesture.SHORT), a)
            for (g in listOf(Gesture.LONG, Gesture.DOUBLE)) {
                if (k == RemoteKeys.BACK && g == Gesture.LONG) continue
                assertTrue(NavigationGuard.allows(KeyBinding(LIVE_CHANNELS, k, g)), "$k $g")
            }
        }
        assertTrue(NavigationGuard.allows(KeyBinding(LIVE_CHANNELS, RemoteKeys.CHANNEL_UP, Gesture.SHORT)))
    }

    /** The way back to the picture, then out of the app, that no setting takes away on any screen. */
    @Test
    fun aLongBackGoesToLiveThenAsksToLeaveWhateverIsSet() {
        val everywhere = RemoteMapping(global = mapOf(KeyPress(RemoteKeys.BACK, Gesture.LONG) to RemoteAction.GUIDE))
        for (c in RemoteContext.entries) {
            for (a in RemoteAction.entries) refused(KeyBinding(c, RemoteKeys.BACK, Gesture.LONG), a)
            val does = if (c in setOf(RemoteContext.LIVE, RemoteContext.LIVE_OVERLAY, RemoteContext.LIVE_TIMESHIFT, RemoteContext.MULTIVIEW)) RemoteAction.QUIT else RemoteAction.BACK_TO_LIVE
            assertEquals(does, RemoteMapping().actionFor(c, RemoteKeys.BACK, Gesture.LONG), c.id)
            assertEquals(does, everywhere.actionFor(c, RemoteKeys.BACK, Gesture.LONG), c.id)
        }
    }

    @Test
    fun nothingCanBeRemappedInSettings() {
        for (k in knownKeys) for (g in Gesture.entries) for (a in RemoteAction.entries) refused(KeyBinding(SETTINGS, k, g), a)
    }

    @Test
    fun otherKeysOfNavigationContextsStayRemappable() {
        val allowed = listOf(
            KeyBinding(BROWSE, RemoteKeys.CHANNEL_UP, Gesture.SHORT),
            KeyBinding(GUIDE, RemoteKeys.CHANNEL_UP, Gesture.SHORT),
            KeyBinding(BROWSE, RemoteKeys.DPAD_CENTER, Gesture.LONG),
            KeyBinding(GUIDE, RemoteKeys.DPAD_CENTER, Gesture.LONG),
            KeyBinding(LIVE, RemoteKeys.BACK, Gesture.SHORT),
        )
        for (b in allowed) {
            assertTrue(NavigationGuard.allows(b), "guard refuses $b")
            assertEquals(RemoteAction.SEARCH, RemoteMapping(mapOf(b to RemoteAction.SEARCH)).actionFor(b.context, b.keyCode, b.gesture))
        }
    }

    @Test
    fun longOkOpensTheMenuInBrowseAndVodBrowse() {
        assertEquals(RemoteAction.MENU, RemoteMapping().actionFor(BROWSE, RemoteKeys.DPAD_CENTER, Gesture.LONG))
        assertEquals(RemoteAction.MENU, RemoteMapping().actionFor(VOD_BROWSE, RemoteKeys.DPAD_CENTER, Gesture.LONG))
    }

    @Test
    fun aProtectedKeyWithoutDefaultIsLeftToTheScreen() {
        val mapping = RemoteMapping()
        assertEquals(RemoteAction.NAVIGATE, mapping.actionFor(BROWSE, RemoteKeys.DPAD_DOWN, Gesture.LONG))
        // A PIN dialog in settings reads the digits itself.
        assertEquals(RemoteAction.NAVIGATE, mapping.actionFor(SETTINGS, RemoteKeys.DIGITS.first(), Gesture.SHORT))
    }

    @Test
    fun theGlobalSettingNeverReachesAProtectedKey() {
        val global = knownKeys.flatMap { k -> Gesture.entries.map { KeyPress(k, it) to RemoteAction.GUIDE } }.toMap()
        val mapping = RemoteMapping(global = global)

        for (c in listOf(BROWSE, VOD_BROWSE, SETTINGS)) {
            assertEquals(RemoteAction.NAVIGATE, mapping.actionFor(c, RemoteKeys.DPAD_UP, Gesture.SHORT), c.id)
            assertEquals(RemoteAction.GO_BACK, mapping.actionFor(c, RemoteKeys.BACK, Gesture.SHORT), c.id)
        }
        for (k in knownKeys) for (g in Gesture.entries) {
            assertTrue(mapping.actionFor(SETTINGS, k, g) != RemoteAction.GUIDE, "global reached settings on $k $g")
        }
    }

    private fun assertBackLeaves(mapping: RemoteMapping, what: String) {
        for ((c, action) in leaving) {
            assertEquals(action, mapping.actionFor(c, RemoteKeys.BACK, Gesture.SHORT), "Back in ${c.id} after $what")
        }
    }

    @Test
    fun noSingleOverrideOrGlobalSettingTakesBackAway() {
        for (c in RemoteContext.entries) for (k in knownKeys) for (g in Gesture.entries) for (a in RemoteAction.entries) {
            val binding = KeyBinding(c, k, g)
            if (!NavigationGuard.allows(binding)) continue
            assertBackLeaves(RemoteMapping(mapOf(binding to a)), "$binding → $a")
        }
        for (k in knownKeys) for (g in Gesture.entries) for (a in RemoteAction.entries) {
            assertBackLeaves(RemoteMapping(global = mapOf(KeyPress(k, g) to a)), "global $k $g → $a")
        }
    }

    @Test
    fun silencingEverythingAllowedAtOnceKeepsBack() {
        val overrides = RemoteContext.entries.flatMap { c ->
            knownKeys.flatMap { k -> Gesture.entries.map { KeyBinding(c, k, it) } }
        }.filter(NavigationGuard::allows).associateWith { RemoteAction.NONE }
        val global = knownKeys.flatMap { k -> Gesture.entries.map { KeyPress(k, it) to RemoteAction.NONE } }.toMap()

        assertBackLeaves(RemoteMapping(overrides, global), "everything set to NONE")
    }
}
