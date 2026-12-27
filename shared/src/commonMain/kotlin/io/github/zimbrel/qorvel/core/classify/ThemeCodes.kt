package io.github.zimbrel.qorvel.core.classify

/** The codes of the themes whose place in the lists is their own, whatever the dictionaries hold. */
object ThemeCodes {
    const val REGIONAL = "regional"
    const val VOD_ENTERTAINMENT = "vod_entertainment"
    const val VOD_KIDS = "vod_kids"

    /** The platforms of free channels, each a theme of its own. */
    val PLATFORMS = listOf("pluto_tv", "samsung_tv_plus", "rakuten_tv", "tf1_plus", "molotov", "m6_plus")
}
