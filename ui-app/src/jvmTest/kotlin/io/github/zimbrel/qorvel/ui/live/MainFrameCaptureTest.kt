package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.ui.capture
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test

/** The menu of the phone in French, whose names are the longest, in the large texts of a narrow phone and beside a wider screen. */
class MainFrameCaptureTest {
    private val language = Locale.getDefault()

    @BeforeTest
    fun inFrance() = Locale.setDefault(Locale.FRANCE)

    @AfterTest
    fun restore() = Locale.setDefault(language)

    private fun shown(name: String, width: Int, height: Int, fontScale: Float) = capture(name, width, height, fontScale) {
        MainFrame(MainEntry.SEARCH, {}, reduced = { ReducedBar("Hexa", {}) }, entries = MainEntry.entries - MainEntry.MOVIES) { LaterScreen(MainEntry.SEARCH) }
    }

    @Test fun largeText360() = shown("menu-360-text130", 360, 480, 1.3f)

    @Test fun largestText360() = shown("menu-360-text200", 360, 480, 2f)

    @Test fun largestTextSideways740() = shown("menu-740x360-text200", 740, 360, 2f)
}
