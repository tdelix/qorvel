package io.github.zimbrel.qorvel.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.device.IdleStopStore
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.profiles_failed
import io.github.zimbrel.qorvel.resources.settings_idle_stop_hours
import io.github.zimbrel.qorvel.resources.settings_idle_touch
import io.github.zimbrel.qorvel.resources.settings_idle_touch_about
import io.github.zimbrel.qorvel.resources.settings_off
import io.github.zimbrel.qorvel.resources.settings_section_playback
import io.github.zimbrel.qorvel.resources.small_window_setting
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.profiles.rememberPinnedChanges
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.Flow
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** How this device plays, and how it asks to change it: [smallWindow] is null where the device has none. From a child's profile, its [pin] is asked for. */
class PlaybackSettings(
    val idleStop: Flow<Int?>,
    val chooseIdleStop: (Int?, PinPass?) -> Deferred<SettingEnd>,
    val smallWindow: Flow<Boolean>?,
    val chooseSmallWindow: (Boolean, PinPass?) -> Deferred<SettingEnd>,
    val pin: PinSource? = null,
) {
    constructor(data: AppData, hasSmallWindow: Boolean, pin: PinSource? = null) : this(
        data.idleStop(), data::chooseIdleStop, if (hasSmallWindow) data.smallWindow() else null, data::chooseSmallWindow, pin,
    )
}

/** After how long without a touch playback stops, and whether it goes on in a small window once the app is left. */
@Composable
internal fun PlaybackScreen(settings: PlaybackSettings, onClose: () -> Unit, modifier: Modifier = Modifier) {
    // Null until they are read; never is one of the choices.
    val idleStop by produceState<Choice?>(null, settings) { settings.idleStop.collect { value = Choice(it) } }
    val smallWindow by produceState<Boolean?>(null, settings) { settings.smallWindow?.collect { value = it } }
    var notMade by remember { mutableStateOf(false) }
    val changes = rememberPinnedChanges(settings.pin)

    fun change(write: (PinPass?) -> Deferred<SettingEnd>) = changes(write) { notMade = it != SettingEnd.DONE }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClose), contentAlignment = Alignment.CenterStart) { BackLabel() }
        BasicText(stringResource(Res.string.settings_section_playback), style = text(22, CadranColors.Text, FontWeight.ExtraBold), modifier = Modifier.semantics { heading() })
        if (notMade) BasicText(stringResource(Res.string.profiles_failed), style = text(15, ERROR), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive })
        if (settings.smallWindow != null) SettingSwitch(Res.string.small_window_setting, about = null, smallWindow) { on -> change { pass -> settings.chooseSmallWindow(on, pass) } }
        BasicText(
            stringResource(Res.string.settings_idle_touch), style = text(16, CadranColors.Text, FontWeight.Bold), modifier = Modifier.padding(top = 8.dp).semantics { heading() },
        )
        BasicText(stringResource(Res.string.settings_idle_touch_about), style = text(13, CadranColors.TextSecondary))
        (IdleStopStore.HOURS.toList() + null).forEach { hours ->
            val isChosen = idleStop?.hours == hours && idleStop != null
            Box(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).background(CadranColors.Surface, ROUND)
                    .border(1.dp, if (isChosen) LocalUiAppColors.current.accent else CadranColors.Hairline, ROUND)
                    .selectable(isChosen, enabled = idleStop != null, role = Role.RadioButton) { change { pass -> settings.chooseIdleStop(hours, pass) } }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                BasicText(
                    if (hours == null) stringResource(Res.string.settings_off) else pluralStringResource(Res.plurals.settings_idle_stop_hours, hours, hours),
                    style = text(16, CadranColors.Text, if (isChosen) FontWeight.Bold else FontWeight.Normal),
                )
            }
        }
    }
}

private class Choice(val hours: Int?)

private val ROUND = RoundedCornerShape(10.dp)
private val ERROR = Color(0xFFF0686C)
