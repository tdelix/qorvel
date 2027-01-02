package io.github.zimbrel.qorvel.ui.reminders

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.db.ReminderEnd
import io.github.zimbrel.qorvel.core.db.ReminderState
import io.github.zimbrel.qorvel.core.db.ShownReminder
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.EffectiveList
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.list_no_title
import io.github.zimbrel.qorvel.resources.organize_undo_action
import io.github.zimbrel.qorvel.resources.profiles_delete
import io.github.zimbrel.qorvel.resources.reminder_failed
import io.github.zimbrel.qorvel.resources.reminder_gone
import io.github.zimbrel.qorvel.resources.reminder_not_removed
import io.github.zimbrel.qorvel.resources.reminders_absent
import io.github.zimbrel.qorvel.resources.reminders_deleted
import io.github.zimbrel.qorvel.resources.reminders_instead_of
import io.github.zimbrel.qorvel.resources.reminders_none
import io.github.zimbrel.qorvel.resources.reminders_title
import io.github.zimbrel.qorvel.resources.reminders_unnamed
import io.github.zimbrel.qorvel.resources.reminders_was_at
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.BackLabel
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.LocalUiFormats
import io.github.zimbrel.qorvel.ui.lineOf
import io.github.zimbrel.qorvel.ui.live.ToldLine
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.providerName
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The reminders of the profile, those no other screen shows any more among them: a touch takes one off, whose line stays struck out until
 * another one is touched, and a touch there sets it again as it was.
 *
 * @param list that of the profile, by which a reminder is named.
 */
@Composable
internal fun RemindersPage(source: ReminderSource, list: () -> Flow<EffectiveList?>, onClose: () -> Unit, modifier: Modifier = Modifier) = Column(modifier.fillMaxSize()) {
    val all by produceState<List<ShownReminder>?>(null, source) { source.all.collect { value = it } }
    val channels by produceState<EffectiveList?>(null, source) { list().collect { value = it } }
    val scope = rememberCoroutineScope()
    var held by remember(source) { mutableStateOf<HeldReminder?>(null) }
    var failure by remember(source) { mutableStateOf<StringResource?>(null) }

    // Written at once; [undone] is what the line comes back to if that fails, being the last one touched still.
    fun change(end: Deferred<ReminderEnd>, now: HeldReminder, undone: HeldReminder?, failed: StringResource) {
        held = now
        failure = null
        scope.launch {
            if (end.await() == ReminderEnd.DONE) return@launch
            if (held === now) held = undone
            failure = failed
        }
    }

    Box(Modifier.padding(horizontal = 16.dp).heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClose), Alignment.CenterStart) { BackLabel() }
    BasicText(
        stringResource(Res.string.reminders_title), Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() }, style = text(22, CadranColors.Text, FontWeight.ExtraBold),
    )
    val shown = all?.let(held::among)
    LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
        if (shown?.isEmpty() == true) item { BasicText(stringResource(Res.string.reminders_none), Modifier.padding(16.dp), style = text(15, CadranColors.TextSecondary)) }
        // One is not said to be absent from a list that is not read yet.
        val read = channels ?: return@LazyColumn
        items(shown.orEmpty(), key = { it.id }) { reminder ->
            val on = held?.takeIf { it.reminder.id == reminder.id }
            ReminderLine(reminder, read.lineOf(reminder.channel)?.let(read.channels::get), isGone = on?.isGone == true) {
                if (on?.isGone == true) change(source.restore(on.reminder), HeldReminder(on.reminder, on.ahead, isGone = false), undone = on, Res.string.reminder_failed)
                else change(source.remove(listOf(reminder)), HeldReminder(reminder, on?.ahead ?: shown.orEmpty().takeWhile { it.id != reminder.id }.mapTo(HashSet()) { it.id }, isGone = true), undone = null, Res.string.reminder_not_removed)
            }
        }
    }
    failure?.let { ToldLine(stringResource(it), onUndo = null) }
}

/** The [reminder] that was taken off last, or set again if not [isGone]: its line stays right after those [ahead] of it until another one is touched, whichever of them are gone meanwhile. */
private class HeldReminder(val reminder: ShownReminder, val ahead: Set<String>, val isGone: Boolean)

/** [reminders] with this one at its place. */
private fun HeldReminder?.among(reminders: List<ShownReminder>): List<ShownReminder> {
    if (this == null) return reminders
    val others = reminders.filter { it.id != reminder.id }
    return others.toMutableList().apply { add(others.indexOfLast { it.id in ahead } + 1, reminder) }
}

/** What there is to say of [reminder]; [details] are those of its channel, null when the list lacks it. */
@Composable
internal fun ReminderLine(reminder: ShownReminder, details: EffectiveChannel?, isGone: Boolean, onTouch: () -> Unit) {
    val formats = LocalUiFormats.current
    val known = reminder.channelName
    // It may be one for adults: neither its name nor what it shows.
    val isUnnamed = details == null && known == null
    val title = if (isUnnamed) stringResource(Res.string.reminders_unnamed) else providerName(reminder.title ?: stringResource(Res.string.list_no_title))
    val channel = if (details != null) details.numberedTitle() else if (known != null) stringResource(Res.string.reminders_absent, providerName(known)) else null
    val change = when (reminder.state) {
        ReminderState.KEPT -> null
        ReminderState.MOVED -> stringResource(Res.string.reminders_was_at, formats.time(reminder.wantedStart))
        ReminderState.REPLACED -> stringResource(Res.string.reminders_instead_of, reminder.wantedTitle.orEmpty())
        ReminderState.GONE -> stringResource(Res.string.reminder_gone)
    }.takeUnless { isUnnamed || isGone }
    val said = @Composable { modifier: Modifier, titleLines: Int ->
        Column(modifier) {
            BasicText(
                title, style = text(15, if (isGone) CadranColors.TextSecondary else CadranColors.Text, FontWeight.Bold).copy(textDecoration = if (isGone) TextDecoration.LineThrough else null),
                maxLines = titleLines, overflow = TextOverflow.Ellipsis,
            )
            if (isGone) BasicText(stringResource(Res.string.reminders_deleted), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = text(13, CadranColors.TextSecondary))
            else BasicText(listOfNotNull("${formats.shortDay(reminder.start)} ${formats.time(reminder.start)}", channel).joinToString(" · "), style = text(13, CadranColors.TextSecondary))
            change?.let { BasicText(providerName(it), style = text(13, LocalUiAppColors.current.accent)) }
        }
    }
    val action = @Composable { modifier: Modifier ->
        BasicText(stringResource(if (isGone) Res.string.organize_undo_action else Res.string.profiles_delete), modifier, style = text(13, LocalUiAppColors.current.accent, FontWeight.Bold))
    }
    BoxWithConstraints(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClick = onTouch).padding(horizontal = 16.dp, vertical = 6.dp), Alignment.CenterStart) {
        // Under a large text rather than beside it: the title would be cut.
        if (maxWidth / LocalDensity.current.fontScale < BESIDE_FROM) Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
            said(Modifier, Int.MAX_VALUE)
            action(Modifier.align(Alignment.End))
        } else Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            said(Modifier.weight(1f), 2)
            action(Modifier)
        }
    }
}

/** How wide a line is, in texts of the usual size, for what it does to stand beside what it says. */
private val BESIDE_FROM = 220.dp
