package io.github.zimbrel.qorvel.tv.settings

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.db.ReminderEnd
import io.github.zimbrel.qorvel.core.db.ReminderState
import io.github.zimbrel.qorvel.core.db.ShownReminder
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.hidden_items_delete
import io.github.zimbrel.qorvel.resources.list_no_title
import io.github.zimbrel.qorvel.resources.reminder_gone
import io.github.zimbrel.qorvel.resources.reminder_not_removed
import io.github.zimbrel.qorvel.resources.reminder_removed
import io.github.zimbrel.qorvel.resources.reminders_absent
import io.github.zimbrel.qorvel.resources.reminders_instead_of
import io.github.zimbrel.qorvel.resources.reminders_none
import io.github.zimbrel.qorvel.resources.reminders_title
import io.github.zimbrel.qorvel.resources.reminders_unnamed
import io.github.zimbrel.qorvel.resources.reminders_was_at
import io.github.zimbrel.qorvel.tv.channels.ListNotice
import io.github.zimbrel.qorvel.tv.channels.Said
import io.github.zimbrel.qorvel.tv.organize.PanelLine
import io.github.zimbrel.qorvel.tv.organize.PanelLines
import io.github.zimbrel.qorvel.tv.organize.TALL_LINE_HEIGHT
import io.github.zimbrel.qorvel.tv.organize.spoken
import io.github.zimbrel.qorvel.tv.reminders.ReminderSource
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * The reminders of the profile over the settings, those no other screen shows any more among them: OK takes off the selected one.
 *
 * @param channels those of its list, by which a reminder is named.
 */
@Composable
internal fun RemindersSetting(
    reminders: List<ShownReminder>,
    channels: Map<Channel, EffectiveChannel>,
    source: ReminderSource,
    level: RenderLevel,
    heightScale: Float,
    notice: ListNotice,
    onClose: () -> Unit,
    modifier: Modifier,
) {
    val scope = rememberCoroutineScope()
    val lines = reminders.map { it.line(channels[it.channel]) }
    val none = stringResource(Res.string.reminders_none)
    SettingPanel(
        reminders, id = { it.id }, notice,
        onOk = { reminder ->
            val end = source.remove(listOf(reminder))
            scope.launch {
                notice.show(
                    if (end.await() == ReminderEnd.DONE) Said(Res.string.reminder_removed) { listOf(reminder.line(channels[reminder.channel]).title) } else Said(Res.string.reminder_not_removed),
                )
            }
        },
        onClose,
        spoken = { lines.getOrNull(it)?.spoken() ?: none },
    ) { PanelLines(stringResource(Res.string.reminders_title), lines.size, { lines.getOrNull(it) }, none, it, level, heightScale, asideWidth = 92.dp, modifier.width(440.dp).testTag(REMINDERS_TAG), TALL_LINE_HEIGHT) }
}

/** What there is to say of a reminder; [details] are those of its channel, null when the list lacks it. */
@Composable
private fun ShownReminder.line(details: EffectiveChannel?): PanelLine {
    val formats = LocalFormats.current
    val time = "${formats.date(start, DAY)} ${formats.time(start)}"
    val delete = stringResource(Res.string.hidden_items_delete)
    val known = channelName
    // It may be one for adults: neither its name nor what it shows.
    if (details == null && known == null) return PanelLine(time, stringResource(Res.string.reminders_unnamed), null, delete)
    val change = when (state) {
        ReminderState.KEPT -> null
        ReminderState.MOVED -> stringResource(Res.string.reminders_was_at, formats.time(wantedStart))
        ReminderState.REPLACED -> stringResource(Res.string.reminders_instead_of, wantedTitle.orEmpty())
        ReminderState.GONE -> stringResource(Res.string.reminder_gone)
    }
    val channel = if (details != null) "${details.number} · ${details.name}" else stringResource(Res.string.reminders_absent, known.orEmpty())
    return PanelLine(time, title ?: stringResource(Res.string.list_no_title), listOfNotNull(channel, change).joinToString(" · "), delete)
}

/** The day of the week and that of the month. */
private const val DAY = "EEEd"

internal const val REMINDERS_TAG = "reminders"
