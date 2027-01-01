package io.github.zimbrel.qorvel.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.own_settings_kept
import io.github.zimbrel.qorvel.resources.own_settings_own
import io.github.zimbrel.qorvel.resources.own_settings_shared
import io.github.zimbrel.qorvel.resources.own_settings_shared_again
import io.github.zimbrel.qorvel.tv.settings.OwnLine
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.settings.ownLines
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/** The settings that the devices share, on for those this one keeps for itself: a touch keeps one here, or takes again what the others have. */
@Composable
internal fun OwnSettingsPage(areOwn: Map<String, Boolean>, profile: String?, onChange: (keys: Set<String>, isOwn: Boolean) -> Deferred<SettingEnd>, onClose: () -> Unit) {
    var isNotMade by remember { mutableStateOf(false) }
    // As it was when it was touched.
    var changed by remember { mutableStateOf<OwnLine?>(null) }
    val scope = rememberCoroutineScope()
    SettingsPage(Setting.OWN_SETTINGS, profile, onClose, isNotMade) {
        Column {
            ownLines(areOwn).forEach { line ->
                EntryLine(
                    SettingEntry(line.setting, SettingTouch.SWITCHES, stringResource(if (line.isOwn) Res.string.own_settings_own else Res.string.own_settings_shared), isOn = line.isOwn) {
                        val end = onChange(line.keys, !line.isOwn)
                        scope.launch {
                            isNotMade = end.await() != SettingEnd.DONE
                            changed = line.takeUnless { isNotMade }
                        }
                    },
                )
            }
        }
        changed?.let { Said(stringResource(if (it.isOwn) Res.string.own_settings_shared_again else Res.string.own_settings_kept, stringResource(it.title))) }
    }
}
