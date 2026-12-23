package io.github.zimbrel.qorvel.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.model.GroupMode
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import kotlin.test.Test
import kotlinx.coroutines.CompletableDeferred

/** The modes of the groups, at 360 and 840 dp, at 130 % text and from right to left. */
class GroupModesCaptureTest {
    private val source = GroupModesSource(
        mode = { GroupMode.COUNTRY }, chooseMode = { CompletableDeferred(SettingEnd.DONE) },
        groupsVariants = { true }, groupVariants = { CompletableDeferred(SettingEnd.DONE) },
        simplifiesNames = { false }, simplifyNames = { CompletableDeferred(SettingEnd.DONE) },
    )

    private fun screen(name: String, width: Int, fontScale: Float = 1f, direction: LayoutDirection = LayoutDirection.Ltr, height: Int = 640) =
        capture(name, width, height, fontScale, direction) { GroupModesScreen(source, {}, Modifier) }

    @Test fun at360() = screen("group-modes-360", 360)

    @Test fun at840() = screen("group-modes-840", 840, height = 520)

    @Test fun at130PercentText() = screen("group-modes-360-130", 360, fontScale = 1.3f, height = 900)

    @Test fun withoutTheModes() = capture("group-modes-none-360", 360) { GroupModesScreen(source, {}, Modifier, offersModes = false) }

    @Test fun fromRightToLeft() = screen("group-modes-360-rtl", 360, direction = LayoutDirection.Rtl)
}
