package io.github.zimbrel.qorvel.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.device.StartScreen
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.start_screen_as_before
import io.github.zimbrel.qorvel.resources.start_screen_as_before_about
import io.github.zimbrel.qorvel.resources.start_screen_guide
import io.github.zimbrel.qorvel.resources.start_screen_last_channel
import io.github.zimbrel.qorvel.resources.start_screen_list
import io.github.zimbrel.qorvel.resources.start_screen_where_i_was
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.ui.PlaybackSettings
import io.github.zimbrel.qorvel.ui.profiles.rememberPinnedChanges
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** What was chosen to open on, [screen] being null for nothing. */
internal class ChosenStart(val screen: StartScreen?) {
    val title: StringResource get() = screen?.title ?: Res.string.start_screen_as_before
}

/** Null until it is read. */
@Composable
internal fun PlaybackSettings.opensOn(): ChosenStart? =
    produceState<ChosenStart?>(null, this) { startScreen?.collect { value = ChosenStart(it) } }.value

internal val StartScreen.title: StringResource
    get() = when (this) {
        StartScreen.LIST -> Res.string.start_screen_list
        StartScreen.GUIDE -> Res.string.start_screen_guide
        StartScreen.LAST_CHANNEL -> Res.string.start_screen_last_channel
        StartScreen.WHERE_I_WAS -> Res.string.start_screen_where_i_was
    }

/** What the app opens on, what it does until something is chosen first: that is what holds then, and no other screen is told as chosen. */
@Composable
internal fun StartScreenPage(playback: PlaybackSettings, profile: String?, onClose: () -> Unit) {
    val opensOn = playback.opensOn()
    var isNotMade by remember { mutableStateOf(false) }
    val changes = rememberPinnedChanges(playback.pin)
    fun choose(screen: StartScreen?) = changes({ pass -> playback.chooseStartScreen(screen, pass) }) { isNotMade = it != SettingEnd.DONE }
    SettingsPage(Setting.START_SCREEN, profile, onClose, isNotMade) {
        Choice(stringResource(Res.string.start_screen_as_before), opensOn != null && opensOn.screen == null, about = stringResource(Res.string.start_screen_as_before_about)) { choose(null) }
        StartScreen.entries.forEach { screen -> Choice(stringResource(screen.title), screen == opensOn?.screen) { choose(screen) } }
    }
}
