package io.github.zimbrel.qorvel.tv

import android.view.KeyEvent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.remote.Gesture
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.core.remote.RemoteStore
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.tv.guide.GUIDE_TAG
import io.github.zimbrel.qorvel.tv.remote.RemoteControls
import io.github.zimbrel.qorvel.tv.settings.REMOTE_TABLE_TAG
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The table of the remote in the settings, and what the keys then do over the whole app. */
@OptIn(ExperimentalTestApi::class)
class RemoteSettingsTest : ProfilesAppTest() {

    private fun tap(keyCode: Int) {
        compose.onAllNodes(isFocused() and inFront()).onLast().performKeyInput { pressKey(Key(keyCode)) }
        compose.waitForIdle()
    }

    private fun says(text: String) = compose.onAllNodes(hasContentDescription(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun awaitSaid(text: String) = compose.waitUntil(TIMEOUT_MS) { says(text) }

    private fun awaitTag(tag: String) = compose.waitUntilExactlyOneExists(hasTestTag(tag), TIMEOUT_MS)

    /** Over the sections of the settings, from a channel of the list. */
    private fun openTable() {
        openSettings("Télécommande")
        press(Remote.RIGHT)
        awaitFocus("Boutons")
        press(Remote.OK)
        awaitTag(REMOTE_TABLE_TAG)
        awaitSaid("Haut · Direct · Appui court · Chaîne précédente")
    }

    private fun closeToTheList() {
        back()
        awaitFocus("Boutons")
        leaveSettings("Télécommande")
        press(Remote.RIGHT, Remote.RIGHT)
        awaitCursor("Delta")
    }

    private fun learn(keyCode: Int) {
        repeat(30) { if (!says("Apprendre un bouton")) press(Remote.DOWN) }
        press(Remote.OK)
        awaitSaid("Appuyez sur le bouton")
        tap(keyCode)
    }

    private fun pick(action: String) {
        repeat(30) { if (compose.onAllNodes(hasContentDescription(action)).fetchSemanticsNodes().isEmpty()) press(Remote.DOWN) }
        compose.onNode(hasContentDescription(action)).assertExists()
        press(Remote.OK)
    }

    private fun does(context: RemoteContext, keyCode: Int, gesture: Gesture = Gesture.SHORT) = graph.remote.value.mapping.actionFor(context, keyCode, gesture)

    private fun awaitDoes(action: RemoteAction?, context: RemoteContext, keyCode: Int, gesture: Gesture = Gesture.SHORT) =
        compose.waitUntil(TIMEOUT_MS) { does(context, keyCode, gesture) == action }

    private fun stored(key: String) = runBlocking { DeviceSettingStore(graph.database.await(), app.clock).get(key) }

    private fun watch() {
        watchFullScreen { press(Remote.OK) }
        awaitTag(PLAYER_TAG)
    }

    @Test
    fun aKeyThatIsLearnedServesAtOnceOnItsScreenAloneAndIsKept() {
        val key = AesGcmCipher.sessionKey()
        graph = app.start(key)
        showPortal()
        openTable()
        learn(BUTTON)
        awaitSaid("Touche $BUTTON · Direct · Appui court · Rien de réglé")
        pick("Changer de profil")
        awaitDoes(RemoteAction.SWITCH_PROFILE, RemoteContext.LIVE, BUTTON)
        awaitSaid("Touche $BUTTON · Direct · Appui court · Changer de profil")
        closeToTheList()
        tap(BUTTON)
        awaitCursor("Delta")
        watch()
        tap(BUTTON)
        awaitFocus("Profil principal")
        close()

        graph = app.start(key)
        show()
        awaitCursor("Delta")
        watch()
        tap(BUTTON)
        awaitFocus("Profil principal")
    }

    /** What a long OK does over the live may be given to a button, under its name. */
    @Test
    fun theChoiceOfTheQualityIsGivenToAButton() {
        graph = app.start()
        showPortal()
        openTable()
        learn(BUTTON)
        awaitSaid("Touche $BUTTON · Direct · Appui court · Rien de réglé")
        pick("Choisir la qualité")
        awaitDoes(RemoteAction.QUALITIES, RemoteContext.LIVE, BUTTON)
        awaitSaid("Touche $BUTTON · Direct · Appui court · Choisir la qualité")
    }

    /** Wherever nothing else is set for the key. */
    @Test
    fun theSettingForEveryScreenServesInTheListAndTheGuideUntilItIsTakenAway() {
        graph = app.start()
        showPortal()
        openTable()
        learn(RED)
        awaitSaid("Rouge · Direct")
        back()
        press(Remote.LEFT)
        awaitSaid("Rouge · Tous les écrans · Appui court · Rien de réglé")
        press(Remote.OK)
        pick("Changer de profil")
        awaitDoes(RemoteAction.SWITCH_PROFILE, RemoteContext.GUIDE, RED)
        closeToTheList()
        tap(RED)
        awaitFocus("Profil principal")
        press(Remote.OK)
        awaitCursor("Delta")
        tap(RemoteKeys.GUIDE)
        awaitTag(GUIDE_TAG)
        tap(RED)
        awaitFocus("Profil principal")
        press(Remote.OK)
        awaitTag(GUIDE_TAG)
        repeat(2) { back() }
        awaitCursor("Delta")

        openTable()
        repeat(30) { if (!says("Rouge")) press(Remote.DOWN) }
        press(Remote.LEFT, Remote.OK)
        awaitSaid("Ne sert que là où rien d’autre n’est réglé pour ce bouton.")
        awaitSaid("Aucun réglage")
        press(Remote.OK)
        awaitDoes(null, RemoteContext.GUIDE, RED)
        assertEquals(RemoteControls().mapping.global, graph.remote.value.mapping.global)
    }

    /** On live it asks to leave, elsewhere it goes back to live: the column for every screen says both, and offers nothing. */
    @Test
    fun theTableSaysWhatALongBackDoesAndOffersNothingForIt() {
        graph = app.start()
        showPortal()
        openTable()
        press(Remote.UP, Remote.RIGHT, Remote.DOWN)
        repeat(30) { if (!says("Retour · Direct")) press(Remote.DOWN) }
        awaitSaid("Retour · Direct · Appui long · Quitter QorveL")
        press(Remote.LEFT)
        awaitSaid("Retour · Tous les écrans · Appui long · Revenir au direct ou Quitter QorveL")
        press(Remote.OK)
        awaitSaid("Ce bouton garde son rôle ici")
        back()
        repeat(12) { if (!says("Retour · Guide")) press(Remote.RIGHT) }
        awaitSaid("Retour · Guide · Appui long · Revenir au direct")
    }

    /** Channel +/- of the guide goes to the next or previous group, and the table says so. */
    @Test
    fun theTableNamesWhatChannelUpAndDownDoInTheGuide() {
        graph = app.start()
        showPortal()
        openTable()
        repeat(30) { if (!says("Chaîne + · Direct · Appui court")) press(Remote.DOWN) }
        repeat(12) { if (!says("Chaîne + · Guide · Appui court")) press(Remote.RIGHT) }
        awaitSaid("Chaîne + · Guide · Appui court · Groupe suivant")
        press(Remote.DOWN)
        awaitSaid("Chaîne − · Guide · Appui court · Groupe précédent")
    }

    @Test
    fun aLongPressIsSetBesideTheShortOne() {
        graph = app.start()
        showPortal()
        openTable()
        press(Remote.UP, Remote.RIGHT, Remote.DOWN)
        awaitSaid("Haut · Direct · Appui long")
        press(Remote.OK)
        pick("Liste des chaînes")
        awaitDoes(RemoteAction.CHANNEL_LIST, RemoteContext.LIVE, RemoteKeys.DPAD_UP, Gesture.LONG)
        assertEquals(RemoteAction.PREVIOUS_CHANNEL, does(RemoteContext.LIVE, RemoteKeys.DPAD_UP))
    }

    /** Nothing chosen here may lock the viewer in: the way to this table stays. */
    @Test
    fun aKeyThatKeepsItsRoleSaysWhyAndTakesNoOther() {
        graph = app.start()
        showPortal()
        openTable()
        repeat(12) { if (!says("Liste des chaînes")) press(Remote.RIGHT) }
        press(Remote.OK)
        awaitSaid("garde son rôle ici")
        press(Remote.DOWN, Remote.OK)
        awaitSaid("Haut · Liste des chaînes · Appui court")
        assertEquals(RemoteControls(), graph.remote.value)
        assertEquals(null, stored(RemoteStore.MAPPING_KEY))
    }

    @Test
    fun theDelayIsKeptAndResettingPutsEverythingBack() {
        val key = AesGcmCipher.sessionKey()
        graph = app.start(key)
        showPortal()
        openTable()
        learn(RED)
        pick("Guide")
        awaitDoes(RemoteAction.GUIDE, RemoteContext.LIVE, RED)
        back()
        awaitFocus("Boutons")
        press(Remote.DOWN)
        awaitFocus("300 ms")
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(isFocused() and inFront() and hasText("300 ms")).fetchSemanticsNodes().size == 1 }
        press(Remote.DOWN, Remote.DOWN, Remote.OK)
        awaitNoDialog()
        awaitFocus("500 ms")
        assertEquals(500L, graph.remote.value.timing.doubleTapMillis)
        close()

        graph = app.start(key)
        show()
        awaitCursor("Delta")
        assertEquals(500L to RemoteAction.GUIDE, graph.remote.value.timing.doubleTapMillis to does(RemoteContext.LIVE, RED))
        openSettings("Télécommande")
        press(Remote.RIGHT, Remote.DOWN, Remote.DOWN)
        awaitFocus("Réinitialiser la télécommande")
        press(Remote.OK)
        awaitFocus("Annuler")
        press(Remote.OK)
        awaitNoDialog()
        assertEquals(500L, graph.remote.value.timing.doubleTapMillis)
        press(Remote.OK)
        awaitFocus("Annuler")
        repeat(3) { if (compose.onAllNodes(isFocused() and inFront() and hasText("Réinitialiser")).fetchSemanticsNodes().isEmpty()) press(Remote.DOWN) }
        press(Remote.OK)
        await("La télécommande est comme à l’origine.")
        assertEquals(300L, graph.remote.value.timing.doubleTapMillis)
        assertTrue(graph.remote.value.mapping.overrides.isEmpty())
        awaitFocus("Réinitialiser la télécommande")
    }

    /** The remote is that of the device, whoever holds it. */
    @Test
    fun aChildSetsAKeyWithThePinAlone() {
        graph = app.start()
        showPortal()
        val child = child()
        runBlocking { assertTrue(graph.useProfile(child).await()) }
        awaitCursor("Delta")
        assertEquals(SettingEnd.LOCKED, runBlocking { graph.changeRemote({ RemoteControls() }).await() })
        openTable()
        learn(RED)
        pick("Guide")
        awaitPin()
        press(Remote.DOWN, Remote.RIGHT, Remote.OK)
        awaitNoDialog()
        awaitSaid("Rouge · Direct · Appui court · Rien de réglé")
        assertEquals(RemoteControls(), graph.remote.value)

        press(Remote.OK)
        pick("Guide")
        awaitPin()
        pin(CODE)
        awaitDoes(RemoteAction.GUIDE, RemoteContext.LIVE, RED)
        awaitSaid("Rouge · Direct · Appui court · Guide")
        compose.onNode(hasTestTag(REMOTE_TABLE_TAG)).assertExists()
    }

    private companion object {
        val RED = RemoteKeys.COLOURS.first()

        const val BUTTON = KeyEvent.KEYCODE_BUTTON_5
    }
}
