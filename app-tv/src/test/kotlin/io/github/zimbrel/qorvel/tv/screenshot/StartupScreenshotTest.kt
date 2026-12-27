package io.github.zimbrel.qorvel.tv.screenshot

import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.tv.startup.StartupDialDrawing
import org.junit.Test

/** The dial while the app opens: whole at once in the light render, part way through its ticks otherwise. */
class StartupScreenshotTest : ScreenshotTest() {

    @Test
    fun theOpeningDial() = screenshots("startup") { level ->
        StartupDialDrawing(lit = if (level == RenderLevel.LIGHT) 24 else 9)
    }
}
