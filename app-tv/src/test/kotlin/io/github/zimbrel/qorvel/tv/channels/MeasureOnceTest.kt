package io.github.zimbrel.qorvel.tv.channels

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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

/** The remote goes down the column of the groups: what a name takes is measured once for the line it comes to, not again for its layout. */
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
        var group by mutableStateOf(playlists.first().key)
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            InterfaceLanguage("fr") {
                CompositionLocalProvider(LocalMeasured provides { measured++ }) {
                    QorvelTheme {
                        Box {
                            ChannelListScreen(
                                listsOf(samples, playlists = playlists), ChannelListState(ChannelRanking.COUNTRY, ChannelListFocus.GROUPS, Channel("s", "1"), group), source,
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
            compose.runOnIdle { group = playlist.key }
            compose.waitForIdle()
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
        // Its channels and itself: nothing else, and not twice.
        assertTrue("$steps", steps.all { it <= 2 })
    }

    @Test
    fun aLongNameIsMeasuredOncePerLineTheRemoteComesTo() {
        val names = List(6) { "Le sport du dimanche soir en famille, avec les enfants $it" }
        val steps = descent(names)
        // Its channels, itself, the longest of its words and its lines, each once.
        assertTrue("$steps", steps.all { it <= 4 + names[0].split(' ').size })
    }
}
