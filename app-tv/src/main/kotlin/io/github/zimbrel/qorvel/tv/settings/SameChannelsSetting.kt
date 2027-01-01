package io.github.zimbrel.qorvel.tv.settings

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.renames_open
import io.github.zimbrel.qorvel.resources.renames_same_name
import io.github.zimbrel.qorvel.resources.same_by_guide
import io.github.zimbrel.qorvel.resources.same_grouped
import io.github.zimbrel.qorvel.resources.same_none
import io.github.zimbrel.qorvel.resources.same_not_shown
import io.github.zimbrel.qorvel.resources.same_open_grouped
import io.github.zimbrel.qorvel.resources.same_title
import io.github.zimbrel.qorvel.resources.same_to_confirm
import io.github.zimbrel.qorvel.resources.settings_update_searching
import io.github.zimbrel.qorvel.tv.channels.ListNotice
import io.github.zimbrel.qorvel.tv.organize.ListOrganizer
import io.github.zimbrel.qorvel.tv.organize.PanelLine
import io.github.zimbrel.qorvel.tv.organize.PanelLines
import io.github.zimbrel.qorvel.tv.organize.SameChannel
import io.github.zimbrel.qorvel.tv.organize.SameDialog
import io.github.zimbrel.qorvel.tv.organize.SameList
import io.github.zimbrel.qorvel.tv.organize.TALL_LINE_HEIGHT
import io.github.zimbrel.qorvel.tv.organize.said
import io.github.zimbrel.qorvel.tv.organize.spoken
import org.jetbrains.compose.resources.stringResource

/**
 * The channels several sources have in common, over the settings: those to confirm, then those someone accepted, which OK separates. Nothing changes before the answer,
 * which is for every profile: from that of a child it takes the PIN.
 */
@Composable
internal fun SameChannelsSetting(
    same: SameList,
    organizer: ListOrganizer,
    level: RenderLevel,
    heightScale: Float,
    notice: ListNotice,
    onClose: () -> Unit,
    modifier: Modifier,
) {
    val write = rememberGestures(organizer, notice, asksEachTime = true)
    var asked by remember { mutableStateOf<SameChannel?>(null) }
    val none = stringResource(if (same.isSearching) Res.string.settings_update_searching else Res.string.same_none)
    val lines = same.items.map { it.line() }
    SettingPanel(same.items, id = { its -> its.variant to its.members.map { it.channel } }, notice, onOk = { asked = it }, onClose, spoken = { lines.getOrNull(it)?.spoken() ?: none }) {
        PanelLines(
            stringResource(Res.string.same_title), lines.size, { lines.getOrNull(it) }, none, it, level, heightScale, asideWidth = 70.dp, modifier.width(480.dp).testTag(SAME_CHANNELS_TAG),
            TALL_LINE_HEIGHT,
        )
    }
    asked?.let { its ->
        SameDialog(its, onAnswer = { gesture -> asked = null; gesture.said()?.let { write(gesture, it) } }, onCancel = { asked = null })
    }
}

@Composable
private fun SameChannel.line(): PanelLine {
    val members = members.map { if (it.name == null) stringResource(Res.string.same_not_shown, it.source) else it.label }
    val why = if (variant != null) null else stringResource(if (isByGuide) Res.string.same_by_guide else Res.string.renames_same_name)
    return PanelLine(
        stringResource(if (variant == null) Res.string.same_to_confirm else Res.string.same_grouped), name, (members + listOfNotNull(why)).joinToString(" · "),
        stringResource(if (variant == null) Res.string.renames_open else Res.string.same_open_grouped),
    )
}

internal const val SAME_CHANNELS_TAG = "same-channels"
