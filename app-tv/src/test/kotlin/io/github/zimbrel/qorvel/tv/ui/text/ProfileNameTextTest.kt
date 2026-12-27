package io.github.zimbrel.qorvel.tv.ui.text

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.profile.DEFAULT_PROFILE_NAME
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The default profile is stored under a key and shown under a translated name. */
@RunWith(RobolectricTestRunner::class)
class ProfileNameTextTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    @Config(qualifiers = "fr")
    fun defaultProfileInFrench() {
        show(DEFAULT_PROFILE_NAME)
        compose.onNodeWithText("Profil principal").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "nl")
    fun defaultProfileInDutch() {
        show(DEFAULT_PROFILE_NAME)
        compose.onNodeWithText("Hoofdprofiel").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun defaultProfileInEnglish() {
        show(DEFAULT_PROFILE_NAME)
        compose.onNodeWithText("Main profile").assertIsDisplayed()
    }

    @Test
    fun aChosenNameIsShownAsIs() {
        show("Kids")
        compose.onNodeWithText("Kids").assertIsDisplayed()
    }

    // The app's manifest declares no bare ComponentActivity: build one, as RemoteKeyScreenTest does.
    private fun show(storedName: String) {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent { Text(profileDisplayName(storedName)) }
    }
}
