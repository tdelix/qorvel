package io.github.zimbrel.qorvel.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class WindowSizeClassTest {
    @Test
    fun widthChangesClassAt600And840() {
        assertEquals(WidthClass.COMPACT, WindowSizeClass.of(599.9f, 800f).width)
        assertEquals(WidthClass.MEDIUM, WindowSizeClass.of(600f, 800f).width)
        assertEquals(WidthClass.MEDIUM, WindowSizeClass.of(839.9f, 800f).width)
        assertEquals(WidthClass.EXPANDED, WindowSizeClass.of(840f, 800f).width)
    }

    @Test
    fun heightUnder480IsShortWhateverTheWidth() {
        assertEquals(HeightClass.SHORT, WindowSizeClass.of(900f, 479.9f).height)
        assertEquals(HeightClass.REGULAR, WindowSizeClass.of(900f, 480f).height)
        assertEquals(HeightClass.SHORT, WindowSizeClass.of(360f, 300f).height)
    }
}
