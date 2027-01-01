package io.github.zimbrel.qorvel.tv.live

import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.VideoSize
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** The moments of a zap, as the bench times them, over a fake engine. */
@OptIn(ExperimentalCoroutinesApi::class)
class LivePlayerZapMarksTest {

    private val engine = FakePlaybackEngine<Any>().apply { loading = true }
    private val wanted = MutableStateFlow(openLive("a"))

    /** Each mark, with how many streams the engine was given until then. */
    private val marked = mutableListOf<Pair<String, Int>>()
    private val marks = object : ZapMarks {
        override fun asked() = mark("asked")
        override fun firstImage() = mark("first image")
        override fun playing() = mark("playing")
        private fun mark(name: String) {
            marked += name to engine.preparations
        }
    }
    private val player = LivePlayer(engine, wanted, marks = marks) { key -> PlaybackItem("http://stream.invalid/$key") }

    private fun test(body: suspend TestScope.() -> Unit) = runTest {
        backgroundScope.launch { player.run() }
        runCurrent()
        body()
    }

    private fun TestScope.shows(width: Int = 64) {
        engine.offerVideoSize(VideoSize(width, 64))
        runCurrent()
    }

    private fun TestScope.plays() {
        engine.loading = false
        engine.play()
        runCurrent()
    }

    @Test
    fun aChannelIsMarkedBeforeAnythingIsDoneForItThenAtItsFirstPicture() = test {
        assertEquals(listOf("asked" to 0), marked)
        shows()
        plays()
        assertEquals(listOf("asked" to 0, "first image" to 1, "playing" to 1), marked)

        engine.loading = true
        wanted.value = openLive("b")
        runCurrent()
        shows()
        assertEquals(listOf("asked" to 1, "first image" to 2), marked.drop(3))
    }

    @Test
    fun aPictureOfAnotherSizeInTheSameStreamIsNotAFirstOne() = test {
        shows()
        shows(width = 128)
        assertEquals(1, marked.count { it.first == "first image" })
    }

    @Test
    fun aStreamThatFailsWithoutAPictureHasNoFirstOne() = test {
        engine.fail(PlaybackError.FORMAT)
        runCurrent()
        wanted.value = openLive("b")
        runCurrent()
        assertEquals(listOf("asked" to 0, "asked" to 1), marked)
    }

    /** What tells the bench that a channel started on too little. */
    @Test
    fun aStreamThatRanOutIsMarkedAsItPlaysAgain() = test {
        plays()
        engine.buffer()
        runCurrent()
        plays()
        assertEquals(2, marked.count { it.first == "playing" })
    }
}
