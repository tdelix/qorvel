package io.github.zimbrel.qorvel.tv.groups

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.db.PlaceOrigin
import io.github.zimbrel.qorvel.tv.ui.text.themeTitle
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A general channel says which of the two ways told it so. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "fr")
class OriginTextTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun bothWaysOfFindingAGeneralChannelAreNamed() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            Column {
                Text(originText("Généralistes", listOf(PlaceOrigin.GENERALIST_LIST)))
                Text(originText("Généralistes", listOf(PlaceOrigin.GUIDE_MIX)))
            }
        }
        compose.onNodeWithText("Généralistes : liste des chaînes généralistes").assertIsDisplayed()
        compose.onNodeWithText("Généralistes : programmes du guide de tous genres").assertIsDisplayed()
    }

    @Test
    fun aChannelOfNoThemeIsWithTheOthersAndTheNewWaysAreNamed() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            Column {
                Text(originText(themeTitle(null), listOf(PlaceOrigin.UNDETERMINED)))
                Text(originText(themeTitle("radio"), listOf(PlaceOrigin.RADIO)))
                Text(originText("Sport", listOf(PlaceOrigin.IPTV_ORG_OTHER_COUNTRY, PlaceOrigin.PROVIDER_SECTION)))
            }
        }
        compose.onNodeWithText("Autres : rien trouvé").assertIsDisplayed()
        compose.onNodeWithText("Radios : radio").assertIsDisplayed()
        compose.onNodeWithText("Sport : base iptv-org, autre pays, section du fournisseur").assertIsDisplayed()
    }
}
