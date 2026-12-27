package io.github.zimbrel.qorvel.core.settings

import kotlin.math.abs

/** The backgrounds a profile may choose, in the order they are offered: [code] is what is kept of one, but for the first, kept as none. */
enum class ProfileBackground(val code: String, val rgb: Int) { NIGHT("night", 0x0B1524), SLATE("slate", 0x16191F), BLACK("black", 0x000000), INK("ink", 0x120F1C) }

/** The accents a profile may choose, as they are kept. */
object ProfileAccents {
    /** The original one first, kept as none. */
    val ALL: List<String> = listOf("#d9a441", "#e07a3f", "#e5484d", "#d6457a", "#9b6ef3", "#5b7cfa", "#3fa7e0", "#2fb5a3", "#3fbf8f", "#8fbf3f", "#c9c9c9")

    /** How far apart are the hues that can be chosen, in degrees. */
    const val HUE_STEP = 15

    /** The hue a choice starts from, near that of the original accent. */
    const val FIRST_HUE = 40

    /** That of a [hue] chosen freely, in degrees. */
    fun ofHue(hue: Int): String {
        val chroma = (1 - abs(2 * LIGHTNESS - 1)) * SATURATION
        val lowest = LIGHTNESS - chroma / 2
        val channels = listOf(0, 8, 4).map { shift ->
            val place = (shift + hue / 30.0) % 12
            lowest + chroma * (0.5 - maxOf(-1.0, minOf(place - 3, 9 - place, 1.0)) / 2)
        }
        return channels.joinToString("", "#") { (it * 255 + 0.5).toInt().toString(16).padStart(2, '0') }
    }

    private const val SATURATION = 0.65
    private const val LIGHTNESS = 0.58
}

/** The languages a profile may choose, as BCP 47 tags. */
object ProfileLanguages {
    /** Those of the texts of the app, as they are kept: the dates of English are those of Europe. */
    val INTERFACE: List<String> = listOf("de", "en-GB", "es", "fr", "nl")

    /** Others that the channels of Europe and of their viewers have tracks in, past those of the app. */
    val OTHER_TRACKS: Set<String> = setOf(
        "ar", "bg", "bs", "ca", "cs", "da", "el", "et", "fi", "he", "hi", "hr", "hu", "is", "it", "ja", "ko", "lt", "lv", "mk", "no", "pl", "pt",
        "ro", "ru", "sk", "sl", "sq", "sr", "sv", "tr", "uk", "zh",
    )
}
