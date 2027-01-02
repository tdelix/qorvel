package io.github.zimbrel.qorvel.ui.live

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.live_error_limit
import io.github.zimbrel.qorvel.resources.live_error_refused
import io.github.zimbrel.qorvel.resources.live_error_replay
import io.github.zimbrel.qorvel.resources.live_error_status
import io.github.zimbrel.qorvel.tv.live.LiveFailure
import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.live.LiveReplay
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.comes
import io.github.zimbrel.qorvel.ui.vault.Hands
import java.io.IOException
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.rules.TestRule

/** Why a channel does not play, as a phone or a PC says it over the picture. */
@OptIn(ExperimentalComposeUiApi::class)
class LiveFailureSaidTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val session = LiveSession(scope, FakePlaybackEngine<Any>(), MutableStateFlow(listOf("Deux")), "Deux") { PlaybackItem(ADDRESS) }
    private val loop = SceneLoop()
    private var scene: ImageComposeScene? = null
    private val hands = Hands(loop) { scene!! }

    @AfterTest
    fun stop() {
        scene?.close()
        session.close()
        scope.cancel()
    }

    private fun fails(error: PlaybackError, status: Int?, isSmall: Boolean = false) = fails(LiveFailure.Stream(error, httpStatus = status), isSmall)

    private fun fails(failure: LiveFailure, isSmall: Boolean = false) {
        scene = ImageComposeScene(360, 400, density = Density(1f), coroutineContext = loop) {
            UiAppTheme { Notice(LivePlayback.Failed(failure, retrying = false), session, offersChoices = !isSmall) }
        }
        hands.frames()
    }

    @Test
    fun whatTheProviderAnsweredIsSaid() {
        fails(PlaybackError.NETWORK, 403)
        hands.until(Res.string.live_error_refused)
        hands.until(Res.string.live_error_status, 403)
    }

    /** What could not be opened may have it in its own words. */
    @Test
    fun nothingOfTheAccountIsSaid() {
        for (failure in listOf(IllegalStateException(ADDRESS), IOException("unexpected end of $ADDRESS"), IllegalArgumentException("not one", IOException(ADDRESS)))) {
            assertTrue("fictive" in failure.stackTraceToString(), "it is there to be said")
            fails(LiveFailure.Address(failure))
            hands.run { assertTrue(comes({ frames(1) }) { nodes().any { it.says().length > 20 } }, "it says why") }
            assertFalse(hands.shows("fictive"))
            assertFalse(hands.shows("stream.invalid"))
            scene?.close()
            scene = null
        }
    }

    @Test
    fun oneConnectionTooManyIsSaidAsSuch() {
        fails(PlaybackError.LIMIT_REACHED, 458)
        hands.until(Res.string.live_error_limit)
    }

    /** Its text is the one of the replays: the live of the same channel may well play. */
    @Test
    fun aProgrammeOfThePastSaysThatItIsThatWhichDoesNotPlay() {
        session.tuneReplay("Deux", LiveReplay(ReplaySlot(Instant.fromEpochMilliseconds(0), Instant.fromEpochMilliseconds(3_600_000)), "Film"))
        fails(PlaybackError.NETWORK, 404)
        hands.until(Res.string.live_error_replay)
        assertFalse(hands.shows(Res.string.live_error_refused))
    }

    /** The small window has room for the reason alone. */
    @Test
    fun theStatusIsLeftOutWhereThereIsNothingToChoose() {
        fails(PlaybackError.NETWORK, 403, isSmall = true)
        hands.until(Res.string.live_error_refused)
        assertFalse(hands.shows(Res.string.live_error_status, 403))
    }

    private companion object {
        const val ADDRESS = "http://stream.invalid/fictive-user/fictive-pass/1"
    }
}
