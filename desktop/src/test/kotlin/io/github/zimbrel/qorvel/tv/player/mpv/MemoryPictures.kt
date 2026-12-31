package io.github.zimbrel.qorvel.tv.player.mpv

import com.sun.jna.Memory
import com.sun.jna.Pointer
import io.github.zimbrel.qorvel.tv.player.PictureOutput
import io.github.zimbrel.qorvel.tv.player.PictureWriter

/** [color] as an engine writes it in memory: red first, and in the fourth byte whatever was there, here nothing. */
internal fun written(color: Int): Int = (color and 0xFF shl 16) or (color and 0xFF00) or (color shr 16 and 0xFF)

/** Keeps the last picture an engine drew: its size, and the colour of its middle. */
internal class MemoryPictures : PictureOutput {
    @Volatile var drawn = 0
        private set
    @Volatile var size: Pair<Int, Int>? = null
        private set
    @Volatile var middle = 0
        private set

    override fun draw(width: Int, height: Int, writer: PictureWriter) {
        val rowBytes = (width * 4 + 63) / 64 * 64
        Memory(rowBytes * height + 64L).use { memory ->
            val aligned = memory.align(64)
            if (!writer.write(Pointer.nativeValue(aligned), rowBytes)) return
            middle = written(aligned.getInt(height / 2L * rowBytes + width / 2 * 4L))
            size = width to height
            drawn++
        }
    }
}
