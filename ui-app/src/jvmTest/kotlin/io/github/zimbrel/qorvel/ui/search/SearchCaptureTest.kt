package io.github.zimbrel.qorvel.ui.search

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.db.FoundProgramme
import io.github.zimbrel.qorvel.core.db.FoundProgrammes
import io.github.zimbrel.qorvel.ui.capture
import io.github.zimbrel.qorvel.ui.guide.SampleGuide
import io.github.zimbrel.qorvel.ui.live.MainEntry
import io.github.zimbrel.qorvel.ui.live.WITHOUT_TITLES
import io.github.zimbrel.qorvel.ui.live.MainFrame
import io.github.zimbrel.qorvel.ui.live.ReducedBar
import java.util.Locale
import java.util.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** The search in the frame of the app, in French, at the widths of a phone and of tablets, held upright and sideways. */
class SearchCaptureTest {
    private val language = Locale.getDefault()
    private val zone = TimeZone.getDefault()
    private val sample = SampleGuide()

    @BeforeTest
    fun inFrance() {
        Locale.setDefault(Locale.FRANCE)
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Brussels"))
    }

    @AfterTest
    fun restore() {
        Locale.setDefault(language)
        TimeZone.setDefault(zone)
    }

    private fun found(channel: Int, start: kotlin.time.Instant, title: String) = FoundProgramme(listOf(sample.channel(channel)), start, start + 90.minutes, title)

    private val source = SearchSource(sample.source(), programmes = { query, _ ->
        if ("ch" !in query.words.first()) FoundProgrammes.NONE
        else FoundProgrammes(
            onAir = listOf(found(1, sample.now - 20.minutes, "Chasseurs de tempêtes")),
            past = listOf(found(0, sample.now - 20.hours, "Le Chat botté"), found(1, sample.now - 30.hours, "Sans replay : pas montré")),
            coming = listOf(found(3, sample.now + 40.minutes, "La Grande Évasion du chat, version longue restaurée avec les scènes coupées"), found(5, sample.now + 26.hours, "Chansons du soir")),
        )
    })

    private fun shown(name: String, width: Int, height: Int, typed: String, fontScale: Float = 1f, direction: LayoutDirection = LayoutDirection.Ltr) {
        val held = HeldSearch().also { it.text.setTextAndPlaceCursorAtEnd(typed) }
        capture(name, width, height, fontScale, direction) {
            MainFrame(MainEntry.SEARCH, {}, reduced = { ReducedBar("Hexa", {}) }, entries = WITHOUT_TITLES) {
                SearchScreen(source, held, { _, _ -> }, { _, _, _ -> })
            }
        }
    }

    @Test fun found360() = shown("search-found-360", 360, 740, "ch")

    @Test fun foundSideways740() = shown("search-found-740x360", 740, 360, "ch")

    @Test fun found600() = shown("search-found-600", 600, 960, "ch")

    @Test fun found960() = shown("search-found-960x600", 960, 600, "ch")

    @Test fun programmes360() = shown("search-programmes-360", 360, 740, "chan")

    @Test fun tooShort360() = shown("search-too-short-360", 360, 740, "c")

    @Test fun nothing360() = shown("search-nothing-360", 360, 740, "zzz")

    /** What the keyboard leaves of a phone held upright. */
    @Test fun aboveTheKeyboard360() = shown("search-found-360x440", 360, 440, "ch")

    @Test fun largeText360() = shown("search-found-360-text130", 360, 740, "ch", fontScale = 1.3f)

    @Test fun rightToLeft360() = shown("search-found-360-rtl", 360, 740, "ch", direction = LayoutDirection.Rtl)
}
