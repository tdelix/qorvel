package io.github.zimbrel.qorvel.tv.live

import io.github.zimbrel.qorvel.tv.player.VideoSize
import org.junit.Assert.assertEquals
import org.junit.Test

/** The definition the banner names. */
class DefinitionTest {
    @Test
    fun aPictureIsNamedByTheLinesItWouldFill() {
        val named = listOf(3840 to 2160, 3840 to 1600, 1920 to 1080, 1440 to 1080, 1920 to 800, 1280 to 720, 1280 to 534, 1024 to 576, 720 to 576, 640 to 360)
            .map { (width, height) -> Definition.of(VideoSize(width, height)).label }
        assertEquals(listOf("4K", "4K", "FHD", "FHD", "FHD", "HD", "HD", "SD", "SD", "SD"), named)
    }
}
