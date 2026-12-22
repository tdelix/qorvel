package io.github.zimbrel.qorvel.tv.player.media3

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.test.utils.robolectric.RobolectricUtil
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.tv.player.LocalStreamServer
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Which audio track Media3 plays for the languages the engine is given: a TS stream with both languages in it, neither marked,
 * and an HLS one with a rendition of each, the French marked as the default.
 */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class Media3LanguagesTest {
    private val streams = LocalStreamServer()
    private val okHttp = OkHttpClient()
    private val realPace = RealPacePlayers()
    private lateinit var player: ExoPlayer

    private val engine = Media3PlaybackEngine(
        context = ApplicationProvider.getApplicationContext(),
        okHttp = okHttp,
        defaultUserAgent = "QorveL-test/0",
        playerFactory = { context -> realPace.create(context).also { player = it } },
    )

    @After
    fun tearDown() {
        engine.release()
        realPace.close()
        streams.close()
        okHttp.dispatcher.executorService.shutdown()
        okHttp.connectionPool.evictAll()
    }

    /** The language of the track that plays. */
    private fun heardOn(item: PlaybackItem): String? {
        engine.prepare(item)
        engine.play()
        RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { engine.state.value == PlaybackState.Playing }
        return heard()
    }

    private fun heard(): String? {
        val group = player.currentTracks.groups.singleOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected } ?: return null
        return group.getTrackFormat((0 until group.length).single(group::isTrackSelected)).language
    }

    private fun assertHeard(language: String, vararg wanted: String) {
        engine.setPreferredLanguages(audio = wanted.toList(), subtitles = null)
        assertEquals("TS, wanted ${wanted.toList()}", language, heardOn(streams.playable))
        assertEquals("HLS, wanted ${wanted.toList()}", language, heardOn(streams.otherPlayable))
    }

    /** The language of the device would choose the other one. */
    @Test
    @Config(qualifiers = "fr")
    fun theFirstWantedLanguageTheStreamHasIsHeard() {
        assertHeard("en", "en")
        assertHeard("en", "de", "en", "fr")
    }

    @Test
    @Config(qualifiers = "en")
    fun aRegionIsNoObstacle() = assertHeard("fr", "fr-BE")

    @Test
    @Config(qualifiers = "de")
    fun withoutAWantedLanguageTheStreamKeepsItsOwnChoice() {
        assertHeard("fr", "nl", "es")
        assertHeard("fr")
    }

    /** Marked by the stream, its default goes before the language of the device. */
    @Test
    @Config(qualifiers = "en")
    fun theDefaultOfTheStreamGoesBeforeTheLanguageOfTheDevice() {
        engine.setPreferredLanguages(audio = listOf("nl"), subtitles = null)
        assertEquals("fr", heardOn(streams.otherPlayable))
    }

    /** Without another stream asked for, and back. */
    @Test
    @Config(qualifiers = "en")
    fun anotherLanguageIsHeardOnWhatPlaysAlready() = listOf(streams.playable, streams.otherPlayable).forEach { item ->
        engine.setPreferredLanguages(audio = listOf("fr"), subtitles = null)
        assertEquals("fr", heardOn(item))
        listOf("en", "fr").forEach { wanted ->
            engine.setPreferredLanguages(audio = listOf(wanted), subtitles = null)
            RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { heard() == wanted }
        }
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }
}
