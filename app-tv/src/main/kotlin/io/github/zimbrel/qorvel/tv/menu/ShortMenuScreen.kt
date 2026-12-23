package io.github.zimbrel.qorvel.tv.menu

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.guide_watch
import io.github.zimbrel.qorvel.resources.profiles_title
import io.github.zimbrel.qorvel.resources.search_label
import io.github.zimbrel.qorvel.resources.short_menu_guide
import io.github.zimbrel.qorvel.resources.short_menu_help
import io.github.zimbrel.qorvel.tv.channels.Brand
import io.github.zimbrel.qorvel.tv.ui.LineColumn
import io.github.zimbrel.qorvel.tv.ui.ScreenLine
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** What the short menu leads to, from the top. */
internal enum class ShortMenuEntry(val title: StringResource) {
    /** The list of the channels, on the one that played last. */
    WATCH(Res.string.guide_watch),
    GUIDE(Res.string.short_menu_guide),
    SEARCH(Res.string.search_label),
    PROFILES(Res.string.profiles_title),
}

/**
 * The menu of who only watches, on the whole screen: what manages the lists is not in it.
 *
 * @param on where the remote starts.
 * @param onClose Back was pressed.
 */
@Composable
internal fun ShortMenuScreen(on: ShortMenuEntry, level: RenderLevel, onOpen: (ShortMenuEntry) -> Unit, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }
    BackHandler(onBack = onClose)
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).testTag(SHORT_MENU_TAG)) {
        Brand(Modifier.padding(start = 32.dp, top = 22.dp))
        WithBoundedText {
            LineColumn(Modifier.padding(start = 24.dp).width(300.dp)) {
                ShortMenuEntry.entries.forEach { entry ->
                    ScreenLine(
                        level, isSelected = false, onClick = { onOpen(entry) },
                        if (entry == on) Modifier.focusRequester(focus) else Modifier,
                        stringResource(entry.title),
                    )
                }
            }
            Text(
                stringResource(Res.string.short_menu_help), Modifier.align(Alignment.BottomStart).padding(start = 40.dp, end = 20.dp, bottom = 6.dp),
                color = CadranColors.TextSecondary, style = cadranText(10.sp), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

internal const val SHORT_MENU_TAG = "short-menu"
