package io.github.zimbrel.qorvel.ui.settings

import androidx.compose.runtime.Composable
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.settings_for_device
import io.github.zimbrel.qorvel.resources.settings_for_profile
import org.jetbrains.compose.resources.stringResource

/** Whom a setting holds for, [profile] being the name of the one in use. */
@Composable
fun SettingScope.text(profile: String): String = when (this) {
    SettingScope.PROFILE -> stringResource(Res.string.settings_for_profile, profile)
    SettingScope.DEVICE -> stringResource(Res.string.settings_for_device)
}
