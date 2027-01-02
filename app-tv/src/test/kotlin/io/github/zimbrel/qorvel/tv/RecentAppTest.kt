package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import io.github.zimbrel.qorvel.core.device.StartScreen
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.tv.channels.LIST_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.channels.channelRow
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

/** The channels watched last, one taken out of them from the list, over the whole app. */
@OptIn(ExperimentalTestApi::class)
class RecentAppTest : ProfilesAppTest() {

    private val key = AesGcmCipher.sessionKey()

    private fun isOn(text: String) = compose.onAllNodes(hasTestTag(LIST_CURSOR_TAG) and hasText(text)).fetchSemanticsNodes().isNotEmpty()

    /** Launched again after Delta, Epsilon then Zeta were watched, the remote on Zeta, the first one of their group. */
    private fun showRecent() {
        graph = app.start(key)
        showPortal("Delta", "Epsilon", "Zeta")
        runBlocking {
            assertEquals(SettingEnd.DONE, graph.chooseStartScreen(StartScreen.LIST).await())
            val channels = graph.channelLists().filterNotNull().first().channels.entries.associate { it.value.name to it.key }
            listOf("Delta", "Epsilon", "Zeta").forEach {
                graph.watched(inUse(), channels.getValue(it), 10.seconds).join()
                Thread.sleep(5)
            }
        }
        close()
        graph = app.start(key)
        show()
        awaitCursor("Delta")
        press(Remote.LEFT)
        repeat(4) { if (!isOn("Récent")) press(Remote.UP) }
        awaitCursor("Récent")
        press(Remote.RIGHT)
        awaitCursor("Zeta")
        await("3 chaînes")
    }

    /** Its line leaves at once, the remote on the one after it. */
    @Test
    fun oneTakenOutLeavesItsLineToTheNextOne() {
        showRecent()
        choose("Retirer des récents")
        awaitCursor("Epsilon")
        await("2 chaînes")
        await("Retiré des récents : Zeta")
        compose.onNode(channelRow("Zeta")).assertDoesNotExist()
        press(Remote.DOWN)
        awaitCursor("Delta")
        assertEquals("the history keeps it", 3, runBlocking { graph.latestWatched(inUse()).first() }.size)
    }

    @Test
    fun theLastOneTakenOutLeavesTheRemoteOnTheOneBefore() {
        showRecent()
        press(Remote.DOWN, Remote.DOWN)
        awaitCursor("Delta")
        choose("Retirer des récents")
        awaitCursor("Epsilon")
        await("2 chaînes")
    }

    /** From the menu that the app itself offers, not one that a test makes up. */
    @Test
    fun backPutsTheOneTakenOutBackWhereItWas() {
        showRecent()
        choose("Retirer des récents")
        awaitCursor("Epsilon")
        await("2 chaînes")
        compose.onNode(channelRow("Zeta")).assertDoesNotExist()
        back()
        awaitCursor("Zeta")
        await("3 chaînes")
        press(Remote.DOWN)
        awaitCursor("Epsilon")
    }
}
