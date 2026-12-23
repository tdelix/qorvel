package io.github.zimbrel.qorvel.tv

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.waitUntilExactlyOneExists
import io.github.zimbrel.qorvel.tv.channels.LIST_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The numbers an M3U list gives its channels, over the whole app: the list comes from a server. Fictive values only. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class ChannelNumbersFromListTest {

    @get:Rule(order = 0)
    val app = SourceTestApp()

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    /** A channel the list does not number keeps its rank. */
    @Test
    fun theListShowsTheNumberOfTheProviderOrTheRank() {
        app.answer(
            "/list.m3u",
            "#EXTM3U\n#EXTINF:-1 tvg-chno=\"105\",Alpha\n${app.address("/alpha.ts")}\n#EXTINF:-1,Beta\n${app.address("/beta.ts")}\n",
        )
        val graph = app.start()
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent { QorvelTheme { QorvelApp(graph, app.address("/list.m3u")) } }

        compose.waitUntilExactlyOneExists(hasTestTag(LIST_CURSOR_TAG) and hasText("Alpha"), TIMEOUT_MS)
        assertEquals(SettingEnd.DONE, runBlocking { graph.showNumbers(true).await() })
        compose.waitUntilExactlyOneExists(hasTestTag(LIST_CURSOR_TAG) and hasText("Alpha") and hasText("105"), TIMEOUT_MS)
        compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionDown) }
        compose.waitUntilExactlyOneExists(hasTestTag(LIST_CURSOR_TAG) and hasText("Beta") and hasText("2"), TIMEOUT_MS)
    }
}
