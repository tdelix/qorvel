package io.github.zimbrel.qorvel.tv.screenshot

import androidx.compose.ui.unit.fontscaling.FontScaleConverterFactory
import kotlin.math.roundToInt

/**
 * What Compose makes of a text size at each text scale, kept for the whole JVM under the scale cut to its hundredth. The table of 1.2144 is filed under
 * 1.21: it is what 1.219 gets too, and that of 1.1822, made from its neighbours, takes it for that of 1.21. A text would be drawn a little larger
 * or smaller after another screenshot than alone.
 */
internal object TextScales {

    /** Those Compose has from the start, in hundredths; it makes the others from them. */
    private val FROM_THE_START = listOf(1.15f, 1.3f, 1.5f, 1.8f, 2f).map { (it * 100f).roundToInt() }.toSet()

    /** Forgets the scales asked for so far. A version of Compose that keeps them elsewhere no longer compiles, or fails here. */
    fun forget() {
        val kept = FontScaleConverterFactory.sLookupTables.clone()
        val scales = (0 until kept.size()).map(kept::keyAt)
        check(scales.containsAll(FROM_THE_START)) { "Compose no longer starts with the text scales $FROM_THE_START, but has $scales" }
        (scales - FROM_THE_START).forEach(kept::remove)
        FontScaleConverterFactory.sLookupTables = kept
    }
}
