package io.github.zimbrel.qorvel.tv.settings

import io.github.zimbrel.qorvel.tv.ui.language.TRANSLATED_LANGUAGES
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TrackLanguageNamesTest {

    @Test
    fun theLanguagesOfTheAppComeFirstAndEachHasItsNameInThatOfTheReader() = TRANSLATED_LANGUAGES.map(Locale::forLanguageTag).forEach { reader ->
        val offered = offeredTrackLanguages(chosen = null, reader)
        assertEquals("$reader", TRANSLATED_LANGUAGES, offered.take(TRANSLATED_LANGUAGES.size).toSet())
        assertEquals("$reader", offered.distinct(), offered)
        offered.forEach { assertTrue("$it in $reader", trackLanguageName(it, reader).run { length > 2 && first().isUpperCase() && !equals(it, ignoreCase = true) }) }
    }

    /** One another version may have offered: the remote starts on it. */
    @Test
    fun theOneInUseIsAlwaysOffered() {
        assertEquals(1, offeredTrackLanguages("mt", Locale.ENGLISH).count { it == "mt" })
        assertEquals(1, offeredTrackLanguages("nl", Locale.ENGLISH).count { it == "nl" })
    }
}
