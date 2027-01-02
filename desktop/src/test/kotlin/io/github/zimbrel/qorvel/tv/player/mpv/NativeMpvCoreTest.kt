package io.github.zimbrel.qorvel.tv.player.mpv

import com.sun.jna.NativeLibrary
import io.github.zimbrel.qorvel.tv.player.LocalStreamServer
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.Assume
import org.junit.BeforeClass

/** libmpv itself, without a window nor a sound: skipped where there is none. It proves the bindings, the pictures drawn in memory and the end. */
class NativeMpvCoreTest {
    private val server = LocalStreamServer()
    private val events = CopyOnWriteArrayList<MpvEvent>()

    @AfterTest
    fun stop() = server.close()

    private fun open() = NativeMpvCore(MpvLibrary.find(), MpvPlaybackEngine.OPTIONS + ("ao" to "null"), MpvPlaybackEngine.OBSERVED) { events.add(it) }

    private fun awaitUntil(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + 15_000_000_000
        while (!condition()) {
            if (System.nanoTime() > end) throw AssertionError("not reached: $what, $events")
            Thread.sleep(5)
        }
    }

    @Test
    fun aStreamIsDrawnInMemoryInItsColour() {
        val pictures = MemoryPictures()
        val core = open()
        try {
            core.setOutput(pictures)
            val entry = assertNotNull(core.open(server.playable.url))
            awaitUntil("ten pictures") { pictures.drawn > 10 }
            assertTrue(MpvEvent.Started(entry) in events && MpvEvent.Loaded in events && MpvEvent.Playing in events, "$events")
            assertEquals(64 to 64, pictures.size)
            val (red, green, blue) = listOf(16, 8, 0).map { pictures.middle shr it and 0xFF }
            assertTrue(red > 180 && green < 70 && blue < 70, "red is $red $green $blue")
        } finally {
            core.release()
        }
    }

    @Test
    fun aListOfSegmentsIsDrawnToo() {
        val pictures = MemoryPictures()
        val core = open()
        try {
            core.setOutput(pictures)
            core.open(server.otherPlayable.url)
            awaitUntil("ten pictures") { pictures.drawn > 10 }
        } finally {
            core.release()
        }
    }

    @Test
    fun theSoundCutBeforeAStreamIsForAllThatFollow() {
        val core = open()
        try {
            assertTrue(core.set("mute", "yes"))
            repeat(2) { time ->
                core.open(server.playable.url)
                awaitUntil("it plays") { events.count { it == MpvEvent.Playing } > time }
                assertEquals("yes", core.get("mute"))
            }
            assertTrue(core.set("mute", "no"))
            assertEquals("no", core.get("mute"))
        } finally {
            core.release()
        }
    }

    /** What it says names the addresses it opens. */
    @Test
    fun ffmpegSaysNothingWhenNoPlayerHearsIt() {
        val level = NativeLibrary.getInstance("libmpv.so.2").getFunction("av_log_get_level")
        List(2) { open() }.forEach(NativeMpvCore::release)
        assertEquals(MpvLibrary.NOTHING, level.invokeInt(emptyArray()))
    }

    /** Java takes the locale of the user, which mpv refuses to start under when it writes numbers with a comma. */
    @Test
    fun itStartsWhateverTheLocale() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.FRANCE)
            open().release()
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test
    fun nothingOfItRunsOnceReleased() {
        fun threads() = Thread.getAllStackTraces().keys.count { it.name.startsWith("mpv-") }
        val before = threads()
        repeat(20) {
            val core = open()
            core.setOutput(MemoryPictures())
            core.open(server.playable.url)
            // At every moment of its opening.
            Thread.sleep(it * 10L)
            core.release()
        }
        awaitUntil("no thread left") { threads() <= before }
    }

    companion object {
        @BeforeClass
        @JvmStatic
        fun needsLibmpv() = Assume.assumeTrue("no libmpv here", runCatching { MpvLibrary.find() }.isSuccess)
    }
}
