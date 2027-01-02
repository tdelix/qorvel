package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.tv.organize.PANEL_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.settings.OWN_SETTINGS_TAG
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What this television keeps for itself of the settings the devices share, with the remote alone, over the whole app. */
@OptIn(ExperimentalTestApi::class)
class OwnSettingsTest : ProfilesAppTest() {

    private fun openVault() = runBlocking { graph.database.await().vaultQueries.insert(ByteArray(16), ByteArray(32), ByteArray(32), 1L) }

    private fun shared() = runBlocking { graph.database.await().profileQueries.selectById(graph.profile.value!!.id).executeAsOne() }

    private fun awaitEntry(value: String) =
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(isFocused() and hasText(TITLE) and hasText(value)).fetchSemanticsNodes().size == 1 }

    private fun awaitLine(title: String, state: String) =
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasTestTag(PANEL_CURSOR_TAG) and hasText(title) and hasText(state)).fetchSemanticsNodes().size == 1 }

    private fun downToLine(title: String) {
        repeat(9) { if (compose.onAllNodes(hasTestTag(PANEL_CURSOR_TAG) and hasText(title)).fetchSemanticsNodes().isEmpty()) press(Remote.DOWN) }
    }

    private fun open() {
        openSettings(SECTION)
        press(Remote.RIGHT)
        downTo(TITLE)
        awaitEntry("0")
        // Another profile keeps others.
        await("Pour le profil « Profil principal »")
        press(Remote.OK)
        compose.waitUntilExactlyOneExists(hasTestTag(OWN_SETTINGS_TAG), TIMEOUT_MS)
    }

    private fun SettingEnd.isDone() = assertEquals(SettingEnd.DONE, this)

    /** It comes with the vault, without the settings being opened again. */
    @Test
    fun nothingOfItShowsWhileTheVaultIsOff() {
        graph = app.start()
        showPortal()
        openSettings(SECTION)
        press(Remote.RIGHT, Remote.DOWN)
        awaitFocus("Sources et guides")
        compose.onNode(hasText(TITLE)).assertDoesNotExist()
        openVault()
        await(TITLE)
        downTo(TITLE)
        awaitEntry("0")
    }

    @Test
    fun aSettingIsKeptHereThenSharedAgain() {
        graph = app.start()
        showPortal()
        openVault()
        open()
        awaitLine("Langue audio", SHARED)
        downToLine("Couleurs")
        awaitLine("Couleurs", SHARED)
        press(Remote.OK)
        awaitLine("Couleurs", OWN)
        await("« Couleurs » ne change plus que sur cet appareil.")
        runBlocking { graph.chooseColors(graph.colors.value.copy(accent = Color(0xFF5B7CFA))).await() }.isDone()
        assertEquals(null, shared().accent)
        assertTrue(graph.profile.value?.accent != null)

        press(Remote.OK)
        awaitLine("Couleurs", SHARED)
        await("« Couleurs » est de nouveau comme sur vos appareils.")
        compose.waitUntil(TIMEOUT_MS) { graph.profile.value?.accent == null }
        press(Remote.OK)
        awaitLine("Couleurs", OWN)
        back()
        awaitEntry("1")
        leaveSettings(SECTION)
    }

    /** The settings and the lists, open under it, go back at once to what the others have. */
    @Test
    fun whatIsSharedAgainShowsAtOnce() {
        graph = app.start()
        showPortal()
        openVault()
        val ranking = runBlocking { graph.ranking() }
        runBlocking { graph.setOwn(setOf("ranking", "show_numbers"), isOwn = true).await() }.isDone()
        rankBy("Thème")
        assertEquals(ChannelRanking.THEME, runBlocking { graph.ranking() })
        runBlocking { graph.showNumbers(true).await() }.isDone()
        openSettings(SECTION)
        press(Remote.RIGHT)
        downTo(TITLE)
        awaitEntry("2")
        press(Remote.OK)
        for (title in listOf(RANKING, "Numéros des chaînes")) {
            downToLine(title)
            awaitLine(title, OWN)
            press(Remote.OK)
            awaitLine(title, SHARED)
        }
        assertEquals(ranking, runBlocking { graph.ranking() })
        back()
        awaitEntry("0")
        back()
        awaitFocus(SECTION)
        press(Remote.UP, Remote.UP, Remote.UP)
        awaitFocus("Liste et guide")
        press(Remote.RIGHT)
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasText("Numéros des chaînes") and hasText("Masqués")).fetchSemanticsNodes().size == 1 }
    }

    /** The vault was given up: the entry goes with the last value given back, and the remote is not to go with it. */
    @Test
    fun theLastValueGivenBackWithoutAVaultTakesTheEntryAway() {
        graph = app.start()
        showPortal()
        runBlocking { graph.setOwn(setOf("audio_languages"), isOwn = true).await() }.isDone()
        openSettings(SECTION)
        press(Remote.RIGHT)
        downTo(TITLE)
        awaitEntry("1")
        press(Remote.OK)
        awaitLine("Langue audio", OWN)
        press(Remote.OK)
        awaitLine("Langue audio", SHARED)
        back()
        awaitFocus(SECTION)
        compose.onNode(hasText(TITLE)).assertDoesNotExist()
    }

    private companion object {
        const val SECTION = "Profils et sources"
        const val TITLE = "Réglages partagés"
        const val SHARED = "Partagé avec vos appareils"
        const val OWN = "Propre à cet appareil"
    }
}
