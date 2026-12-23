package io.github.zimbrel.qorvel.tv.organize

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.db.HiddenItem
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectivePlaylist
import io.github.zimbrel.qorvel.core.overlay.PlaylistChannel
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.tv.channels.ChannelListCursor
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus
import io.github.zimbrel.qorvel.tv.channels.ChannelListState
import io.github.zimbrel.qorvel.tv.channels.LIST_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.channels.LineMark
import io.github.zimbrel.qorvel.tv.channels.ListNotice
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.MissingRow
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.channels.missingSaid
import io.github.zimbrel.qorvel.tv.live.passOf
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.time.Duration

/** What is asked before a playlist is renamed or deleted, and what is said of its channels that are gone. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class PlaylistQuestionsTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val samples = listOf(ListedSample(11, "Hexa", "FR", null))
    private val hexa = samples.single().channel
    private val gone = PlaylistChannel(Channel("s", "gone"), 2, "Mosane", listOf(Channel("s", "gone")), isMissing = true)
    private val evening = EffectivePlaylist("evening", "Soirée", listOf(PlaylistChannel(hexa, 1, "Hexa", listOf(hexa)), gone), firstNumber = 40)
    private val sport = EffectivePlaylist("sport", "Sport", emptyList())

    private val gestures = mutableListOf<OrganizeGesture<Channel>>()
    private var end: (OrganizeGesture<Channel>) -> GestureEnd = { GestureEnd.Done }
    private lateinit var writing: GestureWriting
    private val notice = ListNotice()

    private fun show() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            InterfaceLanguage("fr") {
                QorvelTheme {
                    val lists = remember { mutableStateOf(listsOf(samples, playlists = listOf(evening, sport))) }
                    val hidden = remember { mutableStateOf(emptyList<HiddenItem>()) }
                    val organizer = remember {
                        ListOrganizer(MenuAction.entries.toSet(), flowOf(emptyList()), pin = PinSource({ PinAttempt.Right(passOf("child")) }, { Duration.ZERO })) { gestures += it; CompletableDeferred(end(it)) }
                    }
                    val cursor = remember { ChannelListCursor(ChannelListState(ChannelRanking.COUNTRY, ChannelListFocus.CHANNELS, hexa), lists, hidden, organizer.actions) }
                    writing = rememberGestureWriting(cursor, organizer, lists, hidden, notice)
                    Column {
                        MissingRow(gone, LineMark.FOCUSED, showsNumber = true, RenderLevel.STANDARD, height = 46.dp, heightScale = 1f)
                        MissingRow(gone.copy(name = null, number = 3), LineMark.NONE, showsNumber = false, RenderLevel.LIGHT, height = 46.dp, heightScale = 1f)
                        notice.Content(onGone = {}, Modifier)
                    }
                    writing.Questions()
                }
            }
        }
        compose.waitForIdle()
    }

    private fun make(gesture: OrganizeGesture<Channel>) {
        compose.runOnIdle { writing.make(gesture) }
        compose.waitForIdle()
    }

    private val field get() = compose.onNode(hasSetTextAction())

    private fun save(name: String) {
        field.performTextClearance()
        field.performTextInput(name)
        field.performImeAction()
        compose.waitForIdle()
    }

    /** Back takes a deletion back, but nobody is to lose a list by one OK too many. */
    @Test
    fun aPlaylistIsDeletedOnceItWasConfirmed() {
        show()
        make(PlaylistGesture.Delete(evening.key))
        compose.onNodeWithText("Supprimer « Soirée » ?").assertIsDisplayed()
        compose.onNodeWithText("Ses chaînes restent dans la liste, leurs groupes et vos favoris.").assertIsDisplayed()
        compose.onNodeWithText("Annuler").assertIsFocused()
        assertEquals(emptyList<Any>(), gestures)
        compose.onNodeWithText("Annuler").performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitForIdle()
        compose.onNode(isDialog()).assertDoesNotExist()
        assertEquals(emptyList<Any>(), gestures)

        make(PlaylistGesture.Delete(evening.key))
        compose.onNodeWithText("Annuler").performKeyInput { pressKey(Key.DirectionLeft) }
        compose.waitForIdle()
        compose.onNodeWithText("Supprimer").assertIsFocused()
        compose.onNodeWithText("Supprimer").performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitForIdle()
        assertEquals(listOf(PlaylistGesture.Delete(evening.key)), gestures)
        compose.onNodeWithText("Playlist supprimée : Soirée").assertIsDisplayed()
        make(OrganizeGesture.Undo(PlaylistGesture.Delete(evening.key)))
        assertEquals("taken back without a word", 2, gestures.size)
    }

    @Test
    fun aPlaylistIsRenamedButNotAsAnotherOne() {
        show()
        make(PlaylistGesture.Rename(evening.key))
        save("sport")
        compose.onNodeWithText("Une autre playlist porte déjà ce nom.").assertIsDisplayed()
        assertEquals(emptyList<Any>(), gestures)
        save("SOIRÉE")
        assertEquals("its own name, written otherwise", listOf(Given(PlaylistGesture.Rename(evening.key), "SOIRÉE")), gestures)
        compose.onNodeWithText("Playlist renommée : SOIRÉE").assertIsDisplayed()
    }

    /** The number there is selected, for the digits typed to take its place. */
    @Test
    fun theNumbersOfAPlaylistBeginWhereAsked() {
        show()
        make(PlaylistGesture.Renumber(evening.key))
        compose.onNodeWithText("Premier numéro").assertIsDisplayed()
        field.assertTextContains("40")
        for (wrong in listOf("0", "", "-5", "1.5")) {
            save(wrong)
            compose.onNodeWithText("Tapez un numéro, à partir de 1.").assertIsDisplayed()
        }
        assertEquals(emptyList<Any>(), gestures)
        save("0100")
        assertEquals(listOf(Given(PlaylistGesture.Renumber(evening.key), "100")), gestures)
        compose.onNodeWithText("Numérotation à partir de 100").assertIsDisplayed()
    }

    @Test
    fun theDigitsTypedReplaceTheNumberThere() {
        show()
        make(PlaylistGesture.Renumber(evening.key))
        field.performTextInput("7")
        field.performImeAction()
        compose.waitForIdle()
        assertEquals(listOf(Given(PlaylistGesture.Renumber(evening.key), "7")), gestures)
    }

    /** What was typed and what was confirmed are not asked again once the PIN is given. */
    @Test
    fun thePinOfAChildIsAskedOnceForWhatWasAsked() {
        show()
        end = { if (it is Unlocked) GestureEnd.Done else GestureEnd.Locked }
        make(PlaylistGesture.Rename(evening.key))
        save("Nuit")
        val renaming = Given(PlaylistGesture.Rename(evening.key), "Nuit")
        assertEquals(listOf(renaming), gestures)
        field.performTextInput("4711")
        field.performImeAction()
        compose.waitForIdle()
        assertEquals(listOf(renaming, Unlocked(renaming, passOf("child"))), gestures)
        compose.onNodeWithText("Playlist renommée : Nuit").assertIsDisplayed()
    }

    @Test
    fun aChannelThatIsGoneSaysSoOnItsLineAndToWhatReadsTheScreen() {
        show()
        compose.onNodeWithTag(LIST_CURSOR_TAG).assertIsDisplayed()
        compose.onNode(hasContentDescription("2 Mosane, Plus chez son fournisseur")).assertIsDisplayed()
        compose.onNode(hasContentDescription("Chaîne sans nom, Plus chez son fournisseur")).assertIsDisplayed()
        compose.runOnIdle { notice.show(missingSaid(gone)) }
        compose.onNodeWithText("« Mosane » n’est plus chez son fournisseur. Sa place est gardée, au cas où elle y reviendrait. Pour la retirer : OK long.").assertIsDisplayed()
    }
}
