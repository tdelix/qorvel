package io.github.zimbrel.qorvel.ui

import io.github.zimbrel.qorvel.core.profile.NobodyInUse
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test

/** Who watches, as the app opens. */
class WhoWatchesCaptureTest {
    private val language = Locale.getDefault()
    private val lea = ViewerProfile("1", "Léa", null, hasPin = true)
    private val nadia = ViewerProfile("2", "Nadia", null)
    private val tim = ViewerProfile("3", "Tim", null, isChild = true, hasPin = true, ratingCap = 12)
    private val long = ViewerProfile("4", "Les petits-enfants du dimanche après-midi", null, hasPin = true)

    @BeforeTest
    fun inFrance() = Locale.setDefault(Locale.FRANCE)

    @AfterTest
    fun restore() = Locale.setDefault(language)

    private fun shown(name: String, width: Int, height: Int = 640, fontScale: Float = 1f, current: ViewerProfile = lea, hasFailed: Boolean = false, vararg all: ViewerProfile = arrayOf(lea, nadia, tim)) =
        capture(name, width, height, fontScale) { WhoWatchesPanel(current, all.toList(), hasFailed, {}) }

    /** In each of the languages of the app. */
    @Test
    fun eachLanguage() = listOf("en", "fr", "de", "es", "nl").forEach {
        Locale.setDefault(Locale.forLanguageTag(it))
        shown("who-360-$it", 360)
    }

    /** Each way out asks for a PIN. */
    @Test fun fromAChild() = shown("who-child-360", 360, current = tim)

    @Test fun largestText() = shown("who-360-text200", 360, 740, 2f, hasFailed = true, all = arrayOf(long, nadia, tim))

    /** The profile of a child was deleted elsewhere, and the last adult's with it. */
    @Test
    fun withNobody() = capture("who-gone-360", 360, 640, 1f) { WhoWatchesPanel(null, listOf(nadia, tim), hasFailed = false, {}, nobody = NobodyInUse(nadia)) }

    @Test fun at600() = shown("who-600", 600)

    @Test fun at840() = shown("who-840", 840)

    @Test fun sideways() = shown("who-740x360", 740, 360)
}
