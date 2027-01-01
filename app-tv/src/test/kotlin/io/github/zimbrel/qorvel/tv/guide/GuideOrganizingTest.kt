package io.github.zimbrel.qorvel.tv.guide

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasParent
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectivePlaylist
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.PlaylistChannel
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.tv.DeviceZone
import io.github.zimbrel.qorvel.tv.channels.LIST_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.channels.LIST_INSET
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.colorAt
import io.github.zimbrel.qorvel.tv.groundOf
import io.github.zimbrel.qorvel.tv.live.INSET_PLACEHOLDER_TAG
import io.github.zimbrel.qorvel.tv.live.SAMPLE_ZONE
import io.github.zimbrel.qorvel.tv.live.passOf
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.Given
import io.github.zimbrel.qorvel.tv.organize.ListOrganizer
import io.github.zimbrel.qorvel.tv.organize.MENU_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.organize.MENU_TAG
import io.github.zimbrel.qorvel.tv.organize.MenuAction
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.organize.PlaylistGesture
import io.github.zimbrel.qorvel.tv.organize.Unlocked
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The playlists changed from the guide, at 20:41: by the sheet of a channel, and by the menu of a playlist in the column, which opens on the one watched last. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp-mdpi")
@RunWith(RobolectricTestRunner::class)
class GuideOrganizingTest {

    @get:Rule(order = 0)
    val zone = DeviceZone(SAMPLE_ZONE)

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val led = mutableListOf<String>()
    private val asked = mutableSetOf<Channel>()
    private val gestures = mutableListOf<OrganizeGesture<Channel>>()
    private var end: (OrganizeGesture<Channel>) -> GestureEnd = { GestureEnd.Done }

    /** Takes what is being written, to end it later; null for it to end at once. */
    private var writing: CompletableDeferred<GestureEnd>? = null

    /** The channels whose guide is not there yet. */
    private val awaited = MutableStateFlow(emptySet<Channel>())

    private val hexa = GuideSamples.channel(11)
    private val stade = GuideSamples.channel(13)

    private fun line(number: Int, channel: Channel, name: String, isMissing: Boolean = false) = PlaylistChannel(channel, number, name, listOf(channel), isMissing)

    private val evening = EffectivePlaylist(
        "evening", "Soirée",
        listOf(line(1, stade, "Stade+"), line(2, Channel("s", "gone"), "Mosane", isMissing = true), line(3, GuideSamples.channel(1), "Canal Meuse")),
    )
    private val sport = EffectivePlaylist("sport", "Sport", listOf(line(1, stade, "Stade+")))

    private fun lists(vararg playlists: EffectivePlaylist) = listsOf(GuideSamples.channels, favourites = listOf(12, 4), playlists = playlists.toList())

    private val lists = mutableStateOf(lists(evening, sport))

    private fun show(number: Int = 11, group: String? = null, actions: Set<MenuAction> = MenuAction.entries.toSet(), lastPlaylist: String? = null, ranking: ChannelRanking = ChannelRanking.COUNTRY, hasEmptyWindow: Boolean = false, reads: Flow<Any?> = awaited) {
        val organizer = ListOrganizer(actions, flowOf(emptyList()), pin = PinSource({ PinAttempt.Right(passOf("child")) }, { Duration.ZERO })) { gestures += it; writing ?: CompletableDeferred(end(it)) }
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            InterfaceLanguage("fr") {
                QorvelTheme {
                    GuideScreen(
                        lists.value, ranking, GuideSamples.channel(number), group,
                        guideSource(organizer = organizer, changes = reads) { channel -> asked += channel; if (channel in awaited.value) emptyList() else GuideSamples.programmesOf(channel) },
                        onPlay = { channel, within -> led += "play ${channel.key} in $within" },
                        onReplay = { channel, within, _ -> led += "replay ${channel.key} in $within" },
                        onTop = { led += "close" },
                        inset = LIST_INSET.takeIf { hasEmptyWindow }, isWindowEmpty = hasEmptyWindow, lastPlaylist = lastPlaylist,
                    )
                }
            }
        }
        pass(1_000)
    }

    private fun pass(ms: Long) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    private fun press(vararg keys: Any) = keys.forEach {
        compose.onNodeWithTag(GUIDE_TAG).performKeyInput { pressKey(it as Key) }
        compose.waitForIdle()
    }

    private fun holdOk() {
        compose.onNodeWithTag(GUIDE_TAG).performKeyInput { pressKey(Key.DirectionCenter, pressDurationMillis = 700) }
        compose.waitForIdle()
    }

    private fun exists(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()


    private fun selected() = compose.onNodeWithTag(MENU_CURSOR_TAG).fetchSemanticsNode().config[SemanticsProperties.Text].first().text

    /** What the menu offers, the remote going through it. */
    private fun entries(): List<String> = buildList {
        do {
            add(selected())
            press(Key.DirectionDown)
        } while (selected() != last())
        repeat(size) { press(Key.DirectionUp) }
    }

    private fun choose(entry: String) {
        repeat(12) { if (selected() != entry) press(Key.DirectionDown) }
        assertEquals(entry, selected())
        press(Key.DirectionCenter)
    }

    private fun isOn(vararg texts: String) =
        compose.onAllNodes(texts.fold(isSelected()) { matcher, text -> matcher.and(hasText(text)) }).fetchSemanticsNodes().isNotEmpty()

    private fun isOnButton(text: String) = compose.onAllNodes(hasText(text) and hasParent(isSelected()), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun group() = compose.onAllNodesWithTag(GUIDE_GROUP_TAG, useUnmergedTree = true).fetchSemanticsNodes().single().config[SemanticsProperties.Text].single().text

    private fun answer(text: String) {
        compose.onNode(hasSetTextAction()).performTextClearance()
        compose.onNode(hasSetTextAction()).performTextInput(text)
        compose.onNode(hasSetTextAction()).performImeAction()
        compose.waitForIdle()
    }

    /** The sheet, then its button that leads to the playlists. */
    private fun toPlaylists() {
        holdOk()
        assertTrue(exists(GUIDE_SHEET_TAG))
        press(Key.DirectionRight)
        assertTrue(isOnButton("Playlists…"))
        press(Key.DirectionCenter)
        assertTrue(exists(MENU_TAG))
    }

    /** One thing alone is filled: what the remote is on. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun whatAnOpenMenuIsAboutIsOutlined() {
        show()
        fun cell() = compose.colorAt(compose.onNode(isSelected() and hasText("Le Quiz du soir")).fetchSemanticsNode().boundsInRoot.bottomRight + Offset(-8f, -4f))
        assertEquals(CadranColors.DefaultAccent, cell())
        toPlaylists()
        assertNotEquals(CadranColors.DefaultAccent, cell())
        assertEquals(CadranColors.DefaultAccent, compose.groundOf(compose.onNodeWithTag(MENU_CURSOR_TAG)))
        press(Key.Back, Key.Back)
        assertEquals(CadranColors.DefaultAccent, cell())

        toTheColumn("Soirée")
        assertEquals(CadranColors.DefaultAccent, compose.groundOf(compose.onNodeWithTag(LIST_CURSOR_TAG)))
        holdOk()
        assertEquals(CadranColors.SurfaceActive, compose.groundOf(compose.onNodeWithTag(LIST_CURSOR_TAG)))
    }

    private fun toTheColumn(name: String) {
        repeat(8) { if (!exists(GUIDE_GROUPS_TAG)) press(Key.DirectionLeft) }
        repeat(8) { if (group() != name) press(Key.DirectionDown) }
        assertEquals(name, group())
    }

    // A channel.

    /** OK does something else there: what the empty window says of it goes, and comes back with the grid. */
    @Test
    fun theEmptyWindowOffersNothingUnderTheSheetNorUnderTheMenu() {
        fun isOffered() = compose.onAllNodesWithText("OK : regarder ici", substring = true).fetchSemanticsNodes().isNotEmpty()
        show(hasEmptyWindow = true)
        assertTrue(isOffered())
        holdOk()
        assertTrue(exists(GUIDE_SHEET_TAG))
        assertFalse("under the sheet", isOffered())
        press(Key.DirectionRight, Key.DirectionCenter)
        assertTrue(exists(MENU_TAG))
        assertFalse("under the menu", isOffered())
        press(Key.Back)
        if (exists(GUIDE_SHEET_TAG)) press(Key.Back)
        assertFalse(exists(MENU_TAG) || exists(GUIDE_SHEET_TAG))
        assertTrue(isOffered())
    }

    /** What can be seen again plays again on OK, not what is on: the window names it and says so. */
    @Test
    fun theEmptyWindowSaysThatOkPlaysAPastProgrammeAgain() {
        fun window() = compose.onAllNodes(hasAnyAncestor(hasTestTag(INSET_PLACEHOLDER_TAG)), useUnmergedTree = true).fetchSemanticsNodes()
            .mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.single()?.text }.takeLast(2)
        show(hasEmptyWindow = true)
        assertEquals(listOf("Le Quiz du soir", "OK : regarder ici"), window())
        press(Key.DirectionLeft)
        assertEquals(listOf("Cuisine à quatre", "OK : revoir ici"), window())
        press(Key.DirectionCenter)
        assertTrue("$led", led.single().startsWith("replay ${hexa.key} "))
        press(Key.DirectionRight)
        assertEquals(listOf("Le Quiz du soir", "OK : regarder ici"), window())
        press(Key.DirectionRight)
        assertEquals("what is to come leads to what is on", listOf("Le Quiz du soir", "OK : regarder ici"), window())
    }

    /** OK waits until the guide of the channel is read, to know what it does: the window says nothing of it before. A channel that has none is watched all the same. */
    @Test
    fun theEmptyWindowOffersNothingUntilTheGuideIsRead() {
        fun isOffered() = compose.onAllNodesWithText("OK : regarder ici", substring = true).fetchSemanticsNodes().isNotEmpty()
        val reads = MutableSharedFlow<Unit>(replay = 1)
        awaited.value = setOf(hexa)
        show(hasEmptyWindow = true, reads = reads)
        assertFalse(isOffered())
        press(Key.DirectionCenter)
        assertEquals(emptyList<String>(), led)
        reads.tryEmit(Unit)
        pass(1_000)
        assertTrue("it has no guide", isOffered())
        assertTrue("$led", led.single().startsWith("play ${hexa.key} "))
    }

    @Test
    fun aChannelIsAddedFromItsSheet() {
        show()
        val before = asked.toSet()
        toPlaylists()
        assertEquals(listOf("Soirée", "Sport", "Nouvelle playlist"), entries())
        choose("Sport")
        assertEquals(listOf(PlaylistGesture.Add(sport.key, hexa)), gestures)
        assertFalse(exists(MENU_TAG))
        compose.onNode(hasText("Sport", substring = true) and !hasAnyAncestor(hasTestTag(GUIDE_BAND_TAG))).assertIsDisplayed()
        assertEquals("nothing plays, and nothing more is read", emptyList<String>() to before, led to asked.toSet())
    }

    /** Without a key to press, as a screen reader asks for it: the programme leads to its sheet, and its channel plays. */
    @Test
    fun theProgrammeUnderTheRemoteActsForAScreenReader() {
        show()
        fun cell() = compose.onNode(isSelected() and hasText("Le Quiz du soir"))
        cell().performSemanticsAction(SemanticsActions.OnLongClick)
        compose.waitForIdle()
        assertTrue(exists(GUIDE_SHEET_TAG))
        press(Key.Back)
        assertFalse(exists(GUIDE_SHEET_TAG))
        cell().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(1, led.size)
        assertTrue("$led", led.single().startsWith("play 11 "))
    }

    @Test
    fun aPlaylistIsMadeWithTheChannel() {
        show()
        toPlaylists()
        choose("Nouvelle playlist")
        compose.onNodeWithText("Nouvelle playlist avec cette chaîne").assertIsDisplayed()
        answer("Nuit")
        assertEquals(listOf(Given(PlaylistGesture.Make(hexa), "Nuit")), gestures)
        compose.onNodeWithText("Playlist créée : Nuit").assertIsDisplayed()
    }

    /** Left closes the menu alone, and its keys move nothing under it. */
    @Test
    fun theMenuGivesItsSheetBack() {
        show()
        toPlaylists()
        press(Key.DirectionDown, Key.DirectionRight, Key.ChannelUp, Key(RemoteKeys.DIGITS[3]))
        assertEquals("Sport", selected())
        press(Key.DirectionLeft)
        assertFalse(exists(MENU_TAG))
        assertTrue(exists(GUIDE_SHEET_TAG) && isOnButton("Playlists…"))
        press(Key.DirectionCenter, Key.Back)
        assertTrue(exists(GUIDE_SHEET_TAG) && !exists(MENU_TAG))
        press(Key.Back)
        assertFalse(exists(GUIDE_SHEET_TAG))
        assertTrue(isOn("Hexa"))
        assertEquals(emptyList<Any>(), gestures + led)
    }

    /** The remote goes to the next one, and Back takes it back rather than leaving the grid. */
    @Test
    fun aChannelIsRemovedFromThePlaylistShown() {
        show(13, evening.key)
        toPlaylists()
        assertEquals(listOf("Retirer de la playlist", "Ajouter à une playlist…"), entries())
        choose("Retirer de la playlist")
        val removal = PlaylistGesture.Remove(evening.key, stade)
        assertEquals(listOf(removal), gestures)
        assertFalse(exists(GUIDE_SHEET_TAG))
        lists.value = lists(evening.copy(channels = evening.channels.drop(1)), sport)
        compose.waitForIdle()
        assertTrue(isOn("Mosane"))
        press(Key.Back)
        assertEquals(listOf(removal, OrganizeGesture.Undo(removal)), gestures)
        assertFalse(exists(GUIDE_GROUPS_TAG))
        lists.value = lists(evening, sport)
        compose.waitForIdle()
        assertTrue("back on it", isOn("Stade+", "1"))
        press(Key.Back)
        assertTrue("taken back once", exists(GUIDE_GROUPS_TAG))
    }

    @Test
    fun anotherKeyLeavesTheRemovalAsItIs() {
        show(13, evening.key)
        toPlaylists()
        choose("Retirer de la playlist")
        press(Key.DirectionDown, Key.Back)
        assertEquals(1, gestures.size)
        assertTrue(exists(GUIDE_GROUPS_TAG))
    }

    @Test
    fun theLastChannelLeavesAnEmptyPlaylist() {
        show(13, sport.key)
        toPlaylists()
        choose("Retirer de la playlist")
        lists.value = lists(evening, sport.copy(channels = emptyList()))
        compose.waitForIdle()
        assertEquals("Sport", group())
        compose.onNodeWithText("Pour la remplir : OK long sur une chaîne").assertIsDisplayed()
        assertTrue("on it in the column", exists(GUIDE_GROUPS_TAG))
        press(Key.Back)
        lists.value = lists(evening, sport)
        compose.waitForIdle()
        assertFalse(exists(GUIDE_GROUPS_TAG))
        assertEquals("Sport", group())
        assertTrue(isOn("Stade+", "1"))
    }

    /** What the long OK opens there: no sheet, on a line without a programme. */
    @Test
    fun theHelpSaysWhatTheLongOkOpensOnTheLine() {
        show(13, evening.key)
        compose.onNodeWithText("OK long : fiche", substring = true).assertIsDisplayed()
        press(Key.DirectionDown)
        compose.onNodeWithText("OK long : retirer de la playlist · Retour : groupes · Chaîne + / − : autre groupe").assertIsDisplayed()
        compose.onNodeWithText("OK long : fiche", substring = true).assertDoesNotExist()
        press(Key.DirectionDown)
        compose.onNodeWithText("OK long : fiche", substring = true).assertIsDisplayed()
    }

    /** Once: the keys under it say it where the long OK removes it. In the column, it opens the menu of the playlist, which can delete it. */
    @Test
    fun howToRemoveAChannelThatIsGoneIsSaidByTheKeysAlone() {
        lists.value = lists(evening.copy(channels = evening.channels.drop(1)), sport)
        show(1, evening.key)
        press(Key.DirectionUp)
        compose.onNodeWithText("« Mosane » n’est plus chez son fournisseur. Sa place est gardée.").assertIsDisplayed()
        compose.onNodeWithText("OK long : retirer de la playlist", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Pour la retirer", substring = true).assertDoesNotExist()
        toTheColumn("Soirée")
        compose.onNodeWithText("« Mosane » n’est plus chez son fournisseur. Sa place est gardée.").assertIsDisplayed()
        compose.onNodeWithText("Pour la retirer", substring = true).assertDoesNotExist()
        holdOk()
        assertTrue(exists(MENU_TAG))
        compose.onNodeWithText("Pour la retirer", substring = true).assertDoesNotExist()
    }

    @Test
    fun theHelpOfAChannelWithoutAGuideLeadsToThePlaylists() {
        show(21)
        compose.onNodeWithText("OK long : playlists · Retour : groupes · Chaîne + / − : autre groupe").assertIsDisplayed()
    }

    /** In another playlist than the one shown. */
    @Test
    fun aChannelOfAPlaylistIsAddedToAnotherOne() {
        show(1, evening.key)
        toPlaylists()
        choose("Ajouter à une playlist…")
        choose("Sport")
        assertEquals(listOf(PlaylistGesture.Add(sport.key, GuideSamples.channel(1))), gestures)
    }

    /** From the column too, over the grid of the group the remote comes from. */
    @Test
    fun aPlaylistIsMadeFromTheColumn() {
        show(13, evening.key)
        repeat(8) { if (!exists(GUIDE_GROUPS_TAG)) press(Key.DirectionLeft) }
        press(Key.DirectionDown, Key.DirectionDown)
        assertEquals("Sport", group())
        compose.onNodeWithText("OK : la nommer et la créer · Gauche : menu principal").assertIsDisplayed()
        holdOk()
        assertFalse(exists(MENU_TAG))
        val made = EffectivePlaylist("made", "Nuit", emptyList())
        end = { GestureEnd.GroupMade(made.key) }
        press(Key.DirectionCenter)
        answer("Nuit")
        assertEquals(listOf(Given(PlaylistGesture.Make(null), "Nuit")), gestures)
        lists.value = lists(evening, sport, made)
        compose.waitForIdle()
        assertEquals("Nuit", group())
        compose.onNodeWithText("Pour la remplir : OK long sur une chaîne").assertIsDisplayed()
        assertTrue(exists(GUIDE_GROUPS_TAG))
        press(Key.DirectionDown, Key.DirectionDown)
        assertEquals("Favoris", group())
    }

    // The channels watched last.

    private fun recent(vararg numbers: Int) = lists(evening, sport).withRecent(numbers.map(GuideSamples::channel))

    @Test
    fun aChannelLeavesTheRecentOnesFromItsSheet() {
        lists.value = recent(13, 11)
        show(13, OrderContainer.Recent.encode())
        assertEquals("Récent", group())
        holdOk()
        press(Key.DirectionRight, Key.DirectionRight)
        assertTrue(isOnButton("Retirer des récents"))
        press(Key.DirectionCenter)
        val removal = OrganizeGesture.RemoveFromRecent(setOf(stade))
        assertEquals(listOf(removal), gestures)
        assertFalse(exists(GUIDE_SHEET_TAG))
        compose.onNodeWithText("Retiré des récents : Stade+", substring = true).assertIsDisplayed()
        lists.value = recent(11)
        compose.waitForIdle()
        assertTrue(isOn("Hexa"))
        press(Key.Back)
        assertEquals(listOf(removal, OrganizeGesture.Undo(removal)), gestures)
        lists.value = recent(13, 11)
        compose.waitForIdle()
        assertTrue("back on it", isOn("Stade+") && !exists(GUIDE_GROUPS_TAG))
        assertEquals(emptyList<String>(), led)
    }

    /** The playlists are one button away, as from any other group. */
    @Test
    fun aRecentChannelGoesToAPlaylistFromItsSheet() {
        lists.value = recent(13, 11)
        show(11, OrderContainer.Recent.encode())
        toPlaylists()
        assertEquals(listOf("Soirée", "Sport", "Nouvelle playlist"), entries())
    }

    /** Without a programme there is no sheet: its menu opens at once. */
    @Test
    fun aRecentChannelWithoutAGuideLeavesToo() {
        lists.value = recent(21, 11)
        show(21, OrderContainer.Recent.encode())
        holdOk()
        assertEquals(listOf("Retirer des récents", "Ajouter à une playlist…"), entries())
        choose("Retirer des récents")
        assertEquals(listOf(OrganizeGesture.RemoveFromRecent(setOf(GuideSamples.channel(21)))), gestures)
    }

    /** The group goes with its last channel: the grid shows another one, the remote in it. */
    @Test
    fun theLastRecentChannelLeavesTheGridInAnotherGroup() {
        lists.value = recent(13)
        show(13, OrderContainer.Recent.encode())
        holdOk()
        press(Key.DirectionRight, Key.DirectionRight, Key.DirectionCenter)
        lists.value = lists(evening, sport)
        compose.waitForIdle()
        assertFalse(exists(GUIDE_SHEET_TAG) || exists(GUIDE_GROUPS_TAG))
        assertTrue("${group()}", group() != "Récent" && isOn("Stade+"))
    }

    @Test
    fun outOfTheRecentOnesNothingTakesAChannelOutOfThem() {
        lists.value = recent(13, 11)
        show(13)
        holdOk()
        compose.onNodeWithText("Retirer des récents").assertDoesNotExist()
    }

    /** It has no sheet: its menu opens at once. */
    @Test
    fun aChannelThatIsGoneIsRemovedToo() {
        show(13, evening.key)
        press(Key.DirectionDown)
        holdOk()
        assertEquals(listOf("Retirer de la playlist"), entries())
        choose("Retirer de la playlist")
        assertEquals(listOf(PlaylistGesture.Remove(evening.key, Channel("s", "gone"))), gestures)
    }

    @Test
    fun aChannelWithoutAGuideIsAddedToo() {
        show(21)
        holdOk()
        assertFalse(exists(GUIDE_SHEET_TAG))
        choose("Soirée")
        assertEquals(listOf(PlaylistGesture.Add(evening.key, GuideSamples.channel(21))), gestures)
        press(Key.DirectionCenter)
        assertEquals("OK still plays it", 1, led.size)
    }

    @Test
    fun aChildGivesItsPin() {
        end = { if (it is Unlocked) GestureEnd.Done else GestureEnd.Locked }
        show()
        toPlaylists()
        choose("Sport")
        val adding = PlaylistGesture.Add(sport.key, hexa)
        assertEquals(listOf(adding), gestures)
        answer("4711")
        assertEquals(listOf(adding, Unlocked(adding, passOf("child"))), gestures)
    }

    /** Until its PIN is given, nothing is removed: the sheet stays as it was. */
    @Test
    fun aChildWhoGivesNoPinKeepsTheSheet() {
        end = { if (it is Unlocked) GestureEnd.Done else GestureEnd.Locked }
        show(13, evening.key)
        toPlaylists()
        choose("Retirer de la playlist")
        val removal = PlaylistGesture.Remove(evening.key, stade)
        givesNoPin()
        compose.onNode(isDialog()).assertDoesNotExist()
        assertEquals(listOf(removal), gestures)
        assertTrue(exists(GUIDE_SHEET_TAG) && isOnButton("Playlists…"))
        press(Key.DirectionCenter)
        choose("Retirer de la playlist")
        assertTrue("under the question too", exists(GUIDE_SHEET_TAG))
        answer("4711")
        assertEquals(listOf(removal, removal, Unlocked(removal, passOf("child"))), gestures)
        assertFalse(exists(GUIDE_SHEET_TAG))
        lists.value = lists(evening.copy(channels = evening.channels.drop(1)), sport)
        compose.waitForIdle()
        press(Key.Back)
        assertEquals(OrganizeGesture.Undo(removal), gestures.last())
        assertFalse(exists(GUIDE_GROUPS_TAG))
    }

    /** The last one: the remote is back in the grid, not in the column where the removal would have led it. */
    @Test
    fun aChildWhoGivesNoPinKeepsTheSheetOfTheLastChannel() {
        end = { if (it is Unlocked) GestureEnd.Done else GestureEnd.Locked }
        show(13, sport.key)
        toPlaylists()
        choose("Retirer de la playlist")
        givesNoPin()
        assertFalse(exists(GUIDE_GROUPS_TAG))
        assertTrue(exists(GUIDE_SHEET_TAG) && isOnButton("Playlists…"))
        press(Key.DirectionCenter)
        choose("Retirer de la playlist")
        answer("4711")
        lists.value = lists(evening, sport.copy(channels = emptyList()))
        compose.waitForIdle()
        assertTrue(exists(GUIDE_GROUPS_TAG) && !exists(GUIDE_SHEET_TAG))
        press(Key.Back)
        answer("4711")
        lists.value = lists(evening, sport)
        compose.waitForIdle()
        assertTrue(isOn("Stade+", "1"))
        assertFalse(exists(GUIDE_GROUPS_TAG) || exists(GUIDE_SHEET_TAG))
    }

    @Test
    fun aRemovalThatFailedKeepsTheSheet() {
        end = { GestureEnd.Failed }
        show(13, evening.key)
        toPlaylists()
        choose("Retirer de la playlist")
        assertTrue(exists(GUIDE_SHEET_TAG) && isOnButton("Playlists…"))
    }

    /** The list may be made again before the writing is told to be over: the sheet is not there again when the channel is. */
    @Test
    fun theSheetOfARemovedChannelDoesNotComeBackWithIt() {
        val written = CompletableDeferred<GestureEnd>()
        writing = written
        show(13, evening.key)
        toPlaylists()
        choose("Retirer de la playlist")
        assertTrue("nothing is removed yet", exists(GUIDE_SHEET_TAG))
        lists.value = lists(evening.copy(channels = evening.channels.drop(1)), sport)
        compose.waitForIdle()
        written.complete(GestureEnd.Done)
        compose.waitForIdle()
        press(Key.Back)
        assertEquals(OrganizeGesture.Undo(PlaylistGesture.Remove(evening.key, stade)), gestures.last())
        lists.value = lists(evening, sport)
        compose.waitForIdle()
        assertTrue(isOn("Stade+", "1"))
        assertFalse(exists(GUIDE_SHEET_TAG))
    }

    @Test
    fun nothingIsOfferedThatCannotBeWritten() {
        show(actions = emptySet())
        holdOk()
        press(Key.DirectionRight)
        assertTrue(isOnButton("Regarder"))
        compose.onNodeWithText("Playlists…").assertDoesNotExist()
    }

    // A playlist, in the column.

    @Test
    fun aPlaylistHasItsMenuInTheColumn() {
        show()
        toTheColumn("Soirée")
        holdOk()
        assertEquals(listOf("Renommer la playlist", "Premier numéro : 1", "Supprimer la playlist", "Nouvelle playlist"), entries())
        choose("Renommer la playlist")
        answer("Nuit")
        holdOk()
        choose("Premier numéro : 1")
        answer("100")
        assertEquals(listOf(Given(PlaylistGesture.Rename(evening.key), "Nuit"), Given(PlaylistGesture.Renumber(evening.key), "100")), gestures)
        assertTrue(exists(GUIDE_GROUPS_TAG))
        assertEquals("Soirée", group())
        press(Key.DirectionRight)
        assertTrue("the keys are those of the column again", isOn("Stade+", "1"))
    }

    @Test
    fun anEmptyPlaylistSaysItsKeys() {
        lists.value = lists(evening, sport.copy(channels = emptyList()))
        show()
        toTheColumn("Sport")
        compose.onNodeWithText("Pour la remplir : OK long sur une chaîne").assertIsDisplayed()
        compose.onNodeWithText("OK long : menu · Chaîne + / − : autre groupe · Gauche : menu principal").assertIsDisplayed()
        holdOk()
        assertTrue(exists(MENU_TAG))
        compose.onNodeWithText("OK : choisir · Gauche ou Retour : fermer", substring = true).assertIsDisplayed()
        press(Key.Back, Key.ChannelDown)
        assertEquals("Soirée", group())
    }

    /** As in the list: the remote is on the next one, and Back gives the playlist back. */
    @Test
    fun aPlaylistIsDeletedOnceItWasConfirmed() {
        show()
        toTheColumn("Soirée")
        holdOk()
        choose("Supprimer la playlist")
        compose.onNodeWithText("Supprimer « Soirée » ?").assertIsDisplayed()
        val asked = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle) and hasAnyAncestor(isDialog())).fetchSemanticsNodes()
            .mapNotNull { it.config.getOrNull(SemanticsProperties.PaneTitle) }.single()
        assertTrue("read with what it entails: $asked", asked.startsWith("Supprimer « Soirée » ? ") && asked.length > "Supprimer « Soirée » ? ".length)
        inDialog("Annuler", Key.DirectionCenter)
        assertEquals("Soirée", group())
        holdOk()
        choose("Supprimer la playlist")
        inDialog("Annuler", Key.DirectionLeft)
        inDialog("Supprimer", Key.DirectionCenter)
        val deletion = PlaylistGesture.Delete(evening.key)
        assertEquals(listOf(deletion), gestures)
        lists.value = lists(sport)
        compose.waitForIdle()
        assertEquals("Sport", group())
        press(Key.Back)
        assertEquals(listOf(deletion, OrganizeGesture.Undo(deletion)), gestures)
        lists.value = lists(evening, sport)
        compose.waitForIdle()
        assertTrue(exists(GUIDE_GROUPS_TAG))
        assertEquals("Soirée", group())
        assertEquals(emptyList<String>(), led)
    }

    private fun inDialog(button: String, key: Key) {
        compose.onNode(hasText(button) and hasAnyAncestor(isDialog())).performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun givesNoPin() {
        compose.onNode(hasText("Annuler") and hasAnyAncestor(isDialog())).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    @Test
    fun anEmptyGroupSaysHowToFillItFromTheList() {
        lists.value = listsOf(GuideSamples.channels, personal = mapOf("Soir" to emptyList()), playlists = listOf(evening))
        show()
        toTheColumn("Soir")
        compose.onNodeWithText("Aucune chaîne dans ce groupe").assertIsDisplayed()
        compose.onNodeWithText("Pour le remplir : OK long sur une chaîne de la liste").assertIsDisplayed()
        compose.onNode(hasContentDescription("Soir. Aucune chaîne dans ce groupe. Pour le remplir : OK long sur une chaîne de la liste")).assertExists()
    }

    /** What is arranged there stays with the list: a playlist alone is made from any group. */
    @Test
    fun aPlaylistIsMadeFromAnyGroup() {
        show()
        toTheColumn("France")
        compose.onNodeWithText("Droite : ouvrir · OK long : menu · Chaîne + / − : autre groupe · Gauche : menu principal").assertIsDisplayed()
        holdOk()
        assertEquals("Nouvelle playlist", selected())
        press(Key.DirectionDown)
        assertEquals("nothing else", "Nouvelle playlist", selected())
        press(Key.Back)
        assertFalse(exists(MENU_TAG))
        assertTrue(exists(GUIDE_GROUPS_TAG))
        assertEquals("France", group())
        holdOk()
        end = { GestureEnd.GroupMade(EffectivePlaylist.keyOf("night")) }
        choose("Nouvelle playlist")
        answer("Nuit")
        assertEquals(listOf(Given(PlaylistGesture.Make(null), "Nuit")), gestures)
        lists.value = lists(evening, sport, EffectivePlaylist("night", "Nuit", emptyList()))
        compose.waitForIdle()
        assertEquals("the remote is on it", "Nuit", group())
        assertEquals(emptyList<String>(), led)
    }

    @Test
    fun anEmptyGroupHasThatMenuToo() {
        lists.value = listsOf(GuideSamples.channels, personal = mapOf("Soir" to emptyList()), playlists = listOf(evening))
        show()
        toTheColumn("Soir")
        compose.onNodeWithText("OK long : menu · Chaîne + / − : autre groupe · Gauche : menu principal").assertIsDisplayed()
        holdOk()
        assertEquals("Nouvelle playlist", selected())
    }

    /** As in the list, whose countries folded have none. */
    @Test
    fun aCountryFoldedHasNoMenu() {
        show(13, ranking = ChannelRanking.COUNTRY_THEME)
        repeat(8) { if (!exists(GUIDE_GROUPS_TAG)) press(Key.DirectionLeft) }
        holdOk()
        assertTrue("its theme has one", exists(MENU_TAG))
        press(Key.Back, Key.DirectionLeft)
        compose.onNodeWithText("Haut et bas : choisir", substring = true).assertIsDisplayed()
        holdOk()
        assertFalse(exists(MENU_TAG))
        assertTrue(exists(GUIDE_GROUPS_TAG))
    }

    @Test
    fun theMenuOfAPlaylistSaysWhereToMoveIt() {
        show()
        toTheColumn("Soirée")
        holdOk()
        compose.onNodeWithText("Déplacer la playlist : dans la liste des chaînes · OK : choisir · Gauche ou Retour : fermer").assertIsDisplayed()
        press(Key.Back)
        toTheColumn("France")
        holdOk()
        compose.onNodeWithText("OK : choisir · Gauche ou Retour : fermer").assertIsDisplayed()
    }

    // Left kept down, which closes the menu: its repeats are for nothing under it, even if the screen is made again meanwhile.

    /** Keeps Left down for 3 s, the list changing 1 s after its press. */
    private fun holdLeftWhileTheListChanges() {
        compose.onNodeWithTag(GUIDE_TAG).performKeyInput { keyDown(Key.DirectionLeft); advanceEventTime(1_000) }
        compose.waitForIdle()
        assertFalse(exists(MENU_TAG))
        awaited.value = emptySet()
        lists.value = lists(evening, sport, EffectivePlaylist("night", "Nuit", emptyList()))
        compose.waitForIdle()
        compose.onNodeWithTag(GUIDE_TAG).performKeyInput { advanceEventTime(2_000); keyUp(Key.DirectionLeft) }
        compose.waitForIdle()
    }

    @Test
    fun leftKeptDownOnTheMenuOfTheColumnStaysInTheColumn() {
        show()
        toTheColumn("Soirée")
        holdOk()
        holdLeftWhileTheListChanges()
        assertTrue(exists(GUIDE_GROUPS_TAG))
        assertEquals("Soirée", group())
        assertEquals(emptyList<String>(), led)
    }

    @Test
    fun leftKeptDownOnTheMenuOfASheetStaysOnItsButton() {
        show()
        toPlaylists()
        holdLeftWhileTheListChanges()
        assertTrue(exists(GUIDE_SHEET_TAG) && isOnButton("Playlists…"))
    }

    /** Without a guide, its menu is right over the grid, where Left has nothing to go through, until that guide comes. */
    @Test
    fun leftKeptDownOnTheMenuOfTheGridDoesNotGoThroughAGuideThatComes() {
        awaited.value = setOf(hexa)
        show()
        holdOk()
        assertTrue(exists(MENU_TAG) && !exists(GUIDE_SHEET_TAG))
        holdLeftWhileTheListChanges()
        assertFalse(exists(GUIDE_GROUPS_TAG))
        assertEquals("Le Quiz du soir", title())
        press(Key.DirectionLeft)
        assertEquals("the next press goes through it", "Cuisine à quatre", title())
    }

    private fun title() = compose.onNodeWithTag(GUIDE_TITLE_TAG).fetchSemanticsNode().config[SemanticsProperties.Text].single().text

    // The playlist watched last.

    @Test
    fun theColumnOpensOnThePlaylistWatchedLast() {
        show(lastPlaylist = sport.key)
        press(Key.Back)
        assertTrue(exists(GUIDE_GROUPS_TAG))
        assertEquals("Sport", group())
        press(Key.DirectionUp)
        assertEquals("Soirée", group())
        press(Key.DirectionDown, Key.DirectionRight)
        assertTrue(isOn("Stade+", "1"))
        press(Key.DirectionLeft, Key.DirectionLeft, Key.DirectionLeft)
        assertEquals("Sport", group())
    }

    /** Through the past of its line, which Left goes through first. */
    @Test
    fun leftLeadsToItToo() {
        show(lastPlaylist = sport.key)
        repeat(8) { if (!exists(GUIDE_GROUPS_TAG)) press(Key.DirectionLeft) }
        assertEquals("Sport", group())
    }

    @Test
    fun theColumnOpensWhereTheRemoteWent() {
        show(lastPlaylist = sport.key)
        press(Key.DirectionDown, Key.Back)
        assertEquals("France", group())
    }

    @Test
    fun aPlaylistThatIsGoneChangesNothing() {
        show(lastPlaylist = "playlist/gone")
        press(Key.Back)
        assertEquals("France", group())
    }

    /** It is on another playlist already. */
    @Test
    fun fromAPlaylistTheColumnOpensOnIt() {
        show(13, evening.key, lastPlaylist = sport.key)
        press(Key.Back)
        assertEquals("Soirée", group())
    }
}
