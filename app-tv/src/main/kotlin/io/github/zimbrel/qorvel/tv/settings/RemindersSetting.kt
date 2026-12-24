package io.github.zimbrel.qorvel.tv.settings

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
import io.github.zimbrel.qorvel.resources.reminder_failed
import io.github.zimbrel.qorvel.resources.reminder_gone
import io.github.zimbrel.qorvel.resources.reminder_not_removed
import io.github.zimbrel.qorvel.resources.reminders_absent
import io.github.zimbrel.qorvel.resources.reminders_deleted
import io.github.zimbrel.qorvel.resources.reminders_instead_of
import io.github.zimbrel.qorvel.resources.reminders_none
import io.github.zimbrel.qorvel.resources.reminders_title
import io.github.zimbrel.qorvel.resources.reminders_undo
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
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The reminders of the profile over the settings, those no other screen shows any more among them: OK takes off the selected one, whose line
 * stays struck out until the remote leaves it, and OK there sets it again as it was.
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
    var held by remember { mutableStateOf<HeldReminder?>(null) }
    val shown = held.among(reminders)
    val gone = held?.takeIf { it.isGone }?.reminder?.id
    val lines = shown.map { if (it.id == gone) it.line(channels[it.channel]).struck() else it.line(channels[it.channel]) }
    val none = stringResource(Res.string.reminders_none)
    // Written at once; [undone] is what the line comes back to if that fails, the remote being on it still.
    fun change(end: Deferred<ReminderEnd>, now: HeldReminder, undone: HeldReminder?, failure: StringResource) {
        held = now
        scope.launch {
            if (end.await() == ReminderEnd.DONE) return@launch
            if (held === now) held = undone
            notice.show(Said(failure))
        }
    }
    SettingPanel(
        shown, id = { it.id }, notice,
        onOk = { reminder ->
            val on = held?.takeIf { it.reminder.id == reminder.id }
            if (on?.isGone == true) change(source.restore(on.reminder), HeldReminder(on.reminder, on.index, isGone = false), undone = on, Res.string.reminder_failed)
            else change(source.remove(listOf(reminder)), HeldReminder(reminder, on?.index ?: shown.indexOf(reminder), isGone = true), undone = null, Res.string.reminder_not_removed)
        },
        onClose,
        spoken = { lines.getOrNull(it)?.spoken() ?: none },
        onMove = { if (it?.id != held?.reminder?.id) held = null },
    ) { PanelLines(stringResource(Res.string.reminders_title), lines.size, { lines.getOrNull(it) }, none, it, level, heightScale, asideWidth = 92.dp, modifier.width(440.dp).testTag(REMINDERS_TAG), TALL_LINE_HEIGHT) }
}

/** The [reminder] OK took off, or set again if not [isGone]: its line stays at [index] as long as the remote is on it, whatever is read meanwhile. */
private class HeldReminder(val reminder: ShownReminder, val index: Int, val isGone: Boolean)

/** [reminders] with this one at its place. */
private fun HeldReminder?.among(reminders: List<ShownReminder>): List<ShownReminder> {
    if (this == null) return reminders
    val others = reminders.filter { it.id != reminder.id }
    return others.toMutableList().apply { add(index.coerceIn(0, size), reminder) }
}

@Composable
private fun PanelLine.struck() = PanelLine(aside, title, stringResource(Res.string.reminders_deleted), stringResource(Res.string.reminders_undo), isStruck = true)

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
