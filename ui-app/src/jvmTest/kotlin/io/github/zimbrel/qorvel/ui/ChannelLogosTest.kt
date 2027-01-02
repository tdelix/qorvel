package io.github.zimbrel.qorvel.ui

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.logo.Logo
import io.github.zimbrel.qorvel.tv.logo.LogoLoader
import io.github.zimbrel.qorvel.ui.live.ChannelListScreen
import io.github.zimbrel.qorvel.ui.live.ChannelListSource
import io.github.zimbrel.qorvel.ui.live.ChannelListState
import io.github.zimbrel.qorvel.ui.live.noProgrammes
import io.github.zimbrel.qorvel.ui.live.HeldChannelList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import org.junit.Rule
import org.junit.rules.TestRule

/** What the logos of the screens ask for, over several hundred channels: fictive values only. */
@OptIn(ExperimentalComposeUiApi::class)
class ChannelLogosTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    /** The channels whose address was read, then the logos the network would have been asked for, in order. */
    private val read = mutableListOf<String>()
    private val asked = mutableListOf<String>()
    private val loader = object : LogoLoader {
        override fun cached(logo: Logo, px: Int): ImageBitmap? = null

        override suspend fun load(logo: Logo, px: Int, beforeAsking: suspend () -> Unit): ImageBitmap {
            beforeAsking()
            asked += logo.address.substringAfterLast('/')
            return ImageBitmap(px, px)
        }
    }

    private val changes = MutableStateFlow(0)
    private var given = ""
    private val logos = ChannelLogos({ channel -> read += channel.key; "http://logos.invalid/${channel.key}$given".takeIf { channel.key != "none" } }, { loader }, changes)

    private val loop = SceneLoop()
    private val scope = CoroutineScope(SupervisorJob() + loop)
    private var nanos = 0L
    private var scene: ImageComposeScene? = null

    @AfterTest
    fun stop() {
        scope.cancel()
        scene?.close()
    }

    /** Goes on for [millis], a frame at a time. */
    private fun pass(millis: Long) {
        val until = System.nanoTime() + millis * 1_000_000
        while (System.nanoTime() < until) {
            Thread.sleep(8)
            loop.run()
            nanos += 16_000_000
            scene!!.render(nanos).close()
            loop.run()
        }
    }

    private val held = HeldChannelList(ChannelListState(open = "g"))

    private fun showList() {
        val source = ChannelListSource(
            groups = { flowOf(listOf(LiveGroup("g", "Group", (0 until 400).map { LiveChannel(Channel("s", "$it"), "Name $it", it) }))) },
            now = { flowOf(null) }, programmes = noProgrammes,
        )
        scene = ImageComposeScene(360, 740, density = Density(1f), coroutineContext = loop) {
            CompositionLocalProvider(LocalChannelLogos provides logos) { UiAppTheme { ChannelListScreen(source, null, {}, { _, _ -> }, null, held = held) } }
        }
        pass(2_000)
    }

    @Test
    fun theLinesOnTheScreenAloneAskForTheirLogoOnceEach() {
        showList()
        assertTrue(asked.size in 5..20, "$asked")
        assertEquals((0 until asked.size).map { "$it" }, asked.sortedBy { it.toInt() })
        assertEquals(asked.toSet(), read.toSet())
        assertEquals(read.distinct(), read)
    }

    /** The names of the list say nothing of it. */
    @Test
    fun anotherLogoIsReadAsItIsGivenWithoutTheListBeingAnother() {
        showList()
        val shown = asked.size
        given = "-given"
        changes.value++
        pass(1_500)
        assertEquals(asked.take(shown).map { "$it-given" }.toSet(), asked.drop(shown).toSet())
    }

    @Test
    fun nothingIsReadNorAskedForTheLinesThatPassUnderTheFinger() {
        showList()
        read.clear()
        asked.clear()
        var isOver = false
        scope.launch {
            held.scroll.scroll {
                repeat(40) {
                    scrollBy(300f)
                    delay(20)
                }
            }
            isOver = true
        }
        var passed = 0
        while (!isOver) {
            pass(16)
            if (!isOver) assertEquals(emptyList(), read + asked, "while it runs")
            passed++
        }
        assertTrue(passed > 10, "it ran for a while")
        pass(1_000)
        // After the line of the rankings and the group.
        val first = held.scroll.firstVisibleItemIndex - 2
        assertTrue(first > 100, "far in the list: $first")
        assertTrue(asked.isNotEmpty() && asked.size <= 20, "$asked")
        assertTrue(asked.all { it.toInt() >= first - 2 }, "the last lines alone, from $first: $asked")
        assertEquals(asked.toSet(), read.toSet())
    }

    private var playing by mutableStateOf(Channel("s", "a"))
    private var standsForTheName = false

    private fun showPlaying() {
        scene = ImageComposeScene(360, 100, density = Density(1f), coroutineContext = loop) {
            CompositionLocalProvider(LocalChannelLogos provides logos) { standsForTheName = playingLogo(playing, playing.key) }
        }
    }

    @Test
    fun theChannelsGoneThroughAskForNoLogo() {
        showPlaying()
        listOf("a", "b", "c", "d").forEach {
            playing = Channel("s", it)
            pass(100)
            assertFalse(standsForTheName, "$it: its name shows")
        }
        assertEquals(emptyList(), asked)
        pass(1_000)
        assertEquals(listOf("d"), asked)
        assertTrue(standsForTheName)

        playing = Channel("s", "none")
        pass(1_000)
        assertFalse(standsForTheName, "one without a logo has its name")
        assertEquals(listOf("d"), asked)
    }

    /** What is seen of a logo of 100 pixels: [seen] of them, the others clear, the first [accent] of them in another colour. */
    private fun logo(color: Long, seen: Int = 40, accent: Int = 0, accentColor: Long = 0xFFFFFFFF) =
        IntArray(100) { if (it < accent) accentColor.toInt() else if (it < seen) color.toInt() else 0 }

    @Test
    fun aLightTileIsUnderADarkLogoWithoutAGroundAndNoOther() {
        assertTrue(isDarkWithoutGround(logo(0xFF101014)), "dark")
        assertTrue(isDarkWithoutGround(logo(0xFF000080)), "a dark blue")
        assertTrue(isDarkWithoutGround(logo(0xFF101014, accent = 10, accentColor = 0xFFE02020)), "dark, with a sign in red")
        assertFalse(isDarkWithoutGround(logo(0xFFFFFFFF)), "white, which the tile would hide")
        assertFalse(isDarkWithoutGround(logo(0xFFD7263D)), "red")
        assertFalse(isDarkWithoutGround(logo(0xFF101014, seen = 100)), "on a ground of its own")
        assertFalse(isDarkWithoutGround(logo(0xFF101014, accent = 15)), "half white")
        assertFalse(isDarkWithoutGround(IntArray(100)), "nothing to see")
    }

    /** One that comes back on the screen is not looked at again, and is there at once. */
    @Test
    fun whatALogoNeedsIsFoundOnce() {
        val logo = checkNotNull(Logo.of("http://logos.invalid/a"))
        assertEquals(null, logos.isDark(logo))
        showPlaying()
        pass(1_000)
        assertTrue(standsForTheName)
        assertEquals(false, logos.isDark(logo))
    }
}
