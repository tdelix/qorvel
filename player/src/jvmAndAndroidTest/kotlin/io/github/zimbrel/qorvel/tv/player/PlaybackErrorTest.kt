package io.github.zimbrel.qorvel.tv.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackErrorTest {

    @Test
    fun theErrorKindsAreFormatNetworkHomeNetworkLimitReachedAndDecoder() {
        assertEquals(
            setOf("FORMAT", "NETWORK", "HOME_NETWORK", "LIMIT_REACHED", "DECODER"),
            PlaybackError.entries.map { it.name }.toSet(),
        )
    }
}
