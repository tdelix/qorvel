package io.github.zimbrel.qorvel.ui.live

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.player.TrackKind
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.keys.KeyAim
import io.github.zimbrel.qorvel.ui.keys.LocalKeyAim
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.rules.TestRule

/** What is chosen in a panel by the keys alone: they are on what is in use as it opens, and the arrows go from line to line. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class ChoiceKeysTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val loop = SceneLoop()

    private fun byKeys(keys: List<Key>, panel: @Composable () -> Unit) {
        val aim = KeyAim().also { it.isOn = true }
        val scene = ImageComposeScene(480, 640, density = Density(1f), coroutineContext = loop) { UiAppTheme { CompositionLocalProvider(LocalKeyAim provides aim, content = panel) } }
        try {
            var nanos = 0L
            fun settle() = repeat(10) { Thread.sleep(10); loop.run(); nanos += 16_000_000; scene.render(nanos).close(); loop.run() }
            settle()
            keys.forEach { key ->
                for (type in listOf(KeyEventType.KeyDown, KeyEventType.KeyUp)) scene.sendKeyEvent(KeyEvent(key, type))
                settle()
            }
        } finally {
            scene.close()
        }
    }

    @Test
    fun theQualities() {
        val chosen = mutableListOf<String>()
        byKeys(listOf(Key.Enter, Key.DirectionUp, Key.Enter)) { QualitiesPanel(listOf("4K", "HD", "SD").map { LiveQuality(it, it) }, "HD") { chosen += it } }
        assertEquals(listOf("HD", "4K"), chosen)
    }

    /** The one that plays may have left the line. */
    @Test
    fun theFirstQualityWhereNoneIsInUse() {
        val chosen = mutableListOf<String>()
        byKeys(listOf(Key.Enter, Key.DirectionDown, Key.Enter)) { QualitiesPanel(listOf("4K", "HD").map { LiveQuality(it, it) }, "SD") { chosen += it } }
        assertEquals(listOf("4K", "HD"), chosen)
    }

    @Test
    fun theTracksFromTheSoundsToTheSubtitles() {
        val sounds = listOf("fr", "nl").map { PlaybackTrack("audio:$it", TrackKind.AUDIO, it, null) }
        val subtitles = PlaybackTrack("subtitle:fr", TrackKind.SUBTITLE, "fr", null)
        val chosen = mutableListOf<Pair<TrackKind, PlaybackTrack?>>()
        byKeys(listOf(Key.Enter, Key.DirectionDown, Key.Enter, Key.DirectionDown, Key.Enter)) {
            TracksPanel(OfferedTracks(sounds + subtitles), mapOf(TrackKind.AUDIO to sounds[1])) { kind, track -> chosen += kind to track }
        }
        assertEquals(listOf(TrackKind.AUDIO to sounds[1], TrackKind.SUBTITLE to null, TrackKind.SUBTITLE to subtitles), chosen)
    }

    @Test
    fun theSubtitlesAlone() {
        val subtitles = PlaybackTrack("subtitle:fr", TrackKind.SUBTITLE, "fr", null)
        val chosen = mutableListOf<PlaybackTrack?>()
        byKeys(listOf(Key.Enter, Key.DirectionUp, Key.Enter)) { TracksPanel(OfferedTracks(listOf(subtitles)), mapOf(TrackKind.SUBTITLE to subtitles)) { _, track -> chosen += track } }
        assertEquals(listOf(subtitles, null), chosen)
    }

    @Test
    fun theEngines() {
        val chosen = mutableListOf<EngineChoice>()
        byKeys(listOf(Key.Enter, Key.DirectionDown, Key.Enter)) { EnginePanel("Channel", EngineChoice.MEDIA3) { chosen += it } }
        assertEquals(listOf(EngineChoice.MEDIA3, EngineChoice.LIBVLC), chosen)
    }
}
