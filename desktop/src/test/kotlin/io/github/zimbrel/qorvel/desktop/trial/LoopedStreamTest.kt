package io.github.zimbrel.qorvel.desktop.trial

import io.github.zimbrel.qorvel.desktop.trial.LoopedStream.Companion.hasPayload
import io.github.zimbrel.qorvel.desktop.trial.LoopedStream.Companion.pid
import io.github.zimbrel.qorvel.desktop.trial.LoopedStream.Companion.stampAt
import io.github.zimbrel.qorvel.teststreams.TestStreams
import java.net.URI
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import mockwebserver3.MockWebServer

class LoopedStreamTest {
    private val ticks = TestStreams.TS_SECONDS * 90_000L
    private val bytes = MockWebServer().use { server ->
        server.dispatcher = TestStreams.dispatcher()
        server.start()
        URI("http://127.0.0.1:${server.port}${TestStreams.ts.first().path}").toURL().readBytes()
    }
    private val stream = LoopedStream(bytes, ticks)

    @Test
    fun theFirstLoopIsTheStreamItself() = assertContentEquals(bytes, stream.loop(0))

    /** A player counts a packet lost where a counter jumps. */
    @Test
    fun theCountersGoOnFromALoopToTheNext() {
        val whole = stream.loop(0) + stream.loop(1) + stream.loop(2)
        val last = HashMap<Int, Int>()
        for (at in whole.indices step LoopedStream.PACKET) {
            if (!whole.hasPayload(at)) continue
            val counter = whole[at + 3].toInt() and 0xF
            last.put(whole.pid(at), counter)?.let { assertEquals((it + 1) % 16, counter, "packet ${at / LoopedStream.PACKET}") }
        }
        assertTrue(last.size > 3, "PIDs $last")
    }

    @Test
    fun theStampsAndTheClockAreLaterByWholeLoops() {
        for (number in listOf(1, 7)) {
            val before = stamps(bytes)
            assertTrue(before.isNotEmpty())
            assertEquals(before.map { it + number * ticks }, stamps(stream.loop(number)))
            val clock = clocks(bytes)
            assertTrue(clock.isNotEmpty())
            assertEquals(clock.map { it + number * ticks }, clocks(stream.loop(number)))
        }
    }

    /** 33 bits: 26 hours and a half. */
    @Test
    fun theClockStartsAgainWhereItOverflows() {
        val wrap = 1L shl 33
        val number = (wrap / ticks).toInt()
        assertEquals(stamps(bytes).map { (it + number * ticks) % wrap }, stamps(stream.loop(number)))
        assertEquals(clocks(bytes).map { (it + number * ticks) % wrap }, clocks(stream.loop(number)))
    }

    @Test
    fun whatIsNotATransportStreamIsRefused() {
        assertFailsWith<IllegalArgumentException> { LoopedStream(ByteArray(0), 1) }
        assertFailsWith<IllegalArgumentException> { LoopedStream(ByteArray(188), 1) }
        assertFailsWith<IllegalArgumentException> { LoopedStream(bytes.copyOf(200), 1) }
    }

    /** The first stamp of each packet of sound or picture that starts one. */
    private fun stamps(packets: ByteArray): List<Long> = packets.indices.step(LoopedStream.PACKET).mapNotNull { at ->
        val pes = at + 4 + if (packets[at + 3].toInt() and 0x20 != 0) 1 + (packets[at + 4].toInt() and 0xFF) else 0
        val starts = packets[at + 1].toInt() and 0x40 != 0 && packets.hasPayload(at)
        if (starts && packets.copyOfRange(pes, pes + 3).contentEquals(byteArrayOf(0, 0, 1))) packets.stampAt(pes + 9) else null
    }

    private fun clocks(packets: ByteArray): List<Long> = packets.indices.step(LoopedStream.PACKET).mapNotNull { at ->
        val hasClock = packets[at + 3].toInt() and 0x20 != 0 && packets[at + 4].toInt() != 0 && packets[at + 5].toInt() and 0x10 != 0
        if (!hasClock) return@mapNotNull null
        (0 until 5).fold(0L) { value, index -> value shl 8 or (packets[at + 6 + index].toLong() and 0xFF) } shr 7
    }
}
