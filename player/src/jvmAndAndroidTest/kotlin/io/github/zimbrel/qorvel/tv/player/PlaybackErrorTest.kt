package io.github.zimbrel.qorvel.tv.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackErrorTest {

    @Test
    fun theErrorKindsAreFormatNetworkLimitReachedAndDecoder() {
        assertEquals(
            setOf("FORMAT", "NETWORK", "LIMIT_REACHED", "DECODER"),
            PlaybackError.entries.map { it.name }.toSet(),
        )
    }
}
