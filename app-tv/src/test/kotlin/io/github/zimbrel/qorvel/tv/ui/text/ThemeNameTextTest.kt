package io.github.zimbrel.qorvel.tv.ui.text

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.classify.ClassifyDictionaries
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Every theme the classification may give a channel has a name: a key without one would show as an unknown theme. */
@RunWith(RobolectricTestRunner::class)
class ThemeNameTextTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun everyThemeOfTheDictionaryHasAName() {
        assertEquals(ClassifyDictionaries.bundled.themes.themes.keys, THEMES.keys)
    }

    @Test
    @Config(qualifiers = "fr")
    fun theElevenThemesInFrench() {
        show()
        listOf(
            "Sport", "Infos", "Jeunesse", "Cinéma", "Musique", "Documentaires", "Généralistes", "Divertissement", "Séries", "Religion", "Autres",
        ).forEach { compose.onNodeWithText(it).assertIsDisplayed() }
    }

    @Test
    @Config(qualifiers = "fr")
    fun theRegionalTheVodAndThePlatformsInFrench() {
        show()
        listOf(
            "Régionales", "VOD Divertissement", "VOD Jeunesse", "Pluto TV", "Samsung TV Plus", "Rakuten TV", "TF1+", "Molotov", "M6+",
        ).forEach { compose.onNodeWithText(it).assertExists() }
    }

    @Test
    @Config(qualifiers = "de")
    fun theLaterThemesInGerman() {
        show()
        listOf("Vollprogramme", "Unterhaltung", "Serien", "Religion", "Sonstiges", "Regional", "VOD Unterhaltung", "VOD Kinder").forEach { compose.onNodeWithText(it).assertExists() }
    }

    private fun show() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            Column { THEMES.keys.forEach { Text(themeTitle(it)) } }
        }
    }
}
