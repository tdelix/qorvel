package io.github.zimbrel.qorvel.tv.reminders

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.ReminderEnd
import io.github.zimbrel.qorvel.core.db.ReminderState
import io.github.zimbrel.qorvel.core.db.ShownReminder
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.list_no_title
import io.github.zimbrel.qorvel.resources.reminder_failed
import io.github.zimbrel.qorvel.resources.reminder_removed
import io.github.zimbrel.qorvel.resources.reminder_set
import io.github.zimbrel.qorvel.resources.reminder_wrong_time
import io.github.zimbrel.qorvel.tv.channels.ListNotice
import io.github.zimbrel.qorvel.tv.channels.Said
import io.github.zimbrel.qorvel.tv.guide.hours
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

/** The reminders over a screen of programmes: which of them have one, and the key that sets it or takes it off, which [notice] tells in the place of the help. */
@Stable
internal class ScreenReminders(
    listed: State<List<ShownReminder>>,
    private val source: ReminderSource,
    private val scope: CoroutineScope,
    private val notice: ListNotice,
    private val now: State<Instant>,
) {
    // Several: one that moved may join another.
    private val byProgramme by derivedStateOf { listed.value.groupBy { it.channel to it.start } }
    private val goneByChannel by derivedStateOf { listed.value.filter { it.state == ReminderState.GONE }.groupBy { it.channel } }

    /** What became of the programme [channel] shows from [start] on since its reminder was set, null without one. */
    fun stateOf(channel: Channel, start: Instant): ReminderState? = byProgramme[channel to start]?.first()?.state

    /** The programmes of [channel] that have a reminder and that its guide lost. */
    fun goneFrom(channel: Channel): List<ListedProgramme> = goneByChannel[channel].orEmpty().map { ListedProgramme(it.start, it.stop, it.title) }

    /** Sets the reminder of [programme], or takes it off where it has one. */
    fun toggle(channel: Channel, programme: ListedProgramme) {
        val had = byProgramme[channel to programme.start]
        // Asked for here: a screen left at once would never start it.
        val end = if (had == null) source.set(channel, programme) else source.remove(had)
        scope.launch {
            when (end.await()) {
                ReminderEnd.WRONG_TIME -> notice.show(Said(Res.string.reminder_wrong_time), isInHelp = true)
                ReminderEnd.FAILED -> notice.show(Said(Res.string.reminder_failed), isInHelp = true)
                ReminderEnd.DONE -> if (had == null) {
                    notice.show(Said(Res.string.reminder_set) { listOf(programme.name(), LocalFormats.current.hours(programme, now)) }, isLong = true, isInHelp = true)
                } else {
                    notice.show(Said(Res.string.reminder_removed) { listOf(programme.name()) }, isInHelp = true)
                }
            }
        }
    }
}

@Composable
private fun ListedProgramme.name() = title ?: stringResource(Res.string.list_no_title)

/** Those of [source], their titles in [language], for as long as the screen is there. */
@Composable
internal fun rememberReminders(source: ReminderSource, language: String, notice: ListNotice, now: State<Instant>): ScreenReminders {
    val listed = produceState(emptyList<ShownReminder>(), source, language) { source.all(language).collect { value = it } }
    val scope = rememberCoroutineScope()
    return remember(source, listed, notice, now) { ScreenReminders(listed, source, scope, notice, now) }
}
