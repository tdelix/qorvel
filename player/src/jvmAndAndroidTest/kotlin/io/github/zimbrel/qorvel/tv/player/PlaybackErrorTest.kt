package io.github.zimbrel.qorvel.tv.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackErrorTest {

    @Test
    fun theErrorKindsAreFormatNetworkLimitReachedDecoderAndStuck() {
        assertEquals(
            setOf("FORMAT", "NETWORK", "LIMIT_REACHED", "DECODER", "STUCK"),
            PlaybackError.entries.map { it.name }.toSet(),
        )
    }
}
