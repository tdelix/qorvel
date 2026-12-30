package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.layout.width
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.ui.LiveChannel
import io.github.zimbrel.qorvel.ui.LiveGroup
import io.github.zimbrel.qorvel.ui.UiAppTheme
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf

/** Where the programmes of a channel stand: by the width the list has, not that of the window around it. */
@OptIn(ExperimentalComposeUiApi::class)
class ProgrammesPlaceTest {
    private val channel = Channel("s", "1")

    /** The channels of the list that are on screen: each reads what it shows now. */
    private val listed = AtomicInteger()

    private val source = ChannelListSource(
        groups = { flowOf(listOf(LiveGroup("g", "Group", listOf(LiveChannel(channel, "Un"))))) },
        now = { flow { listed.incrementAndGet(); try { emit("On air"); awaitCancellation() } finally { listed.decrementAndGet() } } },
        programmes = { flowOf(emptyList()) },
    )

    private fun listedBesideProgrammes(listWidth: Int, of: Channel = channel): Int {
        val held = HeldChannelList(ChannelListState(open = "g", programmesOf = of))
        val scene = ImageComposeScene(1280, 800, density = Density(1f)) {
            UiAppTheme { ChannelListScreen(source, null, {}, { _, _ -> }, null, Modifier.width(listWidth.dp), held) }
        }
        try {
            repeat(20) { Thread.sleep(20); scene.render(it * 16_000_000L).close() }
            return listed.get()
        } finally {
            scene.close()
        }
    }

    @Test
    fun theProgrammesTakeThePlaceOfANarrowListInAWideWindow() = assertEquals(0, listedBesideProgrammes(400))

    @Test
    fun theProgrammesStandBesideAListThatIsWideItself() = assertEquals(1, listedBesideProgrammes(900))

    @Test
    fun aChannelHiddenSinceLeavesItsPlaceToTheList() = assertEquals(1, listedBesideProgrammes(400, of = Channel("s", "hidden")))
}
