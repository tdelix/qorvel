package io.github.zimbrel.qorvel.tv.player.media3

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException

/** Where a stream that breaks off ends, and where its failure is told, over a source that gives [Lost.gives] bytes. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class PlayedOutDataSourceTest {
    private val failure = IOException("lost")

    private inner class Lost(private val length: Long, private var gives: Int) : DataSource {
        override fun open(dataSpec: DataSpec) = length
        override fun read(buffer: ByteArray, offset: Int, length: Int) = if (gives > 0) length.also { gives -= it } else throw failure
        override fun addTransferListener(transferListener: TransferListener) = Unit
        override fun getUri(): Uri? = null
        override fun close() = Unit
    }

    /** Opened on a stream of [length], [gives] bytes read of it when there are. */
    private fun opened(breakOff: BreakOff, length: Long = C.LENGTH_UNSET.toLong(), gives: Int = 4) =
        PlayedOutDataSource(Lost(length, gives), breakOff).apply {
            open(DataSpec(Uri.parse("http://stream.invalid/a.ts")))
            if (gives > 0) assertEquals(gives, read(ByteArray(gives), 0, gives))
        }

    private fun breakOff(isRecording: Boolean = false, isOneStream: Boolean = true) = BreakOff(isRecording).also { it.isOneStream = isOneStream }

    @Test
    fun aStreamThatBreaksOffEndsThere() {
        val cases = listOf(breakOff() to C.LENGTH_UNSET.toLong(), breakOff() to 8L, breakOff(isRecording = true) to C.LENGTH_UNSET.toLong())
        for ((breakOff, length) in cases) {
            val source = opened(breakOff, length)
            repeat(2) { assertEquals(C.RESULT_END_OF_INPUT, source.read(ByteArray(4), 0, 4)) }
            assertSame(failure, breakOff.cause)
        }
    }

    /** Asked again: nothing came yet, the file of a playlist, or a recording whose missing bytes can be asked for. */
    @Test
    fun whatIsAskedAgainFails() {
        val nothingCame = breakOff()
        val segment = breakOff(isOneStream = false)
        val recording = breakOff(isRecording = true)
        for ((breakOff, source) in listOf(nothingCame to opened(nothingCame, gives = 0), segment to opened(segment), recording to opened(recording, length = 8))) {
            assertSame(failure, assertThrows(IOException::class.java) { source.read(ByteArray(4), 0, 4) })
            assertNull(breakOff.cause)
        }
    }
}
