package io.github.zimbrel.qorvel.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.gesture_help_title
import io.github.zimbrel.qorvel.resources.touch_help_guide
import io.github.zimbrel.qorvel.resources.touch_help_guide_about
import io.github.zimbrel.qorvel.resources.touch_help_menu
import io.github.zimbrel.qorvel.resources.touch_help_menu_about
import io.github.zimbrel.qorvel.resources.touch_help_picture
import io.github.zimbrel.qorvel.resources.touch_help_picture_about
import io.github.zimbrel.qorvel.resources.touch_help_swipe
import io.github.zimbrel.qorvel.resources.touch_help_swipe_about
import io.github.zimbrel.qorvel.resources.touch_help_turn
import io.github.zimbrel.qorvel.resources.touch_help_turn_about
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.rememberIsPhoneWindow
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** What a finger does that no button says. A tablet keeps its screens as it is turned: what a phone does held sideways is not told there. */
@Composable
internal fun HelpPage(onClose: (() -> Unit)?) = SettingsPage(stringResource(Res.string.gesture_help_title), onClose) {
    Gesture(Res.string.touch_help_picture, Res.string.touch_help_picture_about)
    if (rememberIsPhoneWindow()) {
        Gesture(Res.string.touch_help_turn, Res.string.touch_help_turn_about)
        Gesture(Res.string.touch_help_swipe, Res.string.touch_help_swipe_about)
    }
    Gesture(Res.string.touch_help_menu, Res.string.touch_help_menu_about)
    Gesture(Res.string.touch_help_guide, Res.string.touch_help_guide_about)
}

/** A gesture and what comes of it, read aloud as one. */
@Composable
private fun Gesture(gesture: StringResource, about: StringResource) = Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(vertical = 8.dp)) {
    BasicText(stringResource(gesture), style = text(16, CadranColors.Text, FontWeight.Bold))
    BasicText(stringResource(about), style = text(13, CadranColors.TextSecondary))
}
