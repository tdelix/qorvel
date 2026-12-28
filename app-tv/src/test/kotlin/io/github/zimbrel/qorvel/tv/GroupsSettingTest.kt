package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import io.github.zimbrel.qorvel.core.model.GroupMode
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.tv.groups.GROUPS_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.groups.GROUPS_TAG
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The groups of the providers, of the countries and of the themes in the settings, with the remote alone, over the whole app. Fictive values only. */
@OptIn(ExperimentalTestApi::class)
class GroupsSettingTest : ProfilesAppTest() {

    private fun openGroups() {
        openSettings("Rangement")
        press(Remote.RIGHT, Remote.DOWN)
        awaitFocus("Corriger les groupes")
        press(Remote.OK)
        compose.waitUntilExactlyOneExists(hasTestTag(GROUPS_TAG), TIMEOUT_MS)
    }

    private fun awaitOn(vararg texts: String) =
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(texts.fold(hasTestTag(GROUPS_CURSOR_TAG)) { found, text -> found.and(hasText(text, substring = true)) }).fetchSemanticsNodes().size == 1 }

    private fun places() = runBlocking { graph.channelLists().filterNotNull().first() }.channels.values.associate { it.name to it.place }

    private fun awaitPlace(name: String, country: String?, theme: String?) = compose.waitUntil(TIMEOUT_MS) { places()[name] == CountryTheme(country, theme) }

    private fun group() = ProviderGroup(source, "10")

    private fun corrections() = runBlocking { graph.overlayEditor.await().household.group(group()) }

    private fun assertNone(text: String) = compose.onNode(hasText(text, substring = true)).assertDoesNotExist()

    private fun showSome() {
        graph = app.start()
        showPortal("FR| Delta", "BE| Epsilon", "BE| Sport One", "Zeta XXX", first = "Delta")
        awaitPlace("Delta", "FR", "news")
    }

    @Test
    fun theModesShowTheGroupsAndTheModeIsKeptForTheProfile() {
        showSome()
        openGroups()
        // By country at first.
        awaitOn("France")
        press(Remote.RIGHT)
        awaitOn("Infos", "Delta", "Pays : nom du groupe ou de la chaîne", "Thème : nom du groupe ou de la chaîne")
        back()
        awaitOn("France")
        press(Remote.UP)
        awaitOn("Par pays")
        press(Remote.RIGHT)
        awaitOn("Global")
        press(Remote.DOWN)
        awaitOn("Infos")
        press(Remote.OK)
        awaitOn("France")
        press(Remote.LEFT, Remote.UP, Remote.LEFT, Remote.LEFT)
        awaitOn("Fournisseur")
        press(Remote.DOWN)
        awaitOn("News", "3")
        press(Remote.RIGHT)
        awaitOn("Delta", "France : nom du groupe ou de la chaîne", "Infos : nom du groupe ou de la chaîne")
        // Those for adults are locked.
        assertNone("Zeta")
        compose.waitUntil(TIMEOUT_MS) { runBlocking { of(inUse()).layout().groupMode } == GroupMode.PROVIDER }
        back()
        back()
        awaitFocus("Corriger les groupes")
        press(Remote.OK)
        awaitOn("News")
        assertEquals(GroupMode.PROVIDER, runBlocking { of(inUse()).layout().groupMode })
    }

    /** Held down on a channel it stops at the column of the groups; pressed again there it closes, as Back does. Among the modes it changes them. */
    @Test
    fun leftGoesUpOneLevelForEachPress() {
        showSome()
        openGroups()
        awaitOn("France")
        press(Remote.RIGHT)
        awaitOn("Infos", "Delta")
        compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionLeft, pressDurationMillis = 2_000) }
        awaitOn("France")
        press(Remote.UP)
        awaitOn("Par pays")
        press(Remote.LEFT, Remote.LEFT)
        awaitOn("Fournisseur")
        press(Remote.DOWN)
        awaitOn("News")
        press(Remote.LEFT)
        compose.onNode(hasTestTag(GROUPS_TAG)).assertDoesNotExist()
        awaitFocus("Corriger les groupes")
    }

    /** The name of a group is typed over them: the cursor has the arrows. */
    @Test
    fun leftIsForTheCursorInANameThatIsTyped() {
        showSome()
        openGroups()
        awaitOn("France")
        press(Remote.UP)
        awaitOn("Par pays")
        press(Remote.LEFT, Remote.DOWN)
        awaitOn("News")
        holdOkHere()
        awaitFocus("Renommer")
        press(Remote.OK)
        compose.waitUntilExactlyOneExists(hasSetTextAction(), TIMEOUT_MS)
        press(Remote.LEFT, Remote.LEFT)
        compose.onNode(hasSetTextAction() and isFocused()).assertExists()
        compose.onNode(hasTestTag(GROUPS_TAG)).assertExists()
    }

    /** The OK of gamepads. */
    @Test
    fun theButtonOfAGamepadActsAsOk() {
        showSome()
        openGroups()
        awaitOn("France")
        compose.onNode(isFocused()).performKeyInput { pressKey(Key.ButtonA) }
        awaitOn("Infos", "Delta")
    }

    /** A channel of the channel database, with its id-free name in the list of the provider. */
    @Test
    fun theChannelDatabaseTellsTheThemeOfAChannelAndSaysSo() {
        graph = app.start()
        showPortal("UK| BBC Four", first = "BBC Four")
        awaitPlace("BBC Four", "GB", "documentary")
        openGroups()
        awaitOn("Royaume-Uni")
        press(Remote.RIGHT)
        awaitOn("Documentaires", "BBC Four", "Pays : base iptv-org", "Thème : base iptv-org")
    }

    /** The decoration lines of a list are no channels; the channels without group that follow one take its label for group. */
    @Test
    fun aSeparatorIsNoChannelAndNamesTheGroupOfThoseThatFollowIt() {
        val separator = "•●★-----|BE| BELGIQUE |BE|-----★●•"
        graph = app.start()
        showPortal("FR| Delta", separator, "Epsilon", "Eta", first = "Delta", ungrouped = setOf(separator, "Epsilon", "Eta"))
        compose.waitUntil(TIMEOUT_MS) { places().let { it["Epsilon"]?.country == "BE" && it["Eta"]?.country == "BE" } }
        assertEquals(setOf("Delta", "Epsilon", "Eta"), places().keys)
        openGroups()
        awaitOn("France")
        press(Remote.UP)
        awaitOn("Par pays")
        press(Remote.LEFT)
        awaitOn("Fournisseur")
        press(Remote.DOWN)
        awaitOn("News", "1")
        press(Remote.DOWN)
        awaitOn("|BE| BELGIQUE |BE|", "2")
        assertNone("•●★")
        assertNone("Sans groupe")
    }

    /** Under each country, the radios then the channels of no theme, with the others, come last; no theme is unknown. */
    @Test
    fun theRadiosThenTheOthersComeLastInEachCountry() {
        graph = app.start()
        val ungrouped = setOf("FR| Quux", "FR| Radio Omega")
        showPortal("FR| Quux", "FR| Radio Omega", "FR| Delta", first = "Quux", ungrouped = ungrouped)
        awaitPlace("Quux", "FR", "other")
        awaitPlace("Radio Omega", "FR", "radio")
        awaitPlace("Delta", "FR", "news")
        openGroups()
        awaitOn("France")
        press(Remote.RIGHT)
        awaitOn("Infos", "Delta")
        press(Remote.DOWN)
        awaitOn("Radios", "Radio Omega", "Thème : radio")
        press(Remote.DOWN)
        awaitOn("Autres", "Quux", "Thème : rien trouvé")
        assertNone("inconnu")
    }

    @Test
    fun aLargeGeneralChannelSaysWhereItsThemeComesFrom() {
        graph = app.start()
        showPortal("DE| ZDF", first = "ZDF")
        awaitPlace("ZDF", "DE", "general")
        openGroups()
        awaitOn("Allemagne")
        press(Remote.RIGHT)
        awaitOn("Généralistes", "ZDF", "Pays : base iptv-org", "Thème : liste des chaînes généralistes")
    }

    @Test
    fun aChannelIsPutInAnotherCountryThenBack() {
        showSome()
        openGroups()
        awaitOn("France")
        press(Remote.RIGHT)
        awaitOn("Infos", "Delta")
        // All the channels of the theme, then what is known of the one that is chosen.
        press(Remote.OK)
        awaitFocus("Delta")
        press(Remote.OK)
        awaitFocus("Pays")
        press(Remote.OK)
        awaitFocus("France")
        press(Remote.UP)
        awaitFocus("Belgique")
        // Left gives no choice up.
        press(Remote.LEFT)
        awaitFocus("Belgique")
        press(Remote.OK)
        awaitNoDialog()
        await("Choix enregistré pour Delta.")
        awaitPlace("Delta", "BE", "news")
        // Its country is empty from then on: the remote is on the one that took its place.
        awaitOn("Belgique")
        assertNone("France")

        press(Remote.RIGHT, Remote.OK)
        downTo("Delta")
        press(Remote.OK)
        awaitFocus("choisi à la main")
        // Back to the list it was chosen in, on the same one.
        downTo("Fermer")
        press(Remote.OK)
        awaitFocus("Delta")
        press(Remote.OK)
        awaitFocus("choisi à la main")
        press(Remote.OK)
        awaitFocus("Belgique")
        press(Remote.UP, Remote.UP)
        downTo("Laisser QorveL choisir")
        press(Remote.OK)
        awaitNoDialog()
        awaitPlace("Delta", "FR", "news")
        await("Choix retiré pour Delta.")
    }

    private fun holdOkHere() {
        compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionCenter, pressDurationMillis = 700) }
        compose.waitForIdle()
    }

    private fun toTheGroupOfTheProvider() {
        press(Remote.UP, Remote.LEFT, Remote.DOWN)
        awaitOn("News")
    }

    @Test
    fun aGroupOfTheProviderIsRenamedThenGoesBackToItsName() {
        showSome()
        openGroups()
        awaitOn("France")
        toTheGroupOfTheProvider()
        holdOkHere()
        awaitFocus("Renommer")
        press(Remote.OK)
        type("Journaux")
        awaitOn("Journaux")
        assertEquals("Journaux" to "News", corrections().run { name to deliveredName })
        // Its short press opens it, as any other.
        press(Remote.OK)
        awaitOn("Delta")
        press(Remote.LEFT)
        holdOkHere()
        awaitFocus("Renommer")
        compose.onNode(hasText("Nom donné par le fournisseur : News", substring = true)).assertExists()
        press(Remote.OK)
        compose.waitUntilExactlyOneExists(hasSetTextAction(), TIMEOUT_MS)
        press(Remote.DOWN, Remote.RIGHT)
        awaitFocus("Nom d’origine")
        press(Remote.OK)
        awaitOn("News")
        assertEquals(null, corrections().name)
    }

    /** Without a key to press, as a screen reader asks for it. */
    @Test
    fun theLinesActForAScreenReader() {
        showSome()
        openGroups()
        awaitOn("France")
        toTheGroupOfTheProvider()
        compose.onNode(hasTestTag(GROUPS_CURSOR_TAG)).performSemanticsAction(SemanticsActions.OnLongClick)
        awaitFocus("Renommer")
        press(Remote.LEFT)
        awaitNoDialog()
        compose.onNode(hasTestTag(GROUPS_CURSOR_TAG)).performSemanticsAction(SemanticsActions.OnClick)
        awaitOn("Delta")
    }

    @Test
    fun leftClosesWhatIsOfAGroupAndChangesNothing() {
        showSome()
        openGroups()
        awaitOn("France")
        toTheGroupOfTheProvider()
        holdOkHere()
        awaitFocus("Renommer")
        press(Remote.LEFT)
        awaitNoDialog()
        awaitOn("News")
        assertEquals(null, corrections().name)
    }

    @Test
    fun theThemeOfAWholeGroupIsChosen() {
        showSome()
        openGroups()
        awaitOn("France")
        toTheGroupOfTheProvider()
        compose.onNode(isFocused()).performKeyInput { pressKey(Key.Menu) }
        awaitFocus("Renommer")
        downTo("Thème")
        press(Remote.OK)
        await("Thème de News")
        downTo("Musique")
        press(Remote.OK)
        awaitNoDialog()
        awaitPlace("Epsilon", "BE", "music")
        awaitPlace("Delta", "FR", "music")
        press(Remote.RIGHT)
        awaitOn("Musique : choisi pour son groupe")
    }

    /** What is for everyone takes the PIN; nothing for adults is named. */
    @Test
    fun aChildCorrectsWithThePinAlone() {
        showSome()
        runBlocking { assertTrue(graph.useProfile(child()).await()) }
        awaitCursor("Delta")
        openGroups()
        awaitOn("France")
        toTheGroupOfTheProvider()
        // The mode is the child's own.
        compose.waitUntil(TIMEOUT_MS) { runBlocking { of(inUse()).layout().groupMode } == GroupMode.PROVIDER }
        press(Remote.RIGHT)
        awaitOn("Delta")
        repeat(4) { press(Remote.DOWN) }
        assertNone("Zeta")
        awaitOn("Sport One")
        press(Remote.OK)
        awaitFocus("Pays")
        press(Remote.OK)
        awaitFocus("Belgique")
        press(Remote.DOWN)
        awaitFocus("France")
        press(Remote.OK)
        awaitPin()
        assertEquals(CountryTheme("BE", "news"), places()["Sport One"])
        pin(CODE)
        awaitNoDialog()
        awaitPlace("Sport One", "FR", "news")

        // Asked for again, then given up.
        back()
        holdOkHere()
        awaitFocus("Renommer")
        press(Remote.OK)
        type("Journaux")
        awaitPin()
        back()
        assertEquals(null, corrections().name)
    }
}
