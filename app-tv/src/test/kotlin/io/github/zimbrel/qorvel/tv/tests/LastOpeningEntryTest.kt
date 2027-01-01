package io.github.zimbrel.qorvel.tv.tests

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.tv.channels.ListNotice
import io.github.zimbrel.qorvel.tv.player.FilmKind
import io.github.zimbrel.qorvel.tv.player.FilmOpening
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the settings say of how long the last movie took to open. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-television")
class LastOpeningEntryTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val last = MutableStateFlow<FilmOpening?>(null)
    private val tools = TestTools(
        exportRemote = { CompletableDeferred(SettingEnd.DONE) },
        remoteInFile = { RemoteFileRead.Missing },
        remoteFilePath = "remote",
        importRemote = { _, _ -> CompletableDeferred(SettingEnd.DONE) },
        exportChannels = { _, _ -> CompletableDeferred(SettingEnd.DONE) },
        channelsFilePath = "channels",
        exportCrash = { _, onEnded -> CompletableDeferred(SettingEnd.DONE).also { onEnded(CrashExport.None) } },
        crashFilePath = "crash",
        lastOpening = last,
    )

    private fun show() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent {
            QorvelTheme {
                val notice = remember { ListNotice() }
                Text(testEntries(tools, notice, isFree = { true }) { _, _ -> }.last().about.orEmpty(), Modifier.testTag(ABOUT))
            }
        }
        compose.waitForIdle()
    }

    /** A figure and its unit are on the same line. */
    private fun assertSaid(text: String) {
        compose.waitForIdle()
        compose.onNodeWithTag(ABOUT).assertTextEquals("Time measured for the last movie or episode opened. $text")
    }

    @Test
    fun eachStepIsSaidOnceTheMovieShows() {
        show()
        assertSaid("Nothing measured yet.")
        last.value = FilmOpening(FilmKind.MKV, beforeNetworkMs = 120, beginningMs = 610, indexMs = 240, returnMs = 310, pictureMs = 1_180, requests = 4)
        assertSaid("MKV · Requests: 4 · Before the network: 120\u00A0ms · Beginning of the file: 610\u00A0ms · Index: 240\u00A0ms · Back to the pictures: 310\u00A0ms · First picture: 1,180\u00A0ms")
    }

    @Test
    fun aStepThatDidNotTakePlaceIsNotSaid() {
        last.value = FilmOpening(FilmKind.OTHER, beforeNetworkMs = 0, beginningMs = 610, indexMs = null, returnMs = null, pictureMs = 80, requests = 1)
        show()
        assertSaid("Other format · Requests: 1 · Before the network: 0\u00A0ms · Beginning of the file: 610\u00A0ms · First picture: 80\u00A0ms")
    }

    private companion object {
        const val ABOUT = "about"
    }
}
