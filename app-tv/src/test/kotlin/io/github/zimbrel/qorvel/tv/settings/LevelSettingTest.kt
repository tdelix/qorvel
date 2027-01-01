package io.github.zimbrel.qorvel.tv.settings

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.device.RenderSetting
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.ListOrganizer
import io.github.zimbrel.qorvel.tv.organize.MenuAction
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import io.github.zimbrel.qorvel.tv.remote.DefaultMapping
import io.github.zimbrel.qorvel.tv.remote.RemoteControls
import io.github.zimbrel.qorvel.tv.tests.CrashExport
import io.github.zimbrel.qorvel.tv.tests.RemoteFileRead
import io.github.zimbrel.qorvel.tv.tests.TestTools
import io.github.zimbrel.qorvel.tv.ui.theme.ChosenColors
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The visual effects, where what is in place is read late, as while a list is refreshed. Fictive values only. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class LevelSettingTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val inPlace = MutableStateFlow<RenderSetting?>(null)
    private val chosen = mutableListOf<RenderSetting>()

    private val source = SettingsSource(
        ListOrganizer(MenuAction.entries.toSet(), flowOf(emptyList())) { CompletableDeferred<GestureEnd>(GestureEnd.Done) },
        version = "1.2.3 (120)",
        searchUpdate = null,
        takesTestVersions = { false },
        takeTestVersions = { _, _ -> CompletableDeferred(SettingEnd.DONE) },
        damagedCopy = { null },
        deleteDamagedCopy = { CompletableDeferred(SettingEnd.DONE) },
        pin = PinSource({ null }, { Duration.ZERO }),
        rendering = inPlace,
        chooseRendering = { setting, _ -> CompletableDeferred(SettingEnd.DONE).also { chosen += setting } },
        language = MutableStateFlow(null),
        chooseLanguage = { CompletableDeferred(SettingEnd.DONE) },
        colors = MutableStateFlow(ChosenColors()),
        chooseColors = { CompletableDeferred(SettingEnd.DONE) },
        margin = MutableStateFlow(0),
        chooseMargin = { _, _ -> CompletableDeferred(SettingEnd.DONE) },
        profile = MutableStateFlow(null),
        chooseAudio = { CompletableDeferred(SettingEnd.DONE) },
        chooseSubtitles = { CompletableDeferred(SettingEnd.DONE) },
        remote = MutableStateFlow(RemoteControls(DefaultMapping)),
        changeRemote = { _, _ -> CompletableDeferred(SettingEnd.DONE) },
        tests = TestTools(
            exportRemote = { CompletableDeferred(SettingEnd.DONE) },
            remoteInFile = { RemoteFileRead.Found(DefaultMapping) },
            remoteFilePath = "remote.json",
            importRemote = { _, _ -> CompletableDeferred(SettingEnd.DONE) },
            exportChannels = { _, _ -> CompletableDeferred(SettingEnd.DONE) },
            channelsFilePath = "channels.csv",
            exportCrash = { _, onEnded -> CompletableDeferred(SettingEnd.DONE).also { onEnded(CrashExport.Done) } },
            crashFilePath = "crash.txt",
            lastOpening = MutableStateFlow(null),
        ),
    )

    private fun press(keys: List<Key>) = keys.forEach { key ->
        compose.onAllNodes(isFocused()).onLast().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun assertOn(text: String) = compose.onAllNodes(isFocused()).onLast().assert(hasText(text) or hasAnyDescendant(hasText(text)))

    /** On the line of the effects: the third of the fourth section. */
    private fun toTheEffects() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            QorvelTheme { SettingsScreen(source, RenderLevel.STANDARD, onTop = {}, profile = "P", onProfiles = {}, isChild = false, onSources = {}) }
        }
        compose.waitForIdle()
        press(listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionDown, Key.DirectionRight, Key.DirectionDown, Key.DirectionDown))
        assertOn("Effets visuels")
    }

    private fun shown(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().size

    @Test
    fun okBeforeWhatIsInPlaceIsReadLeadsToTheLevelsAndOneIsChosen() {
        toTheEffects()
        press(listOf(Key.DirectionCenter))
        assertOn("Automatique")
        assertEquals("none is said to be in use", 0, shown("En cours"))
        press(listOf(Key.DirectionDown, Key.DirectionCenter))
        assertEquals(listOf(RenderSetting.entries[1]), chosen)
    }

    @Test
    fun whatIsInPlaceIsSaidOnceReadAndTheRemoteStaysWhereItIs() {
        toTheEffects()
        press(listOf(Key.DirectionCenter, Key.DirectionDown))
        inPlace.value = RenderSetting.RICH
        compose.waitForIdle()
        assertEquals(1, shown("En cours"))
        press(listOf(Key.DirectionCenter))
        assertEquals(listOf(RenderSetting.entries[1]), chosen)
    }

    /** A second press may come before the viewer sees that nothing is known yet. */
    @Test
    fun okAgainBeforeWhatIsInPlaceIsReadChoosesNothing() {
        toTheEffects()
        press(listOf(Key.DirectionCenter, Key.DirectionCenter))
        assertEquals(emptyList<RenderSetting>(), chosen)
        assertOn("Automatique")
        press(listOf(Key.DirectionDown, Key.DirectionUp, Key.DirectionCenter))
        assertEquals("gone back to by the viewer", listOf(RenderSetting.AUTOMATIC), chosen)
    }

    @Test
    fun theRemoteGoesToWhatIsInPlaceOnceReadUnlessItWasMoved() {
        toTheEffects()
        press(listOf(Key.DirectionCenter))
        inPlace.value = RenderSetting.STANDARD
        compose.waitForIdle()
        press(listOf(Key.DirectionDown, Key.DirectionCenter))
        assertEquals("the one after it", listOf(RenderSetting.RICH), chosen)
    }

    @Test
    fun theRemoteStartsOnWhatIsInPlace() {
        inPlace.value = RenderSetting.entries[2]
        toTheEffects()
        press(listOf(Key.DirectionCenter, Key.DirectionDown, Key.DirectionCenter))
        assertEquals(listOf(RenderSetting.entries[3]), chosen)
    }
}
