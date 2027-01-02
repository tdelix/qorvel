package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.waitUntilExactlyOneExists
import io.github.zimbrel.qorvel.core.remote.Gesture
import io.github.zimbrel.qorvel.core.remote.KeyBinding
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.core.remote.RemoteMapping
import io.github.zimbrel.qorvel.tv.channels.LIST_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.channels.LIST_GROUPS_TAG
import io.github.zimbrel.qorvel.tv.profiles.PIN_FIELD_TAG
import io.github.zimbrel.qorvel.tv.remote.RemoteControls
import io.github.zimbrel.qorvel.tv.settings.GESTURE_HELP_TAG
import io.github.zimbrel.qorvel.tv.settings.REMOTE_TABLE_TAG
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the remote does, read from the settings: nothing there is a setting, and it follows what was set. */
@OptIn(ExperimentalTestApi::class)
class GestureHelpScreenTest : ProfilesAppTest() {

    private fun says(text: String) = compose.onAllNodes(hasContentDescription(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun awaitSaid(text: String) = compose.waitUntil(TIMEOUT_MS) { says(text) }

    /** The whole of what is read aloud, not a part of it. */
    private fun awaitSaidAlone(text: String) = compose.waitUntilExactlyOneExists(hasContentDescription(text), TIMEOUT_MS)

    /** The first of its section. */
    private fun openHelp() {
        openSettings("Boutons et gestes")
        press(Remote.OK, Remote.OK)
        compose.waitUntilExactlyOneExists(hasTestTag(GESTURE_HELP_TAG), TIMEOUT_MS)
        awaitSaid("Direct. ")
    }

    private fun closeHelp() {
        back()
        awaitFocus("Aide des gestes")
        compose.onNode(hasTestTag(GESTURE_HELP_TAG)).assertDoesNotExist()
        leaveSettings("Boutons et gestes")
        awaitCursor("Delta")
    }

    private fun set(vararg changes: Pair<KeyBinding, RemoteAction>) {
        val mapping = changes.fold(graph.remote.value.mapping) { mapping, (key, action) -> mapping.with(key, action) }
        assertEquals(SettingEnd.DONE, runBlocking { graph.changeRemote({ it.copy(mapping = mapping) }).await() })
    }

    /** All that is read aloud from the first line of the tab to the last. */
    private fun linesOfTheTab(): List<String> {
        val read = mutableListOf(spoken())
        repeat(60) {
            press(Remote.DOWN)
            spoken().let { if (it != read.last()) read += it }
        }
        return read
    }

    private fun spoken() = compose.onNode(hasContentDescription(" : ", substring = true)).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()

    @Test
    fun theHelpIsTwoPressesFromTheSettingsWithATabForEachScreen() {
        graph = app.start()
        showPortal()
        openHelp()
        awaitSaid("Réglages : 4 appuis (Retour, Retour, Haut, OK). Quitter QorveL : 2 appuis (Retour tenu, OK). Revenir au direct depuis un autre écran : 1 appui (Retour tenu). Haut, 1 appui : Chaîne précédente")

        // Nothing is before the first tab nor after the last one.
        press(Remote.LEFT)
        awaitSaid("Direct. ")
        press(Remote.RIGHT)
        awaitSaid("Replay. Barre · Haut : ligne de temps, Gauche et Droite s’y déplacent · OK : bouton choisi. Retour : fermer la barre, puis revenir au direct. Haut, 1 appui : Barre de lecture")
        for (tab in listOf("Liste des chaînes", "Guide", "Films", "Recherche", "Réglages")) {
            press(Remote.RIGHT)
            val end = if (tab == "Réglages") "puis ferme les réglages" else "jusqu’au menu principal"
            awaitSaid("$tab. Retour : remonte d’un niveau, $end · Retour tenu : revenir au direct. ")
            assertEquals(tab, tab in listOf("Guide", "Recherche"), says("Fiche d’un programme · Haut et bas : lire la suite. "))
            compose.onNode(hasTestTag(GESTURE_HELP_TAG)).assertIsFocused()
        }
        press(Remote.RIGHT)
        awaitSaid("Réglages. ")
        press(Remote.LEFT)
        awaitSaid("Recherche. ")
        closeHelp()
    }

    /** A line is read alone, the tab having been; OK sets nothing. */
    @Test
    fun theLinesAreReadOneByOneAndNothingIsSet() {
        graph = app.start()
        showPortal()
        openHelp()
        press(Remote.DOWN, Remote.UP)
        awaitSaidAlone("Haut, 1 appui : Chaîne précédente")
        press(Remote.OK)
        awaitSaidAlone("Haut, 1 appui : Chaîne précédente")
        compose.onNode(hasTestTag(GESTURE_HELP_TAG)).assertIsFocused()

        val lines = linesOfTheTab()
        for (line in listOf(
            "OK, 1 appui : Bandeau affiché : l’ouvrir en grand", "OK, tenu : Choisir la qualité", "Retour, tenu : Quitter QorveL, fixe", "Retour, 2 appuis rapides : Quitter la chaîne",
        )) assertTrue("$line in $lines", line in lines)
        assertEquals("0 à 9, 1 appui : Numéro de chaîne", lines.last())
        assertEquals(RemoteControls(), graph.remote.value)
    }

    /** The list has one column: its arrows are named after what they show, the groups over the channels on one side. */
    @Test
    fun theArrowsOfTheListAreSaidToLeadWhereTheyDo() {
        graph = app.start()
        showPortal()
        openHelp()
        press(Remote.RIGHT, Remote.RIGHT)
        awaitSaid("Liste des chaînes. ")
        val lines = linesOfTheTab()
        assertTrue("$lines", lines.containsAll(listOf("Gauche, 1 appui : Vers les groupes, fixe", "Droite, 1 appui : Vers les programmes, fixe")))
        closeHelp()

        press(Remote.LEFT)
        compose.waitUntilExactlyOneExists(hasTestTag(LIST_CURSOR_TAG) and hasAnyAncestor(hasTestTag(LIST_GROUPS_TAG)), TIMEOUT_MS)
        press(Remote.RIGHT)
        compose.waitUntilDoesNotExist(hasTestTag(LIST_CURSOR_TAG) and hasAnyAncestor(hasTestTag(LIST_GROUPS_TAG)), TIMEOUT_MS)
    }

    /** What is set for a movie that plays is not fixed, as the list and the card are. */
    @Test
    fun theMoviesHaveTheirTab() {
        graph = app.start()
        showPortal()
        openHelp()
        press(Remote.RIGHT, Remote.RIGHT, Remote.RIGHT, Remote.RIGHT)
        awaitSaid("Films. $MOVIES_HEAD Haut, 1 appui : Liste et fiche : Naviguer, fixe")
        val lines = linesOfTheTab()
        for (line in listOf(
            "Bas, 1 appui : Liste et fiche : Naviguer, fixe", "OK, 1 appui : Pendant un film : Pause ou lecture", "Retour, 1 appui : Pendant un film : Arrêter",
            "Haut, 1 appui : Pendant un film : Barre de lecture", "Bas, 1 appui : Pendant un film : Barre de lecture",
            "Gauche, 1 appui : Pendant un film : Barre de lecture", "Droite, 1 appui : Pendant un film : Barre de lecture",
            "Retour rapide, 1 appui : Pendant un film : Reculer de 10 s", "Avance rapide, 1 appui : Pendant un film : Avancer de 10 s",
            "Retour, tenu : Revenir au direct, fixe", "Lecture/Pause, 1 appui : Pendant un film : Pause ou lecture",
        )) assertTrue("$line in $lines", line in lines)
    }

    /** A replay goes by minutes, where a movie does by ten seconds. */
    @Test
    fun theReplayHasItsTab() {
        graph = app.start()
        showPortal()
        openHelp()
        press(Remote.RIGHT)
        awaitSaid("Replay. ")
        val lines = linesOfTheTab()
        for (line in listOf(
            "Retour rapide, 1 appui : Reculer de 1 min", "Avance rapide, 1 appui : Avancer de 1 min", "Retour, 1 appui : Revenir au direct", "Retour, tenu : Quitter QorveL, fixe",
            "Guide, 1 appui : Guide",
        )) assertTrue("$line in $lines", line in lines)
    }

    /** Up still leads to the line of the bar once it shows: what it is set to do is said to hold until then. */
    @Test
    fun whatUpIsSetToDoInAMovieIsSaidWithTheBarHidden() {
        graph = app.start()
        showPortal()
        set(KeyBinding(RemoteContext.VOD_PLAYER, RemoteKeys.DPAD_UP, Gesture.SHORT) to RemoteAction.AUDIO_TRACK)
        openHelp()
        press(Remote.RIGHT, Remote.RIGHT, Remote.RIGHT, Remote.RIGHT)
        awaitSaid("Films. $MOVIES_HEAD Haut, 1 appui : Liste et fiche : Naviguer, fixe")
        val lines = linesOfTheTab()
        for (line in listOf("Haut, 1 appui : Film, barre masquée : Piste audio", "Bas, 1 appui : Pendant un film : Barre de lecture")) assertTrue("$line in $lines", line in lines)
    }

    @Test
    fun whatIsSetIsSaidAsTheHelpOpensAgainUntilItIsTakenBack() {
        graph = app.start()
        showPortal()
        openHelp()
        closeHelp()

        set(
            KeyBinding(RemoteContext.LIVE, RemoteKeys.DPAD_UP, Gesture.SHORT) to RemoteAction.SEARCH,
            KeyBinding(RemoteContext.LIVE_OVERLAY, RemoteKeys.DPAD_DOWN, Gesture.SHORT) to RemoteAction.NONE,
            KeyBinding(RemoteContext.LIVE, RemoteKeys.GUIDE, Gesture.SHORT) to RemoteAction.NONE,
        )
        openHelp()
        awaitSaid("Haut, 1 appui : Recherche")
        val lines = linesOfTheTab()
        assertTrue("$lines", "Bas, 1 appui : Bandeau masqué : Chaîne suivante" in lines)
        assertTrue("silenced: $lines", lines.none { it.startsWith("Guide, 1 appui") })
        closeHelp()

        assertEquals(SettingEnd.DONE, runBlocking { graph.changeRemote({ RemoteControls(RemoteMapping()) }).await() })
        openHelp()
        awaitSaid("Haut, 1 appui : Chaîne précédente")
        assertTrue(linesOfTheTab().any { it.startsWith("Guide, 1 appui") })
    }

    /** Whatever Back leads to on the live screen, the ways that start by it are said while they are right alone. */
    @Test
    fun theWaysAreNotSaidOnceBackLeadsElsewhere() {
        graph = app.start()
        showPortal()
        set(KeyBinding(RemoteContext.LIVE, RemoteKeys.BACK, Gesture.SHORT) to RemoteAction.GUIDE)
        openHelp()
        assertFalse(says("4 appuis"))
    }

    @Test
    fun aChildReadsItWithoutAPin() {
        graph = app.start()
        showPortal()
        val child = child()
        runBlocking { assertTrue(graph.useProfile(child).await()) }
        awaitCursor("Delta")
        openHelp()
        press(Remote.OK, Remote.RIGHT, Remote.RIGHT, Remote.OK)
        awaitSaid("Liste des chaînes. ")
        // No movie in its main menu, nor here.
        for (tab in listOf("Guide", "Recherche", "Réglages")) {
            press(Remote.RIGHT)
            awaitSaid("$tab. ")
        }
        compose.onNode(hasTestTag(PIN_FIELD_TAG)).assertDoesNotExist()
        compose.onNode(hasTestTag(REMOTE_TABLE_TAG)).assertDoesNotExist()
    }

    private companion object {
        /** What is said of the movies above their lines, the bar of one that plays last. */
        const val MOVIES_HEAD = "Retour : remonte d’un niveau, jusqu’au menu principal · Retour tenu : revenir au direct. " +
            "Barre de lecture · Haut : ligne de temps, où Gauche et Droite avancent ou reculent · OK : bouton choisi."
    }
}
