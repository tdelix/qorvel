package io.github.zimbrel.qorvel.ui.keys

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.help_key_arrows
import io.github.zimbrel.qorvel.resources.help_key_back
import io.github.zimbrel.qorvel.resources.help_key_delete
import io.github.zimbrel.qorvel.resources.help_key_fullscreen
import io.github.zimbrel.qorvel.resources.help_key_guide
import io.github.zimbrel.qorvel.resources.help_key_help
import io.github.zimbrel.qorvel.resources.help_key_list
import io.github.zimbrel.qorvel.resources.help_key_menu
import io.github.zimbrel.qorvel.resources.help_key_mute
import io.github.zimbrel.qorvel.resources.help_key_name_arrows
import io.github.zimbrel.qorvel.resources.help_key_name_delete
import io.github.zimbrel.qorvel.resources.help_key_name_escape
import io.github.zimbrel.qorvel.resources.help_key_name_menu
import io.github.zimbrel.qorvel.resources.help_key_name_next
import io.github.zimbrel.qorvel.resources.help_key_name_previous
import io.github.zimbrel.qorvel.resources.help_key_name_sides
import io.github.zimbrel.qorvel.resources.help_key_name_space
import io.github.zimbrel.qorvel.resources.help_key_next
import io.github.zimbrel.qorvel.resources.help_key_previous
import io.github.zimbrel.qorvel.resources.help_key_now
import io.github.zimbrel.qorvel.resources.help_key_pause
import io.github.zimbrel.qorvel.resources.help_key_search
import io.github.zimbrel.qorvel.resources.help_key_sides
import io.github.zimbrel.qorvel.resources.help_keys_title
import io.github.zimbrel.qorvel.resources.help_mouse_double
import io.github.zimbrel.qorvel.resources.help_mouse_right
import io.github.zimbrel.qorvel.resources.help_mouse_tick
import io.github.zimbrel.qorvel.resources.remote_do_number_entry
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.settings.SettingsPage
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** What the keys do, each [Shortcut] then those that move, and what the mouse does beside a click. */
@Composable
internal fun KeysPage(onClose: (() -> Unit)?) = SettingsPage(stringResource(Res.string.help_keys_title), onClose) {
    Shortcut.entries.forEach { KeyLine(it.keyName(), stringResource(it.about)) }
    KeyLine("0 – 9", stringResource(Res.string.remote_do_number_entry))
    KeyLine(stringResource(Res.string.help_key_name_arrows), stringResource(Res.string.help_key_arrows))
    KeyLine(stringResource(Res.string.help_key_name_sides), stringResource(Res.string.help_key_sides))
    KeyLine(stringResource(Res.string.help_key_name_menu), stringResource(Res.string.help_key_menu))
    KeyLine(stringResource(Res.string.help_key_name_delete), stringResource(Res.string.help_key_delete))
    listOf(Res.string.help_mouse_double, Res.string.help_mouse_right, Res.string.help_mouse_tick).forEach {
        BasicText(stringResource(it), Modifier.padding(vertical = 5.dp), style = text(15, CadranColors.Text))
    }
}

@Composable
private fun Shortcut.keyName(): String = when (this) {
    Shortcut.NEXT -> stringResource(Res.string.help_key_name_next)
    Shortcut.PREVIOUS -> stringResource(Res.string.help_key_name_previous)
    Shortcut.BACK -> stringResource(Res.string.help_key_name_escape)
    Shortcut.PAUSE -> stringResource(Res.string.help_key_name_space)
    else -> checkNotNull(character).uppercase()
}

private val Shortcut.about: StringResource
    get() = when (this) {
        Shortcut.FULLSCREEN -> Res.string.help_key_fullscreen
        Shortcut.LIST -> Res.string.help_key_list
        Shortcut.NEXT -> Res.string.help_key_next
        Shortcut.PREVIOUS -> Res.string.help_key_previous
        Shortcut.GUIDE -> Res.string.help_key_guide
        Shortcut.SEARCH -> Res.string.help_key_search
        Shortcut.NOW -> Res.string.help_key_now
        Shortcut.PAUSE -> Res.string.help_key_pause
        Shortcut.MUTE -> Res.string.help_key_mute
        Shortcut.HELP -> Res.string.help_key_help
        Shortcut.BACK -> Res.string.help_key_back
    }

/** A key as it looks on a keyboard, and what it does. */
@Composable
private fun KeyLine(key: String, about: String) = Row(
    Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
) {
    Box(Modifier.width(KEYS_WIDTH * LocalDensity.current.fontScale.coerceIn(1f, 1.4f))) {
        BasicText(
            key,
            Modifier.background(CadranColors.Surface, KEY).border(1.dp, CadranColors.Hairline, KEY).padding(horizontal = 11.dp, vertical = 6.dp),
            style = text(14, CadranColors.Text, FontWeight.Bold),
        )
    }
    BasicText(about, Modifier.weight(1f), style = text(15, CadranColors.Text))
}

private val KEY = RoundedCornerShape(6.dp)
private val KEYS_WIDTH = 150.dp
