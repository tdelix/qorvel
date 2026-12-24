package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import io.github.zimbrel.qorvel.core.device.StartScreen
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.tv.channels.LIST_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.guide.GUIDE_GROUP_TAG
import io.github.zimbrel.qorvel.tv.guide.GUIDE_SHEET_TAG
import io.github.zimbrel.qorvel.tv.guide.GUIDE_TAG
import io.github.zimbrel.qorvel.tv.organize.MENU_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.organize.MENU_TAG
import io.github.zimbrel.qorvel.tv.organize.MenuAction
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.time.Duration.Companion.seconds

/**
 * The menus with the actions that the app itself gives them, over the whole app: the tests of the menus make up their own, and would not see one lost.
 * What is offered is written here, for a line lost or added to be named. Fictive values only.
 */
@OptIn(ExperimentalTestApi::class)
class RealMenusTest : ProfilesAppTest() {

    private val key = AesGcmCipher.sessionKey()

    /** Alpha was watched, Beta is in the group « Soir » and in the playlist « Soirée », Gamma comes in two qualities; the remote is on Alpha, in its country. */
    private fun opened() {
        val now = OffsetDateTime.now(ZoneOffset.UTC)
        val format = DateTimeFormatter.ofPattern("yyyyMMddHHmmss Z")
        val lines = listOf("Alpha" to "one.fr", "Beta" to "two.fr", "Gamma HD" to "three.fr", "Gamma FHD" to "three.fr")
        app.answer(
            "/list.m3u",
            "#EXTM3U url-tvg=\"${app.address("/guide.xml")}\"\n" +
                lines.joinToString("") { (name, id) -> "#EXTINF:-1 tvg-id=\"$id\" group-title=\"FR News\",$name\n${app.address("/play")}?${name.replace(" ", "")}\n" },
        )
        app.answer(
            "/guide.xml",
            "<tv>" + listOf("one.fr", "two.fr", "three.fr").joinToString("") {
                """<channel id="$it"/><programme start="${now.minusHours(1).format(format)}" stop="${now.plusHours(2).format(format)}" channel="$it"><title>Magazine</title></programme>"""
            } + "</tv>",
        )
        app.answer("/play") { app.heldStream() }
        graph = app.start(key)
        show(app.address("/list.m3u"))
        awaitCursor("Alpha")
        await("Magazine")
        runBlocking {
            assertEquals(SettingEnd.DONE, graph.chooseStartScreen(StartScreen.LIST).await())
            val channels = graph.channelLists().filterNotNull().first().channels.entries.associate { it.value.name to it.key }
            val beta = Delivered(channels.getValue("Beta"), "Beta", null)
            of(inUse()).createGroup("Soir", null, listOf(beta))
            of(inUse()).playlists.create("Soirée", listOf(beta))
            graph.watched(inUse(), channels.getValue("Alpha"), 10.seconds).join()
        }
        close()
        graph = app.start(key)
        show()
        // The list opens on the first channel of the first group that is neither the playlists nor what was watched last: that of the user.
        awaitCursor("Beta")
        toChannel("Alpha", COUNTRY)
    }

    private fun isOn(text: String) = compose.onAllNodes(hasTestTag(LIST_CURSOR_TAG) and hasText(text)).fetchSemanticsNodes().isNotEmpty()

    /** From a channel of the list, or the theme of a country, to the group [name]; a country is folded there. */
    private fun toGroup(name: String) {
        press(Remote.LEFT)
        // A theme of a country leads to the other themes of that country alone, until it folds.
        if (isOn(THEME)) press(Remote.LEFT)
        repeat(8) { press(Remote.UP) }
        repeat(8) { if (!isOn(name)) press(Remote.DOWN) }
        awaitCursor(name)
    }

    private fun toChannel(name: String, group: String) {
        toGroup(group)
        press(Remote.RIGHT)
        if (isOn(THEME)) press(Remote.RIGHT)
        repeat(4) { if (!isOn(name)) press(Remote.DOWN) }
        awaitCursor(name)
    }

    private fun selected() = compose.onNode(hasTestTag(MENU_CURSOR_TAG)).fetchSemanticsNode().config[SemanticsProperties.Text].first().text

    /** The lines of the open menu, the remote going through all of them: they may not all fit. */
    private fun lines(): List<String> {
        compose.waitUntilExactlyOneExists(hasTestTag(MENU_CURSOR_TAG), TIMEOUT_MS)
        return walk(Remote.DOWN, ::selected)
    }

    private fun walk(next: Remote, selected: () -> String): List<String> = buildList {
        while (selected() != lastOrNull()) {
            add(selected())
            press(next)
        }
    }

    /** Those of the menu of what the remote is on, closed then. */
    private fun menu(): List<String> {
        holdOk()
        return lines().also { closeMenu() }
    }

    private fun closeMenu() {
        back()
        compose.waitUntilDoesNotExist(hasTestTag(MENU_TAG), TIMEOUT_MS)
    }

    /** What is lost comes first, by its name. */
    private fun assertOffers(where: String, offered: List<String>, vararg expected: String) {
        assertEquals("$where: no longer offered", emptyList<String>(), expected.toList() - offered.toSet())
        assertEquals("$where: not known here", emptyList<String>(), offered - expected.toSet())
        assertEquals("$where: the order", expected.toList(), offered)
    }

    /** Whatever menu it is in. An action that is new goes in the menus below too. */
    @Test
    fun theAppOffersEveryAction() {
        graph = app.start()
        // It stands for those that hide, which are offered or not by themselves.
        val expected = MenuAction.entries - MenuAction.HIDE
        assertEquals("no longer offered", emptyList<MenuAction>(), expected - graph.organizer.actions)
    }

    @Test
    fun aChannelOffersAllThatTheAppCanDoOfIt() {
        opened()
        val own = arrayOf(
            "Ajouter à une playlist…", "Ajouter à « Soir »", "Nouveau groupe avec cette chaîne", "Renommer", "Changer le logo", "Déplacer dans la liste",
            "Masquer…", "Moteur de lecture…", "Sélectionner plusieurs", "Éléments masqués…",
        )
        assertOffers("a channel", menu(), "Ajouter aux favoris", *own)
        choose("Ajouter aux favoris")
        compose.waitUntil(TIMEOUT_MS) { "Retirer des favoris" in menu() }
        assertOffers("a favourite", menu(), "Retirer des favoris", *own)
        choose("Masquer…")
        assertOffers("what hides", lines(), "Masquer Alpha", "Masquer le groupe « France · Infos »", "Masquer le pays « France »", "Masquer le thème « Infos »")
        // To the line that led there, then out.
        back()
        closeMenu()

        toChannel("Alpha", "Récent")
        assertOffers("a channel watched last", menu(), "Retirer des récents", "Retirer des favoris", *own.filter { it != "Déplacer dans la liste" }.toTypedArray())
        toChannel("Beta", "Soir")
        assertOffers("a channel of a group of the user", menu(), "Ajouter aux favoris", "Ajouter à une playlist…", "Retirer du groupe", *own.drop(2).toTypedArray())
        toChannel("Beta", "Soirée")
        assertOffers(
            "a channel of a playlist", menu(),
            "Retirer de la playlist", "Déplacer dans la playlist", "Ajouter aux favoris", "Ajouter à une playlist…",
        )
    }

    @Test
    fun theQualitiesOfAChannelAreSeparatedThenPutTogetherAgain() {
        opened()
        toChannel("Gamma", COUNTRY)
        assertEquals(1, menu().count { it == "Séparer une qualité…" })
        choose("Séparer une qualité…")
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { "Regrouper avec ses autres qualités" in menu() }
    }

    @Test
    fun aGroupAndAPlaylistOfferAllThatTheAppCanDoOfThem() {
        opened()
        toGroup(COUNTRY)
        // A country folded has no menu: the group is its theme.
        press(Remote.RIGHT)
        awaitCursor(THEME)
        assertOffers(
            "a group", menu(),
            "Déplacer dans la liste", "Masquer le groupe « France · Infos »", "Nouveau groupe", "Nouvelle playlist", "Sélectionner plusieurs", "Éléments masqués…",
        )
        toGroup("Soir")
        assertOffers(
            "a group of the user", menu(),
            "Renommer", "Déplacer dans la liste", "Supprimer « Soir »", "Nouveau groupe", "Nouvelle playlist", "Sélectionner plusieurs", "Éléments masqués…",
        )
        press(Remote.RIGHT)
        toGroup("Soirée")
        assertOffers(
            "a playlist", menu(),
            "Renommer la playlist", "Premier numéro : 1", "Déplacer la playlist", "Supprimer la playlist", "Nouvelle playlist", "Éléments masqués…",
        )
    }

    private fun tap(key: Key) {
        compose.onNode(isFocused()).performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun toTheGuide() {
        tap(Key.Guide)
        compose.waitUntilExactlyOneExists(hasTestTag(GUIDE_TAG), TIMEOUT_MS)
        compose.waitUntilAtLeastOneExists(isSelected() and hasText("Magazine"), TIMEOUT_MS)
    }

    /** The button of the sheet the remote is on. */
    private fun button() = compose.onAllNodes(isSelected() and hasAnyAncestor(hasTestTag(GUIDE_SHEET_TAG)), useUnmergedTree = false).fetchSemanticsNodes()
        .single().config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString { it.text }

    /** Those of the sheet of the programme the remote is on, which stays open. */
    private fun sheet(): List<String> {
        holdOk()
        compose.waitUntilExactlyOneExists(hasTestTag(GUIDE_SHEET_TAG), TIMEOUT_MS)
        return walk(Remote.RIGHT, ::button)
    }

    private fun groupOfTheGuide() = compose.onAllNodes(hasTestTag(GUIDE_GROUP_TAG), useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()?.config?.getOrNull(SemanticsProperties.Text)?.single()?.text

    @Test
    fun theGuideOffersThePlaylistsAndWhatLeavesTheRecentOnes() {
        opened()
        toChannel("Alpha", "Récent")
        toTheGuide()
        assertOffers("a programme of a channel watched last", sheet(), "Regarder", "Playlists…", "Retirer des récents")
        press(Remote.LEFT, Remote.OK)
        assertOffers("the playlists of a channel", lines(), "Soirée", "Nouvelle playlist")
    }

    @Test
    fun aPlaylistOfTheGuideOffersAllThatTheAppCanDoOfIt() {
        opened()
        toChannel("Beta", "Soirée")
        toTheGuide()
        assertOffers("a programme of a playlist", sheet(), "Regarder", "Playlists…")
        press(Remote.OK)
        assertOffers("a channel of a playlist", lines(), "Retirer de la playlist", "Ajouter à une playlist…")
        closeMenu()
        back()
        compose.waitUntilDoesNotExist(hasTestTag(GUIDE_SHEET_TAG), TIMEOUT_MS)
        back()
        compose.waitUntil(TIMEOUT_MS) { groupOfTheGuide() == "Soirée" }
        assertOffers("a playlist", menu(), "Renommer la playlist", "Premier numéro : 1", "Supprimer la playlist", "Nouvelle playlist")
    }

    private companion object {
        const val COUNTRY = "France"
        const val THEME = "Infos"
    }
}
