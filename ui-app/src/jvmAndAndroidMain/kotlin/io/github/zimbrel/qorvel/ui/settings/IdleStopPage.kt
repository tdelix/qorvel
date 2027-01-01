package io.github.zimbrel.qorvel.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.device.IdleStopStore
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.settings_idle_stop_hours
import io.github.zimbrel.qorvel.resources.settings_off
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.ui.PlaybackSettings
import io.github.zimbrel.qorvel.ui.profiles.rememberPinnedChanges
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** After how long untouched the playback stops: null for never. */
internal class IdleHours(val hours: Int?)

/** Null until it is read; never is one of the choices. */
@Composable
internal fun PlaybackSettings.idleHours(): IdleHours? = produceState<IdleHours?>(null, this) { idleStop.collect { value = IdleHours(it) } }.value

@Composable
internal fun idleStopText(hours: Int?): String = if (hours == null) stringResource(Res.string.settings_off) else pluralStringResource(Res.plurals.settings_idle_stop_hours, hours, hours)

/** After how long without a touch the playback stops. A touch chooses it. */
@Composable
internal fun IdleStopPage(playback: PlaybackSettings, profile: String?, onClose: () -> Unit) {
    val chosen = playback.idleHours()
    var isNotMade by remember { mutableStateOf(false) }
    val changes = rememberPinnedChanges(playback.pin)
    SettingsPage(Setting.IDLE_STOP, profile, onClose, isNotMade) {
        (listOf(null) + IdleStopStore.HOURS).forEach { hours ->
            Choice(idleStopText(hours), chosen != null && hours == chosen.hours) {
                // What is in place may not be read yet, as a list is refreshed: a touch counts all the same.
                if (chosen == null || hours != chosen.hours) changes({ pass -> playback.chooseIdleStop(hours, pass) }) { isNotMade = it != SettingEnd.DONE }
            }
        }
    }
}
