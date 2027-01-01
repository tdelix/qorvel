package io.github.zimbrel.qorvel.tv.remote

import io.github.zimbrel.qorvel.core.remote.CONTEXTS_WITH_A_SCREEN
import io.github.zimbrel.qorvel.core.remote.Gesture
import io.github.zimbrel.qorvel.core.remote.KeyBinding
import io.github.zimbrel.qorvel.core.remote.KeyPress
import io.github.zimbrel.qorvel.core.remote.NavigationGuard
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.core.remote.RemoteMapping
import io.github.zimbrel.qorvel.core.remote.actionOn
import io.github.zimbrel.qorvel.core.remote.choicesFor
import io.github.zimbrel.qorvel.core.remote.keptEverywhere
import io.github.zimbrel.qorvel.core.remote.serves
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the table of the remote offers for a key, and what it says the key does. */
class RemoteControlsTest {

    private val red = RemoteKeys.COLOURS.first()

    private fun RemoteMapping.felt(context: RemoteContext, keyCode: Int, gesture: Gesture) = GestureDetector.felt(this, context, keyCode, gesture)

    private fun mapping(context: RemoteContext, keyCode: Int, gesture: Gesture, action: RemoteAction = RemoteAction.GUIDE) =
        RemoteMapping(mapOf(KeyBinding(context, keyCode, gesture) to action))

    @Test
    fun whatKeepsItsRoleIsOfferedNothingAndTheRestWhatItsScreenDoes() {
        for (context in RemoteContext.entries) for (key in RemoteKeys.ARROWS + RemoteKeys.DPAD_CENTER + RemoteKeys.BACK + red) for (gesture in Gesture.entries) {
            val choices = choicesFor(context, KeyPress(key, gesture))
            if (NavigationGuard.allows(KeyBinding(context, key, gesture))) {
                assertEquals("$context $key $gesture", listOf(null, RemoteAction.NONE), choices.take(2))
                assertEquals("$context $key $gesture", choices.distinct(), choices)
                assertTrue("one name for the two guides, and no digit for a key that is none", choices.none { it == RemoteAction.MINI_GUIDE || it == RemoteAction.NUMBER_ENTRY || it == RemoteAction.SEEK_TO_PERCENT })
            } else {
                assertEquals("$context $key $gesture", emptyList<RemoteAction?>(), choices)
            }
        }
        assertTrue(RemoteAction.LAST_CHANNEL in choicesFor(RemoteContext.LIVE, KeyPress(red, Gesture.SHORT)))
        assertEquals(choicesFor(RemoteContext.LIVE, KeyPress(red, Gesture.SHORT)), choicesFor(RemoteContext.LIVE_OVERLAY, KeyPress(red, Gesture.SHORT)))
        for (context in listOf(RemoteContext.LIVE, RemoteContext.LIVE_CHANNELS, RemoteContext.GUIDE)) assertTrue("$context", RemoteAction.SWITCH_PROFILE in choicesFor(context, KeyPress(red, Gesture.SHORT)))
        assertTrue(choicesFor(null, KeyPress(RemoteKeys.DPAD_UP, Gesture.SHORT)).containsAll(listOf(null, RemoteAction.LAST_CHANNEL, RemoteAction.NEXT_GROUP, RemoteAction.PREVIOUS_GROUP)))
        assertTrue(choicesFor(RemoteContext.GUIDE, KeyPress(red, Gesture.SHORT)).containsAll(listOf(RemoteAction.NEXT_GROUP, RemoteAction.PREVIOUS_GROUP)))
    }

    /** A long Back goes back to live, and asks to leave the app from there: the table offers nothing for it, its column for every screen included, and says both. */
    @Test
    fun aLongBackIsOfferedNothingAndSaysItGoesToLiveOrAsksToLeave() {
        val press = KeyPress(RemoteKeys.BACK, Gesture.LONG)
        assertEquals(emptyList<RemoteAction?>(), choicesFor(null, press))
        assertEquals(setOf(RemoteAction.QUIT, RemoteAction.BACK_TO_LIVE), keptEverywhere(press))
        for (context in CONTEXTS_WITH_A_SCREEN) {
            assertEquals("$context", emptyList<RemoteAction?>(), choicesFor(context, press))
            val does = if (context in setOf(RemoteContext.LIVE, RemoteContext.LIVE_OVERLAY, RemoteContext.LIVE_TIMESHIFT)) RemoteAction.QUIT else RemoteAction.BACK_TO_LIVE
            assertEquals("$context", does, RemoteMapping().felt(context, RemoteKeys.BACK, Gesture.LONG))
        }
        assertEquals("the arrows are free on the live screen", emptySet<RemoteAction>(), keptEverywhere(KeyPress(RemoteKeys.DPAD_UP, Gesture.SHORT)))
        assertTrue(RemoteAction.QUIT !in choicesFor(RemoteContext.LIVE, KeyPress(red, Gesture.SHORT)))
    }

    /** Given to a key for every screen, it is left out on live, which it would only ask to leave. */
    @Test
    fun aKeyThatGoesBackToLiveIsTheLiveScreensOwnThere() {
        val everywhere = RemoteMapping(global = mapOf(KeyPress(red, Gesture.SHORT) to RemoteAction.BACK_TO_LIVE))
        for (context in listOf(RemoteContext.LIVE_CHANNELS, RemoteContext.GUIDE, RemoteContext.BROWSE)) {
            assertEquals("$context", RemoteAction.BACK_TO_LIVE, everywhere.felt(context, red, Gesture.SHORT))
        }
        for (context in listOf(RemoteContext.LIVE, RemoteContext.LIVE_OVERLAY)) assertNull("$context", everywhere.felt(context, red, Gesture.SHORT))
    }

    /** Back goes up in the list; the key that closes it at once may still be given to another. */
    @Test
    fun aShortBackGoesUpInTheListAndClosingItIsStillOffered() {
        assertEquals(RemoteAction.GO_BACK, RemoteMapping().felt(RemoteContext.LIVE_CHANNELS, RemoteKeys.BACK, Gesture.SHORT))
        assertEquals(emptyList<RemoteAction?>(), choicesFor(RemoteContext.LIVE_CHANNELS, KeyPress(RemoteKeys.BACK, Gesture.SHORT)))
        assertTrue(choicesFor(RemoteContext.LIVE_CHANNELS, KeyPress(red, Gesture.SHORT)).containsAll(listOf(RemoteAction.GO_BACK, RemoteAction.CLOSE_CHANNEL_LIST)))
    }

    /** The same in the guide, where going back to live at once may still be given to another key. */
    @Test
    fun aShortBackGoesUpInTheGuideAndTheWayToLiveIsStillOffered() {
        assertEquals(RemoteAction.GO_BACK, RemoteMapping().felt(RemoteContext.GUIDE, RemoteKeys.BACK, Gesture.SHORT))
        assertEquals(emptyList<RemoteAction?>(), choicesFor(RemoteContext.GUIDE, KeyPress(RemoteKeys.BACK, Gesture.SHORT)))
        assertTrue(choicesFor(RemoteContext.GUIDE, KeyPress(red, Gesture.SHORT)).containsAll(listOf(RemoteAction.GO_BACK, RemoteAction.BACK_TO_LIVE)))
    }

    /** Every key keeps its role in the settings: the table says what Back does there, and offers nothing for it. */
    @Test
    fun aShortBackGoesUpInTheSettings() {
        assertEquals(RemoteAction.GO_BACK, RemoteMapping().felt(RemoteContext.SETTINGS, RemoteKeys.BACK, Gesture.SHORT))
        assertEquals(emptyList<RemoteAction?>(), choicesFor(RemoteContext.SETTINGS, KeyPress(RemoteKeys.BACK, Gesture.SHORT)))
    }

    /** Said or not, a screen that does nothing of it has its key back. */
    @Test
    fun theSettingForEveryScreenIsLeftOutWhereItWouldDoNothing() {
        val everywhere = RemoteMapping(global = mapOf(KeyPress(red, Gesture.SHORT) to RemoteAction.LAST_CHANNEL))
        assertEquals(RemoteAction.LAST_CHANNEL, everywhere.felt(RemoteContext.LIVE, red, Gesture.SHORT))
        for (context in listOf(RemoteContext.LIVE_CHANNELS, RemoteContext.GUIDE, RemoteContext.BROWSE)) assertNull("$context", everywhere.felt(context, red, Gesture.SHORT))
    }

    /** For the movie alone or for every screen, where the others make nothing of it; there are no episodes yet. */
    @Test
    fun whatAMovieDoesIsOfferedForItAndForEveryScreen() {
        val ofMovies = listOf(
            RemoteAction.PLAY_PAUSE, RemoteAction.SEEK_BACK, RemoteAction.SEEK_FORWARD, RemoteAction.SHOW_PLAYBACK_BAR, RemoteAction.STOP, RemoteAction.AUDIO_TRACK, RemoteAction.SUBTITLES,
        )
        for (context in listOf(null, RemoteContext.VOD_PLAYER)) {
            val choices = choicesFor(context, KeyPress(red, Gesture.SHORT))
            assertTrue("$context", choices.containsAll(ofMovies))
            assertTrue("$context", RemoteAction.NEXT_EPISODE !in choices && RemoteAction.SEEK_TO_PERCENT !in choices)
            assertTrue("$context", RemoteAction.SEEK_TO_PERCENT in choicesFor(context, KeyPress(RemoteKeys.DIGITS[3], Gesture.SHORT)))
        }
        val everywhere = RemoteMapping(global = mapOf(KeyPress(red, Gesture.SHORT) to RemoteAction.SEEK_FORWARD))
        assertEquals(RemoteAction.SEEK_FORWARD, everywhere.felt(RemoteContext.VOD_PLAYER, red, Gesture.SHORT))
        assertNull(everywhere.felt(RemoteContext.LIVE, red, Gesture.SHORT))
        assertNull(RemoteMapping().felt(RemoteContext.VOD_PLAYER, RemoteKeys.CHANNEL_UP, Gesture.SHORT))
    }

    /** The menu of a channel that was found; a setting for every screen keeps it there. */
    @Test
    fun theMenuIsServedInTheSearch() {
        assertTrue(serves(RemoteContext.BROWSE, RemoteAction.MENU))
        assertEquals(RemoteAction.MENU, RemoteMapping().felt(RemoteContext.BROWSE, RemoteKeys.DPAD_CENTER, Gesture.LONG))
        assertTrue(RemoteAction.MENU in choicesFor(RemoteContext.BROWSE, KeyPress(red, Gesture.SHORT)))
        assertEquals(RemoteAction.MENU, RemoteMapping(global = mapOf(KeyPress(red, Gesture.SHORT) to RemoteAction.MENU)).actionOn(RemoteContext.BROWSE, red, Gesture.SHORT))
    }

    @Test
    fun whatNoScreenDoesYetIsNotSaid() {
        assertNull("the search types no number", RemoteMapping().felt(RemoteContext.BROWSE, RemoteKeys.DIGITS.first(), Gesture.SHORT))
        assertEquals(RemoteAction.MENU, RemoteMapping().felt(RemoteContext.LIVE_CHANNELS, RemoteKeys.DPAD_CENTER, Gesture.LONG))
    }

    /** A long OK lists them; the banner in full, which it opened before, may be given to any key, and to one set for every screen. */
    @Test
    fun theQualitiesAndTheBannerInFullAreOfferedOverTheLive() {
        for (context in listOf(RemoteContext.LIVE, RemoteContext.LIVE_OVERLAY)) {
            assertEquals("$context", RemoteAction.QUALITIES, RemoteMapping().felt(context, RemoteKeys.DPAD_CENTER, Gesture.LONG))
            assertTrue("$context", choicesFor(context, KeyPress(red, Gesture.SHORT)).containsAll(listOf(RemoteAction.QUALITIES, RemoteAction.MENU)))
        }
        val everywhere = RemoteMapping(global = mapOf(KeyPress(red, Gesture.SHORT) to RemoteAction.MENU))
        assertEquals(RemoteAction.MENU, everywhere.actionOn(RemoteContext.LIVE, red, Gesture.SHORT))
        assertFalse("the list has none", serves(RemoteContext.LIVE_CHANNELS, RemoteAction.QUALITIES))
    }

    /** They have no key by default. */
    @Test
    fun theSoundAndTheSubtitlesAreOfferedOverTheLive() {
        val press = KeyPress(red, Gesture.SHORT)
        for (action in listOf(RemoteAction.AUDIO_TRACK, RemoteAction.SUBTITLES)) {
            for (context in listOf(RemoteContext.LIVE, RemoteContext.LIVE_OVERLAY)) assertTrue("$action $context", action in choicesFor(context, press))
            assertFalse("$action", serves(RemoteContext.GUIDE, action))
            assertEquals("$action", action, mapping(RemoteContext.LIVE, red, Gesture.SHORT, action).actionOn(RemoteContext.LIVE, red, Gesture.SHORT))
        }
    }

    /** A long OK opens it by default; any key may be given it, and a setting for every screen keeps it there. */
    @Test
    fun theSheetOfAProgrammeIsOfferedInTheGuide() {
        assertTrue(serves(RemoteContext.GUIDE, RemoteAction.PROGRAM_INFO))
        assertTrue(RemoteAction.PROGRAM_INFO in choicesFor(RemoteContext.GUIDE, KeyPress(red, Gesture.SHORT)))
        val everywhere = RemoteMapping(global = mapOf(KeyPress(red, Gesture.SHORT) to RemoteAction.PROGRAM_INFO))
        assertEquals(RemoteAction.PROGRAM_INFO, everywhere.actionOn(RemoteContext.GUIDE, red, Gesture.SHORT))
    }

    /** The live screen goes to a channel by its number; only a digit is offered to type one. */
    @Test
    fun theDigitsTypeANumberOnTheLiveScreen() {
        for (context in listOf(RemoteContext.LIVE, RemoteContext.LIVE_OVERLAY)) {
            assertTrue("$context", serves(context, RemoteAction.NUMBER_ENTRY))
            assertEquals("$context", RemoteAction.NUMBER_ENTRY, RemoteMapping().felt(context, RemoteKeys.DIGITS.first(), Gesture.SHORT))
            assertTrue("$context", RemoteAction.NUMBER_ENTRY in choicesFor(context, KeyPress(RemoteKeys.DIGITS.last(), Gesture.SHORT)))
            assertTrue("$context", RemoteAction.NUMBER_ENTRY !in choicesFor(context, KeyPress(red, Gesture.SHORT)))
        }
        assertTrue(RemoteAction.NUMBER_ENTRY in choicesFor(null, KeyPress(RemoteKeys.DIGITS.first(), Gesture.SHORT)))
        assertTrue(RemoteAction.NUMBER_ENTRY !in choicesFor(null, KeyPress(red, Gesture.SHORT)))
    }

    /** The list and the guide go to a channel by its number too: the settings say so, and offer it there. */
    @Test
    fun theDigitsTypeANumberInTheListAndTheGuide() {
        val everywhere = RemoteMapping(global = mapOf(KeyPress(red, Gesture.SHORT) to RemoteAction.LAST_CHANNEL))
        for (context in listOf(RemoteContext.LIVE_CHANNELS, RemoteContext.GUIDE)) {
            assertTrue("$context", serves(context, RemoteAction.NUMBER_ENTRY))
            assertEquals("$context", RemoteAction.NUMBER_ENTRY, everywhere.felt(context, RemoteKeys.DIGITS.first(), Gesture.SHORT))
            assertTrue("$context", RemoteAction.NUMBER_ENTRY in choicesFor(context, KeyPress(RemoteKeys.DIGITS.last(), Gesture.SHORT)))
        }
    }

    /** The detector keeps the whole press of a key with a long or a double one: its short press is said to do nothing. */
    @Test
    fun aShortPressLostToALongOrDoubleOneIsSaidToDoNothing() {
        assertNull(RemoteMapping().felt(RemoteContext.LIVE, red, Gesture.SHORT))
        for (gesture in listOf(Gesture.LONG, Gesture.DOUBLE)) assertEquals("$gesture", RemoteAction.NONE, mapping(RemoteContext.LIVE, red, gesture).felt(RemoteContext.LIVE, red, Gesture.SHORT))
        assertEquals(RemoteAction.PREVIOUS_CHANNEL, mapping(RemoteContext.LIVE, RemoteKeys.DPAD_UP, Gesture.LONG).felt(RemoteContext.LIVE, RemoteKeys.DPAD_UP, Gesture.SHORT))
    }

    /** The short press goes to the screen at once: a long one can come with it, not a second one. */
    @Test
    fun theKeysTheScreenReadsHaveALongPressAndNoDoubleOne() {
        val up = RemoteKeys.DPAD_UP
        assertEquals(RemoteAction.GUIDE, mapping(RemoteContext.LIVE_CHANNELS, up, Gesture.LONG).felt(RemoteContext.LIVE_CHANNELS, up, Gesture.LONG))
        assertEquals(RemoteAction.NAVIGATE, mapping(RemoteContext.LIVE_CHANNELS, up, Gesture.LONG).felt(RemoteContext.LIVE_CHANNELS, up, Gesture.SHORT))
        assertEquals(RemoteAction.NAVIGATE, mapping(RemoteContext.LIVE_CHANNELS, up, Gesture.DOUBLE).felt(RemoteContext.LIVE_CHANNELS, up, Gesture.DOUBLE))
    }
}
