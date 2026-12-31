package io.github.zimbrel.qorvel.desktop.trial

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.DialogModalityType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class, ExperimentalComposeUiApi::class)
class TrialTest {
    @Test
    fun aLatePictureIsNotTheFirstOfTheNextStream() = runTest {
        var painted = 0L
        launch {
            repeat(3) {
                delay(500)
                painted++
            }
        }
        Trial.awaitStill { painted }
        assertEquals(3, painted)
        assertEquals(2_800, currentTime)
    }

    /** The questions are under the picture, in the window: a modal banner would leave them without an answer. */
    @Test
    fun theFloatingBannerLeavesTheWindowItsClicks() = assertEquals(DialogModalityType.Modeless, FLOATING_MODALITY)
}
