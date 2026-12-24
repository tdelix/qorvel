package io.github.zimbrel.qorvel.tv.channels

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectivePlaylist
import io.github.zimbrel.qorvel.tv.live.SAMPLE_TIME
import io.github.zimbrel.qorvel.tv.logo.FakeLogoLoader
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlin.time.Clock
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The remote goes down the column of the groups: what a name takes is measured once, as its line shows, and not again as the remote comes to it or as it is laid out. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MeasureOnceTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val source = ChannelListSource(
        onAir = { _, _ -> flowOf(OnAir.NOTHING) },
        programmes = { _, _ -> flowOf(emptyList()) },
        logoUrl = { null },
        logos = { FakeLogoLoader() },
        clock = object : Clock { override fun now() = SAMPLE_TIME },
        renderLevel = flowOf(RenderLevel.STANDARD),
        organizer = NOTHING_CHANGES,
    )

    private val samples = List(9) { ListedSample(it + 1, "Channel ${it + 1}", if (it < 5) "FR" else "BE", null) }

    /** What is measured when the remote comes to each of [names], one after the other, and again with nothing moving. */
    private fun descent(names: List<String>): List<Int> {
        val playlists = names.map { EffectivePlaylist(it, it, emptyList()) }
        var measured = 0
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            InterfaceLanguage("fr") {
                CompositionLocalProvider(LocalMeasured provides { measured++ }) {
                    QorvelTheme {
                        Box {
                            ChannelListScreen(
                                listsOf(samples, playlists = playlists), ChannelListState(ChannelRanking.COUNTRY, ChannelListFocus.GROUPS, Channel("s", "1"), playlists.first().key), source,
                                onPlay = { _, _ -> }, onClose = {}, inset = LIST_INSET, hasRemote = true,
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        val steps = mutableListOf(measured)
        for (playlist in playlists.drop(1)) {
            val before = measured
            compose.onNodeWithTag(CHANNEL_LIST_TAG).performKeyInput { pressKey(Key.DirectionDown) }
            compose.waitForIdle()
            // Its name may have room to be cut in its text: the start of it is enough.
            compose.onNode(hasTestTag(LIST_CURSOR_TAG) and hasText(playlist.name.take(NAMED), substring = true)).assertExists()
            steps += measured - before
        }
        val before = measured
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        assertEquals("nothing moves, nothing is measured", before, measured)
        return steps
    }

    @Test
    fun aShortNameIsMeasuredOncePerLineTheRemoteComesTo() {
        val steps = descent(listOf("Sport", "Cinéma", "Séries", "Enfants", "Musique", "Cuisine"))
        // Of each line its channels and itself: nothing else, and not twice.
        assertTrue("$steps", steps.first() <= 2 * (6 + OTHERS) && steps.drop(1).all { it == 0 })
    }

    /** Past the end of the screen, one line comes at each move. */
    @Test
    fun aLineThatComesOnTheScreenIsMeasuredAlone() {
        val steps = descent(List(30) { "Groupe $it" })
        assertTrue("$steps", steps.drop(1).all { it <= 2 } && steps.drop(1).any { it > 0 })
    }

    @Test
    fun aLongNameIsMeasuredOncePerLineTheRemoteComesTo() {
        val names = List(6) { "Le sport du dimanche soir en famille, avec les enfants $it" }
        val steps = descent(names)
        // Of each its channels, itself, the longest of its words and its lines, each once.
        assertTrue("$steps", steps.first() <= (4 + names[0].split(' ').size) * 6 + 2 * OTHERS && steps.drop(1).all { it == 0 })
    }

    private companion object {
        /** The countries of the channels, and the favourites. */
        const val OTHERS = 3
        const val NAMED = 20
    }
}
