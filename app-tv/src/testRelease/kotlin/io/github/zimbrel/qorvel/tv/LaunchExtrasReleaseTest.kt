package io.github.zimbrel.qorvel.tv

import org.junit.Assert.assertEquals
import org.junit.Test

/** The exported launch activity of the release build ignores the `m3u` extra. */
class LaunchExtrasReleaseTest {

    @Test
    fun releaseBuildIgnoresTheM3uExtra() {
        var lookups = 0
        val address = LaunchExtras.initialAddress { lookups++; "http://playlist.example/list.m3u" }
        assertEquals("", address)
        assertEquals("the release build must not even read the intent extras", 0, lookups)
    }
}
