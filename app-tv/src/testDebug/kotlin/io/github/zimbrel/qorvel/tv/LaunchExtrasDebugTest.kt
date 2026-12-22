package io.github.zimbrel.qorvel.tv

import org.junit.Assert.assertEquals
import org.junit.Test

class LaunchExtrasDebugTest {

    @Test
    fun debugBuildReadsTheM3uExtra() {
        val extras = mapOf("m3u" to "http://playlist.example/list.m3u")
        assertEquals("http://playlist.example/list.m3u", LaunchExtras.initialAddress(extras::get))
    }

    @Test
    fun debugBuildWithoutExtraStartsEmpty() {
        assertEquals("", LaunchExtras.initialAddress { null })
    }
}
