package io.github.zimbrel.qorvel.tv.ui.text

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.tv.channels.fullTitle
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The countries are named in the language of the interface, which the settings may choose apart from that of the system. */
@Config(qualifiers = "fr")
@RunWith(RobolectricTestRunner::class)
class CountryNameTextTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun theLanguageOfTheSystemWithoutAChoice() = show(null, "Allemagne", "Allemagne · Infos")

    @Test
    fun theLanguageChosenAndNotThatOfTheSystem() = show("de", "Deutschland", "Deutschland · Nachrichten")

    private fun show(tag: String?, vararg expected: String) {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            InterfaceLanguage(tag) {
                Column {
                    Text(countryTitle("DE"))
                    Text(fullTitle(CountryTheme("DE", "news"), null))
                }
            }
        }
        expected.forEach { compose.onNodeWithText(it).assertIsDisplayed() }
    }
}
