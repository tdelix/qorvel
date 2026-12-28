package io.github.zimbrel.qorvel.tv.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.settings_remote_key_left
import io.github.zimbrel.qorvel.resources.settings_remote_key_right
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The keys of a screen, [help] naming its arrows by what they do: the first one goes further, the second one back. Right to left, they are swapped. */
@Composable
internal fun helpWithArrows(help: StringResource, back: String = ""): String {
    val left = stringResource(Res.string.settings_remote_key_left)
    val right = stringResource(Res.string.settings_remote_key_right)
    return if (LocalLayoutDirection.current == LayoutDirection.Ltr) stringResource(help, right, left, back) else stringResource(help, left, right, back)
}
