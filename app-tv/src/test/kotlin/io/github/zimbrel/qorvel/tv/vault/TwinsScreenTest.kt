package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import io.github.zimbrel.qorvel.core.sync.TwinMerge
import io.github.zimbrel.qorvel.tv.live.passOf
import io.github.zimbrel.qorvel.tv.sources.OpenedFromSources
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What a household has twice, decided of with the remote alone. Fictive values only. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class TwinsScreenTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val remote by lazy { RemoteRobot(compose) }
    private var closed = 0
    private var locked = 0

    private fun open(twins: FakeTwins) = twins.also {
        remote.open { TwinsScreen(twins, OpenedFromSources(pass = null, onStop = { twins.calls += "stop $it" }, onLocked = { locked++ }) { closed++ }) }
    }

    /** From where the remote is for each proposal. */
    private fun merge() {
        remote.focusIsOn("Garder les deux")
        remote.press(Key.DirectionRight)
        remote.focusIsOn("Réunir")
        remote.ok()
    }

    @Test
    fun oneProposalAtATimeAndNothingIsMergedUnasked() {
        val twins = open(FakeTwins(FakeTwins.sources(), FakeTwins.profiles()))
        remote.shows("Réunir les sources « Panneau » et « Panneau du salon » ?")
        remote.shows("ne reprend pas tout seul")
        remote.showsNot("Léa")
        assertEquals(emptyList<String>(), twins.calls)
        merge()
        remote.shows("Les deux sources n’en font plus qu’une.")
        remote.shows("Réunir les deux profils « Léa » ?")
        remote.showsNot("redevient visible")
        remote.showsNot("ne reprend pas tout seul")
        remote.focusIsOn("Garder les deux")
        remote.ok()
        remote.shows("Aucun doublon.")
        // What plays of the sources is left first; no profile has a connection.
        assertEquals(listOf("stop [one, two]", "merge two into one", "keep first and second"), twins.calls)
        assertEquals(0, closed)
        remote.back()
        assertEquals(1, closed)
    }

    /** A code that was still being looked at as the app was left opens nothing: whoever comes back may be somebody else. */
    @Test
    fun aCodeThatComesOnceTheAppIsLeftOpensNothing() = runBlocking {
        val twins = FakeTwins(FakeTwins.sources(), lockedBy = "me")
        val flow = TwinsFlow(this, twins, given = null, onStop = {}, onLocked = {})
        flow.look()
        flow.merge()
        assertEquals("me", flow.asked?.profileId)
        flow.forget()
        flow.unlock(passOf("me"))
        assertEquals(emptyList<String>(), twins.calls)
        flow.merge()
        assertEquals("the code is asked for again", "me", flow.asked?.profileId)
    }

    @Test
    fun backDecidesNothing() {
        val twins = open(FakeTwins(FakeTwins.sources()))
        remote.back()
        assertEquals(1, closed)
        assertEquals(emptyList<String>(), twins.calls)
    }

    @Test
    fun whichPasswordIsTheRightOneIsAskedByTheNamesOfTheSources() {
        val twins = open(FakeTwins(FakeTwins.sources()).apply { ends += listOf(TwinMerge.ACCESS_TO_CHOOSE, TwinMerge.ACCESS_TO_CHOOSE) })
        merge()
        remote.shows("Quel mot de passe est le bon ?")
        remote.focusIsOn("Annuler")
        remote.back()
        remote.shows("Réunir les sources")
        assertEquals("both are kept", listOf("stop [one, two]", "merge two into one"), twins.calls)
        assertEquals(0, closed)

        merge()
        remote.showsNot("ajoutée le")
        remote.press(Key.DirectionDown, 2)
        remote.focusIsOn("Panneau du salon")
        remote.ok()
        remote.shows("Les deux sources n’en font plus qu’une.")
        assertEquals("merge two into one OF_GONE", twins.calls.last())
    }

    @Test
    fun theAnswerMayBeTheOneThatStays() {
        val twins = open(FakeTwins(FakeTwins.sources()).apply { ends += TwinMerge.ACCESS_TO_CHOOSE })
        merge()
        remote.press(Key.DirectionDown)
        remote.focusIsOn("Panneau")
        remote.ok()
        assertEquals("merge two into one OF_KEPT", twins.calls.last())
    }

    @Test
    fun twoSourcesOfOneNameAreToldByTheDayTheyWereAdded() {
        open(FakeTwins(FakeTwins.sources(gone = "Panneau", isBySerial = true)).apply { ends += TwinMerge.ACCESS_TO_CHOOSE })
        remote.shows("Réunir les deux sources « Panneau » ?")
        merge()
        remote.shows("Quel numéro de série est le bon ?")
        remote.shows("« Panneau », ajoutée le 12 mars 2026")
        remote.shows("« Panneau », ajoutée le 14 juil. 2026")
        remote.showsNot("19:05")
    }

    @Test
    fun thoseOfOneDayAreToldByTheTime() {
        val same = FakeTwins.sources(gone = "Panneau")
        open(FakeTwins(TwinPair(same.twins, same.kept, Twin("two", "Panneau", same.kept.addedAt + 1.hours))).apply { ends += TwinMerge.ACCESS_TO_CHOOSE })
        merge()
        remote.shows("12 mars 2026 19:05")
        remote.shows("12 mars 2026 20:05")
    }

    @Test
    fun whatCouldNotBeMergedIsSaid() {
        val twins = open(FakeTwins(FakeTwins.sources()).apply { ends += listOf(null, TwinMerge.CLOCK_REFUSED, TwinMerge.NOT_TWINS) })
        merge()
        remote.shows("Rien n’a été enregistré. Réessayez.")
        merge()
        remote.shows("L’heure est fausse")
        remote.showsNot("Rien n’a été enregistré")
        merge()
        remote.shows("L’un des deux a changé")
        remote.shows("Aucun doublon.")
        assertEquals(3, twins.calls.count { it.startsWith("merge") })
    }

    @Test
    fun aRefusalThatTheClockKeepsFromBeingWrittenIsSaid() {
        open(FakeTwins(FakeTwins.sources()).apply { ends += TwinMerge.CLOCK_REFUSED })
        remote.ok()
        remote.shows("L’heure est fausse")
        remote.shows("Réunir les sources")
    }

    /** A PIN was just given to one of two profiles, or the profile in use is another. */
    @Test
    fun whatIsLockedMeanwhileIsNotMerged() {
        val profiles = open(FakeTwins(FakeTwins.profiles()).apply { ends += TwinMerge.LOCKED })
        merge()
        remote.shows("Ces profils sont protégés par un code PIN")
        assertEquals(1, profiles.pairs?.size)
        assertEquals(0, locked)
        open(FakeTwins(FakeTwins.sources()).apply { ends += TwinMerge.LOCKED })
        merge()
        assertEquals(1, locked)
    }

    @Test
    fun whatCannotBeReadIsSaid() {
        open(FakeTwins().apply { pairs = null })
        remote.shows("Rien n’a été enregistré")
    }

    /** What does not fit any more stays within reach of the remote, which nothing but the buttons would take otherwise. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun largeTextsAreReadFromTheirTitleToTheButtons() {
        RuntimeEnvironment.setFontScale(2f)
        val twins = open(FakeTwins(FakeTwins.sources(gone = "Panneau du salon et de la chambre du fond ".repeat(3).trim())))
        remote.focusIsOn("Garder les deux")
        val button = compose.onNode(isFocused()).fetchSemanticsNode().boundsInRoot
        val help = compose.onNodeWithText("vaut pour tous vos appareils", substring = true).fetchSemanticsNode().boundsInRoot
        assertTrue("$button is apart from $help", help.top - button.bottom >= 8)
        compose.onNodeWithText("Doublons").assertIsNotDisplayed()
        remote.press(Key.DirectionUp)
        remote.shows("Doublons")
        remote.shows("avant de partager le coffre")
        remote.ok()
        assertEquals(emptyList<String>(), twins.calls)
        remote.press(Key.DirectionDown)
        remote.focusIsOn("Garder les deux")
        compose.onNode(isFocused()).assertIsDisplayed()
    }

    @Test
    fun theTitleTakesNoneOfTheKeysWhereAllFits() {
        open(FakeTwins(FakeTwins.sources()))
        remote.press(Key.DirectionUp)
        remote.focusIsOn("Garder les deux")
    }

    /** What another device brings meanwhile takes the place of nothing that is being read. */
    @Test
    fun theProposalStaysUnderTheRemoteUntilItIsDecided() {
        val twins = open(FakeTwins(FakeTwins.sources()))
        remote.press(Key.DirectionRight)
        twins.pairs = listOf(FakeTwins.profiles())
        compose.waitForIdle()
        remote.focusIsOn("Réunir")
        remote.shows("Réunir les sources")
    }

    @Test
    fun aMergeUnderWayIsSaidAndAskedForOnce() {
        val twins = FakeTwins(FakeTwins.sources()).apply { held = CompletableDeferred() }
        open(twins)
        merge()
        remote.focusIsOn("Un instant…")
        remote.ok(2)
        assertEquals(1, twins.calls.count { it.startsWith("merge") })
        remote.back()
        assertEquals("it goes on without the screen", 1, closed)
    }
}
