package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.sync.TwinMerge
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.ask_cancel
import io.github.zimbrel.qorvel.resources.pin_ask
import io.github.zimbrel.qorvel.resources.twins_access_ask
import io.github.zimbrel.qorvel.resources.twins_done_sources
import io.github.zimbrel.qorvel.resources.twins_keep_both
import io.github.zimbrel.qorvel.resources.twins_merge
import io.github.zimbrel.qorvel.resources.twins_none
import io.github.zimbrel.qorvel.resources.twins_notice
import io.github.zimbrel.qorvel.resources.twins_notice_see
import io.github.zimbrel.qorvel.resources.twins_profiles_ask
import io.github.zimbrel.qorvel.resources.twins_sources_ask
import io.github.zimbrel.qorvel.resources.twins_sources_stops
import io.github.zimbrel.qorvel.resources.update_later
import io.github.zimbrel.qorvel.tv.vault.FakeTwins
import io.github.zimbrel.qorvel.ui.BackSteps
import io.github.zimbrel.qorvel.ui.LocalBackSteps
import io.github.zimbrel.qorvel.ui.LocalDepartures
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.providerName
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.rules.TestRule

/** What a household has twice, told of then decided of with a finger or a mouse. Fictive values only. */
@OptIn(ExperimentalComposeUiApi::class)
class TwinsPageTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val loop = SceneLoop()
    private val steps = BackSteps()
    private val departures = MutableStateFlow(0)
    private var scene: ImageComposeScene? = null
    private val hands = Hands(loop) { scene!! }
    private var closed = 0

    @AfterTest
    fun stop() {
        scene?.close()
    }

    private fun show(content: @Composable () -> Unit) {
        scene = ImageComposeScene(360, 1200, density = Density(1f), coroutineContext = loop) {
            UiAppTheme { CompositionLocalProvider(LocalBackSteps provides steps, LocalDepartures provides departures, content = content) }
        }
        hands.frames()
    }

    private fun open(twins: FakeTwins) = twins.also { show { TwinsPage(twins, pass = null, onLocked = {}) { closed++ } } }

    @Test
    fun oneProposalAtATimeAndNothingIsMergedUnasked() {
        val twins = open(FakeTwins(FakeTwins.sources(), FakeTwins.profiles()))
        hands.until(Res.string.twins_sources_ask, providerName("Panneau"), providerName("Panneau du salon"))
        assertTrue(hands.shows(Res.string.twins_sources_stops))
        assertFalse(hands.shows(Res.string.twins_profiles_ask, "Léa"))
        assertEquals(emptyList(), twins.calls)
        hands.touch(Res.string.twins_merge)
        hands.until(Res.string.twins_done_sources)
        hands.until(Res.string.twins_profiles_ask, "Léa")
        assertFalse(hands.shows(Res.string.twins_sources_stops))
        hands.touch(Res.string.twins_keep_both)
        hands.until(Res.string.twins_none)
        assertEquals(listOf("merge two into one", "keep first and second"), twins.calls)
        assertEquals(0, closed)
    }

    /** Neither is said to be the right one: Back leaves both as they are, and the page is there still. */
    @Test
    fun whichOpensIsAskedWhereTheyDiffer() {
        val twins = FakeTwins(FakeTwins.sources()).apply { ends += TwinMerge.ACCESS_TO_CHOOSE }
        open(twins)
        hands.until(Res.string.twins_merge)
        hands.touch(Res.string.twins_merge)
        hands.until(Res.string.twins_access_ask)
        assertTrue(steps.back())
        hands.until(Res.string.twins_merge)
        assertEquals(0, closed)
        twins.ends += TwinMerge.ACCESS_TO_CHOOSE
        hands.touch(Res.string.twins_merge)
        hands.until(Res.string.twins_access_ask)
        hands.touch(providerName("Panneau du salon"))
        hands.until(Res.string.twins_none)
        assertEquals("merge two into one OF_GONE", twins.calls.last())
    }

    @Test
    fun nothingIsDecidedWithoutThePinThatIsAskedFor() {
        val twins = open(FakeTwins(FakeTwins.sources(), lockedBy = "me"))
        hands.until(Res.string.twins_merge)
        for (answer in listOf(Res.string.twins_merge, Res.string.twins_keep_both)) {
            hands.touch(answer)
            hands.until(Res.string.pin_ask)
            hands.touch(Res.string.ask_cancel)
            assertFalse(hands.shows(Res.string.pin_ask))
        }
        hands.touch(Res.string.twins_merge)
        hands.until(Res.string.pin_ask)
        // Whoever comes back may be somebody else.
        departures.value++
        hands.frames()
        assertFalse(hands.shows(Res.string.pin_ask))
        assertEquals(emptyList(), twins.calls)
    }

    @Test
    fun theNoticeWaitsForAnAdultAndIsShownOnce() {
        val twins = FakeTwins(FakeTwins.sources())
        var mayBegin by mutableStateOf(false)
        var seen = 0
        show { TwinsToldOf(twins, mayBegin) { seen++ } }
        twins.toTell.value = true
        hands.frames()
        assertFalse(hands.shows(Res.string.twins_notice))
        assertEquals(0, twins.told)
        mayBegin = true
        hands.until(Res.string.twins_notice)
        assertEquals(1, twins.told)
        // What covers the screens since does not take it away unread.
        mayBegin = false
        hands.frames()
        assertTrue(hands.shows(Res.string.twins_notice))
        hands.touch(Res.string.twins_notice_see)
        assertEquals(1, seen)
        assertFalse(hands.shows(Res.string.twins_notice))
        assertEquals(1, twins.told)
    }

    @Test
    fun theNoticeLeftForLaterLeadsNowhere() {
        val twins = FakeTwins(FakeTwins.sources()).apply { toTell.value = true }
        var seen = 0
        show { TwinsToldOf(twins, mayBegin = true) { seen++ } }
        hands.until(Res.string.twins_notice)
        hands.touch(Res.string.update_later)
        assertFalse(hands.shows(Res.string.twins_notice))
        assertEquals(0, seen)
    }
}
