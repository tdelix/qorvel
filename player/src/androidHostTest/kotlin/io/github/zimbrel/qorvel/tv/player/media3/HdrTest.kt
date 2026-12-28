package io.github.zimbrel.qorvel.tv.player.media3

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A high dynamic range is read from the transfer of the picture, never from a name. */
@OptIn(UnstableApi::class)
class HdrTest {

    private fun transfer(value: Int) = ColorInfo.Builder().setColorTransfer(value).build()

    @Test
    fun pqAndHlgAreOfAHighDynamicRange() {
        assertTrue(transfer(C.COLOR_TRANSFER_ST2084).isHdr())
        assertTrue(transfer(C.COLOR_TRANSFER_HLG).isHdr())
    }

    @Test
    fun anyOtherTransferOrNoneIsNot() {
        assertFalse(transfer(C.COLOR_TRANSFER_SDR).isHdr())
        assertFalse(transfer(C.COLOR_TRANSFER_GAMMA_2_2).isHdr())
        assertFalse(ColorInfo.Builder().build().isHdr())
        assertFalse(null.isHdr())
    }
}
