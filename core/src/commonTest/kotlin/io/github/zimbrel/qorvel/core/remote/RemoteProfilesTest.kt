package io.github.zimbrel.qorvel.core.remote

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The ready-made remote profiles, bundled as JSON. */
class RemoteProfilesTest {

    private fun profile(id: String) = RemoteProfiles.all.single { it.id == id }

    @Test
    fun theFourProfilesAreBundled() {
        assertEquals(listOf("firetv", "formuler", "generic", "shield"), RemoteProfiles.all.map { it.id }.sorted())
    }

    @Test
    fun everyProfilePassesTheNavigationGuard() {
        for (profile in RemoteProfiles.all) {
            for (binding in profile.mapping.overrides.keys) {
                assertTrue(NavigationGuard.allows(binding), "${profile.id}: $binding is protected")
            }
        }
    }

    @Test
    fun theGenericProfileKeepsTheDefaults() {
        val generic = profile("generic").mapping
        assertTrue(generic.overrides.isEmpty())
        assertTrue(generic.global.isEmpty())
    }

    @Test
    fun fireTvBindsItsMenuAndMediaKeysGlobally() {
        val fireTv = profile("firetv").mapping
        assertEquals(RemoteAction.MENU, fireTv.actionFor(RemoteContext.LIVE, RemoteKeys.MENU, Gesture.SHORT))
        assertEquals(RemoteAction.SEEK_BACK, fireTv.actionFor(RemoteContext.VOD_PLAYER, RemoteKeys.MEDIA_REWIND, Gesture.SHORT))
    }

    @Test
    fun shieldFastForwardReachesTimeShiftedLive() {
        val shield = profile("shield").mapping
        assertEquals(
            RemoteAction.SEEK_FORWARD,
            shield.actionFor(RemoteContext.LIVE_TIMESHIFT, RemoteKeys.MEDIA_FAST_FORWARD, Gesture.SHORT),
        )
    }

    @Test
    fun onlyFormulerHasKeysToSurvey() {
        assertEquals(
            listOf("PROG_RED", "PROG_GREEN", "PROG_YELLOW", "PROG_BLUE", "MY"),
            profile("formuler").keysToSurvey,
        )
        for (id in listOf("generic", "shield", "firetv")) assertTrue(profile(id).keysToSurvey.isEmpty(), id)
    }
}
