package io.github.zimbrel.qorvel.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.tv.sources.DataFailure
import io.github.zimbrel.qorvel.tv.sources.SourceState
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

/** The states of the list at 360, 600 and 840 dp, at 130 % text and from right to left (`-Pqorvel.recordReferences` writes the captures again). */
@OptIn(ExperimentalComposeUiApi::class)
class ListStatesCaptureTest {
    @Test fun noSourceAt360() = capture("no-source-360", 360) { NoSourceScreen({}) }

    @Test fun noSourceAt600() = capture("no-source-600", 600) { NoSourceScreen({}) }

    @Test fun noSourceAt840() = capture("no-source-840", 840) { NoSourceScreen({}) }

    @Test fun preparingAt360() = capture("preparing-360", 360) { PreparingScreen() }

    @Test fun preparingAt840() = capture("preparing-840", 840) { PreparingScreen() }

    @Test fun failedWithoutListAt360() = capture("failed-360", 360) { UpdateFailedScreen({}) }

    @Test fun failedWithoutListAt840() = capture("failed-840", 840) { UpdateFailedScreen({}) }

    @Test fun failedWithAListAt360() = capture("failed-line-360", 360, heightDp = 200) { UpdateFailedLine({}) }

    @Test fun failedWithAListAt600() = capture("failed-line-600", 600, heightDp = 200) { UpdateFailedLine({}) }

    @Test fun noSourceAt130PercentText() = capture("no-source-360-130", 360, fontScale = 1.3f) { NoSourceScreen({}) }

    @Test fun failedAt130PercentText() = capture("failed-360-130", 360, fontScale = 1.3f) { UpdateFailedScreen({}) }

    @Test fun failedLineAt130PercentText() = capture("failed-line-360-130", 360, heightDp = 200, fontScale = 1.3f) { UpdateFailedLine({}) }

    @Test fun damagedDataAt360() = capture("data-damaged-360", 360) { UnavailableScreen(SourceState.Unavailable(DataFailure.DAMAGED), {}, {}) }

    @Test fun damagedDataSideways() = capture("data-damaged-740x360", 740, heightDp = 360) { UnavailableScreen(SourceState.Unavailable(DataFailure.DAMAGED), {}, {}) }

    @Test fun damagedDataAt200PercentText() = capture("data-damaged-360-text200", 360, heightDp = 740, fontScale = 2f) { UnavailableScreen(SourceState.Unavailable(DataFailure.DAMAGED), {}, {}) }

    @Test fun newerDataAt840() = capture("data-newer-840", 840) { UnavailableScreen(SourceState.Unavailable(DataFailure.NEWER), {}, {}) }

    @Test fun damagedDataAt840() = capture("data-damaged-840", 840) { UnavailableScreen(SourceState.Unavailable(DataFailure.DAMAGED), {}, {}) }

    @Test fun startOverSideways() = capture("data-start-over-740x360", 740, heightDp = 360) { StartOverQuestion({}, {}) }

    @Test fun startOverAt200PercentText() = capture("data-start-over-360-text200", 360, heightDp = 740, fontScale = 2f) { StartOverQuestion({}, {}) }

    @Test fun startOverAt130PercentText() = capture("data-start-over-360-130", 360, fontScale = 1.3f) { StartOverQuestion({}, {}) }

    @Test fun noSourceFromRightToLeft() = capture("no-source-360-rtl", 360, direction = LayoutDirection.Rtl) { NoSourceScreen({}) }

    @Test fun failedLineFromRightToLeft() = capture("failed-line-360-rtl", 360, heightDp = 200, direction = LayoutDirection.Rtl) { UpdateFailedLine({}) }

    @Test
    fun aProviderNameKeepsItsPlaceInARightToLeftSentence() = capture("provider-name-rtl", 360, heightDp = 120, direction = LayoutDirection.Rtl) {
        Column {
            val style = TextStyle(color = CadranColors.Text, fontSize = 18.sp, fontFamily = LocalUiAppFont.current)
            BasicText("Stade+ : 20:45", style = style)
            BasicText("${providerName("Stade+")} : 20:45", style = style)
        }
    }
}
