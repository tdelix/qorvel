package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.tv.sources.SourceState
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.ui.language.TrackLanguages
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The languages a viewer chooses for the audio and the subtitles, over the whole app. */
@OptIn(ExperimentalTestApi::class)
class TrackLanguagesTest : ProfilesAppTest() {

    private fun awaitValue(setting: String, value: String) =
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(isFocused() and hasText(setting) and hasText(value)).fetchSemanticsNodes().isNotEmpty() }

    /** The setting under the list of its values keeps its focus, and may say the same. */
    private fun awaitInFront(text: String) =
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(isFocused() and inFront() and hasText(text)).fetchSemanticsNodes().size == 1 }

    /** Those of a profile as they are stored: audio, then subtitles. */
    private fun stored(profile: String) = runBlocking { graph.profiles().first() }.first { it.id == profile }.run { audioLanguages to subtitleLanguages }

    /** What the engine of the live screen is told, now and from then on. */
    private fun told(): TrackLanguages {
        val watching = graph.sourceFlow.state.value as SourceState.Watching
        val source = liveSource(graph, watching, graph.shortGuides(watching.playbacks), checkNotNull(graph.profile.value))
        return runBlocking { source.trackLanguages.first() }
    }

    @Test
    fun theAudioIsThatOfTheDeviceUntilALanguageIsChosenAndThatIsKept() {
        val key = AesGcmCipher.sessionKey()
        graph = app.start(key)
        showPortal()
        val profile = inUse()
        assertEquals(TrackLanguages(listOf("fr"), null), told())
        openSettings()
        press(Remote.RIGHT, Remote.DOWN)
        awaitValue("Langue audio", "Comme l’appareil")
        press(Remote.OK)
        awaitInFront("Comme l’appareil")
        // Those of the app first, in the words of the reader.
        listOf("Allemand", "Anglais", "Espagnol", "Français", "Néerlandais", "Albanais", "Arabe").forEach {
            press(Remote.DOWN)
            awaitInFront(it)
        }
        press(Remote.UP, Remote.UP, Remote.OK)
        awaitNoDialog()
        awaitValue("Langue audio", "Néerlandais")
        assertEquals(listOf("nl") to null, stored(profile))
        assertEquals(TrackLanguages(listOf("nl"), null), told())
        close()

        graph = app.start(key)
        show()
        awaitCursor("Delta")
        openSettings()
        press(Remote.RIGHT, Remote.DOWN)
        awaitValue("Langue audio", "Néerlandais")
        press(Remote.OK)
        awaitValue("Néerlandais", "En cours")
        repeat(5) { press(Remote.UP) }
        awaitInFront("Comme l’appareil")
        press(Remote.OK)
        awaitValue("Langue audio", "Comme l’appareil")
        assertEquals(null to null, stored(profile))
    }

    /** None of them is not what the device says: both are offered, and told apart. */
    @Test
    fun theSubtitlesAreThoseOfTheDeviceOrNoneOrInOneLanguage() {
        graph = app.start()
        showPortal()
        val profile = inUse()
        runBlocking { graph.chooseAudio("es").await() }
        openSettings()
        press(Remote.RIGHT)
        awaitValue("Sous-titres", "Comme l’appareil")
        press(Remote.OK)
        awaitInFront("Comme l’appareil")
        press(Remote.DOWN)
        awaitInFront("Désactivés")
        press(Remote.OK)
        awaitValue("Sous-titres", "Désactivés")
        assertEquals("the audio is left as it is", listOf("es") to emptyList<String>(), stored(profile))
        assertEquals(TrackLanguages(listOf("es"), emptyList()), told())

        press(Remote.OK)
        awaitValue("Désactivés", "En cours")
        press(Remote.DOWN)
        awaitInFront("Allemand")
        press(Remote.OK)
        awaitValue("Sous-titres", "Allemand")
        assertEquals(listOf("es") to listOf("de"), stored(profile))
        assertEquals(TrackLanguages(listOf("es"), listOf("de")), told())

        press(Remote.OK)
        awaitValue("Allemand", "En cours")
        press(Remote.UP, Remote.UP, Remote.OK)
        awaitValue("Sous-titres", "Comme l’appareil")
        assertEquals(listOf("es") to null, stored(profile))
    }

    /** They are those of its own profile alone. */
    @Test
    fun aChildChoosesItsOwnWithoutThePin() {
        graph = app.start()
        showPortal()
        val adult = inUse()
        val child = child()
        runBlocking { assertTrue(graph.useProfile(child).await()) }
        awaitCursor("Delta")
        openSettings()
        press(Remote.RIGHT, Remote.DOWN, Remote.OK)
        awaitInFront("Comme l’appareil")
        press(Remote.DOWN, Remote.OK)
        awaitNoDialog()
        awaitValue("Langue audio", "Allemand")
        assertEquals(listOf(null to null, listOf("de") to null), listOf(adult, child).map(::stored))
    }
}
