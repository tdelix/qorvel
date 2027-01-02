package io.github.zimbrel.qorvel.tv.player.libvlc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** libVLC ends the app when it cannot load its own code: it is loaded before, where a failure is only one of the stream. */
class NativeLibrariesTest {
    @Test
    fun theyAreLoadedInTheOrderTheyNeedEachOther() {
        val loaded = mutableListOf<String>()
        loadNativeLibraries { loaded += it }
        assertEquals(listOf("c++_shared", "vlc", "vlcjni"), loaded)
    }

    @Test
    fun oneThatDoesNotLoadIsAFailureTheEngineTells() {
        val failure = assertThrows(IllegalStateException::class.java) { loadNativeLibraries { if (it == "vlc") throw UnsatisfiedLinkError("fictive") } }
        assertEquals("vlc not loaded", failure.message)
    }
}
