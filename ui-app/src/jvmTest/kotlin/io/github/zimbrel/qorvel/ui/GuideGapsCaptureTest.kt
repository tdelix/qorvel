package io.github.zimbrel.qorvel.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.db.GuideGaps
import io.github.zimbrel.qorvel.core.db.GuideOffer
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.GuideChannel
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import kotlin.test.Test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.flowOf

/** The channels to match, at 360, 600 and 840 dp, at 130 % text and from right to left, over fictive channels. */
class GuideGapsCaptureTest {
    private val one = Channel("s", "1")
    private val two = Channel("s", "2")
    private val three = Channel("s", "3")

    private val source = GuideGapsSource(
        gaps = flowOf(GuideGaps(listOf(one, two), mapOf(three to listOf("Quebec Network")))),
        names = { mapOf("1" to ("Zulu Channel" to 1204), "2" to ("Yankee Channel" to 12), "3" to ("Xray Sport" to 3)) },
        offers = {
            listOf(
                GuideOffer(GuideChannel("g", "quebec.invalid"), listOf("Quebec Network"), "guide.example.invalid"),
                GuideOffer(GuideChannel("g", "zulu.invalid"), listOf("Zulu Channel HD", "Zulu"), "guide.example.invalid"),
            )
        },
        choose = { _, _, _ -> CompletableDeferred(SettingEnd.DONE) },
    )

    private fun list(name: String, width: Int, fontScale: Float = 1f, direction: LayoutDirection = LayoutDirection.Ltr, height: Int = 560) =
        capture(name, width, height, fontScale, direction) { GuideGapsScreenAt(source, {}, Modifier, null, null) }

    @Test fun theListAt360() = list("guide-gaps-360", 360)

    @Test fun theListAt840() = list("guide-gaps-840", 840, height = 480)

    @Test fun theListAt130PercentText() = list("guide-gaps-360-130", 360, fontScale = 1.3f, height = 720)

    @Test fun theListFromRightToLeft() = list("guide-gaps-360-rtl", 360, direction = LayoutDirection.Rtl)

    @Test fun theChoiceForAChannel() = capture("guide-choice-360", 360, 560) { GuideGapsScreenAt(source, {}, Modifier, null, two) }

    @Test fun theChoiceForAChannelThatHasOne() = capture("guide-choice-chosen-360", 360, 560) { GuideGapsScreenAt(source, {}, Modifier, null, three) }
}
