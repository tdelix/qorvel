package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.core.device.ResumePlace
import io.github.zimbrel.qorvel.core.device.ResumeScreen
import io.github.zimbrel.qorvel.core.device.StartScreen
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.remote.Gesture
import io.github.zimbrel.qorvel.core.remote.KeyPress
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteMapping
import io.github.zimbrel.qorvel.core.remote.RemoteMappingFile
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What another device changes of the settings of this television is in use at once, over the whole app. Fictive values only. */
@OptIn(ExperimentalTestApi::class)
class SettingsFromElsewhereTest : ProfilesAppTest() {

    private fun text(value: String) = OverlayValue.Text(value)

    private fun number(value: Long) = OverlayValue.Integer(value)

    private fun start() {
        graph = app.start()
        showPortal()
    }

    private fun openVault() = runBlocking { graph.database.await().vaultQueries.insert(ByteArray(16), ByteArray(32), ByteArray(32), 1L) }

    private fun SettingEnd.isDone() = assertEquals(SettingEnd.DONE, this)

    private fun table(key: Int) = RemoteMappingFile.encode(RemoteMapping(global = mapOf(KeyPress(key, Gesture.SHORT) to RemoteAction.GUIDE)))

    @Test
    fun theSettingsOfTheDeviceAreInUseAtOnce() {
        start()
        val profile = inUse()
        runBlocking {
            graph.chooseStartScreen(StartScreen.WHERE_I_WAS).await().isDone()
            graph.keepPlace(ResumePlace(profile, ResumeScreen.GUIDE)).join()
            assertNotNull(graph.resumePlace(profile))
        }

        receive(
            "set/screen_margin" to number(3), "set/idle_stop_hours" to number(2), "set/start_screen" to text("guide"),
            "set/remote_mapping" to text(table(183)), "set/double_press_millis" to number(450),
        )

        assertEquals(3, graph.screenMargin.value)
        assertEquals(2, graph.idleStop.value)
        assertEquals(StartScreen.GUIDE, graph.startScreen.value)
        assertNull("it goes with the choice", runBlocking { graph.resumePlace(profile) })
        assertEquals(RemoteAction.GUIDE, graph.remote.value.mapping.global[KeyPress(183, Gesture.SHORT)])
        assertEquals(450L, graph.remote.value.timing.doubleTapMillis)
    }

    @Test
    fun aValueThatTheTelevisionCannotHaveChangesNothing() {
        start()
        runBlocking {
            graph.chooseScreenMargin(2).await().isDone()
            graph.chooseIdleStop(4).await().isDone()
            graph.chooseStartScreen(StartScreen.LIST).await().isDone()
        }
        val remote = graph.remote.value
        val accent = graph.profile.value?.accent

        receive(
            "set/screen_margin" to text("wide"), "set/idle_stop_hours" to number(900), "set/start_screen" to text("cinema"),
            "set/remote_mapping" to text("{"), "set/of_a_later_version" to number(1), "own/profile/${inUse()}/accent" to text("red"),
        )

        assertEquals(listOf<Any?>(2, 4, StartScreen.LIST, remote), listOf(graph.screenMargin.value, graph.idleStop.value, graph.startScreen.value, graph.remote.value))
        assertEquals(accent, graph.profile.value?.accent)
    }

    /** The table that another device wrote is not to go with the next key that is set here. */
    @Test
    fun aKeySetHereIsAddedToTheTableOfAnotherDevice() {
        start()
        receive("set/remote_mapping" to text(table(183)))
        val here = KeyPress(184, Gesture.SHORT)
        runBlocking { graph.changeRemote({ it.copy(mapping = it.mapping.withGlobal(here, RemoteAction.GUIDE)) }).await() }.isDone()
        assertEquals(setOf(183, 184), graph.remote.value.mapping.global.keys.map { it.keyCode }.toSet())
    }

    @Test
    fun theLooksOfTheProfileInUseFollowAndThoseOfAnotherDoNot() {
        start()
        val profile = inUse()
        val child = child()
        assertEquals(profile, graph.profile.value?.id)

        receive("own/profile/$child/accent" to text("#112233"), "own/profile/$profile/accent" to text("#5b7cfa"), "own/profile/$profile/audio_languages" to text("nl,fr"))

        compose.waitUntil(TIMEOUT_MS) { graph.profile.value?.accent == "#5b7cfa" }
        assertEquals(listOf("nl", "fr"), graph.profile.value?.audioLanguages)
        assertEquals(profile to false, graph.profile.value?.let { it.id to it.isChild })
    }

    @Test
    fun anEngineChosenElsewhereIsKnownAsSuchUntilOneIsChosenHere() {
        start()
        val line = listOf(Channel(source, "1"))
        receive("set/engine.channel/$source/1" to text("libvlc"))
        assertEquals(mapOf(line.single() to EngineChoice.LIBVLC), graph.engines.value)
        assertTrue(graph.isEngineFromElsewhere(line))
        assertTrue(!graph.isEngineFromElsewhere(listOf(Channel(source, "2"))))

        runBlocking { graph.useLibVlc(line).join() }
        assertTrue(!graph.isEngineFromElsewhere(line))
    }

    @Test
    fun theSettingsThatAreOpenShowItWithTheRemoteWhereItWas() {
        start()
        openVault()
        val profile = inUse()
        openSettings("Guide et liste")
        press(Remote.RIGHT)
        repeat(9) { if (compose.onAllNodes(isFocused() and hasText(NUMBERS)).fetchSemanticsNodes().isEmpty()) press(Remote.DOWN) }
        awaitFocus(NUMBERS)

        receive("own/layout/$profile/show_numbers" to number(1), "own/layout/$profile/ranking" to text(ChannelRanking.THEME.code))

        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(isFocused() and hasText(NUMBERS) and hasText("Affichés")).fetchSemanticsNodes().size == 1 }
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasText(RANKING) and hasText("Thème")).fetchSemanticsNodes().size == 1 }
        assertEquals(ChannelRanking.THEME, runBlocking { graph.ranking() })
    }

    /** Nothing opens the exchanges without a vault. */
    @Test
    fun nothingIsWrittenForTheOthersWhileTheVaultIsOff() {
        start()
        runBlocking {
            graph.chooseScreenMargin(3).await().isDone()
            graph.useLibVlc(listOf(Channel(source, "1"))).join()
            assertEquals(emptyList<Any>(), graph.database.await().overlayFieldQueries.selectMentioning("device/").executeAsList())
        }
    }

    private companion object {
        const val NUMBERS = "Numéros des chaînes"
    }
}
