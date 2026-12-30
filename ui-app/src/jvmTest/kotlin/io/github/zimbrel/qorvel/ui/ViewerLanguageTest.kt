package io.github.zimbrel.qorvel.ui

import androidx.compose.ui.ImageComposeScene
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.rules.TestRule

/** The language the screens and the process are given. */
class ViewerLanguageTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val before = Locale.getDefault()

    @AfterTest
    fun restore() = Locale.setDefault(before)

    private fun given(chosen: String?, vararg device: String): String {
        var given: Locale? = null
        val scene = ImageComposeScene(10, 10) { ViewerLanguage(chosen, device.map(Locale::forLanguageTag)) { given = it } }
        try {
            scene.render().close()
        } finally {
            scene.close()
        }
        assertEquals(given, Locale.getDefault(), "the process has it too")
        return checkNotNull(given).toLanguageTag()
    }

    @Test
    fun withoutAChoiceItIsTheFirstOfTheDeviceThatIsTranslated() {
        assertEquals("nl-BE", given(null, "pt-BR", "nl-BE", "fr-FR"))
        assertEquals("fr-BE", given(null, "fr-BE", "nl-BE"))
        assertEquals("en", given(null, "pt-BR"))
    }

    @Test
    fun theOneChosenComesFirst() = assertEquals("de", given("de", "pt-BR", "nl-BE"))
}
