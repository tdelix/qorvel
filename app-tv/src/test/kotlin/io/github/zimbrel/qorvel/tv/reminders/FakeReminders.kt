package io.github.zimbrel.qorvel.tv.reminders

import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.ReminderEnd
import io.github.zimbrel.qorvel.core.db.ReminderState
import io.github.zimbrel.qorvel.core.db.ShownReminder
import io.github.zimbrel.qorvel.core.overlay.Channel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal fun reminderOf(channel: Channel, programme: ListedProgramme, state: ReminderState = ReminderState.KEPT) = ShownReminder(
    "${channel.key} ${programme.start}", channel, state, programme.start, programme.stop, programme.title, wantedStart = programme.start, wantedStop = programme.stop, wantedTitle = programme.title,
)

/** The reminders of a profile, in memory; [end] is how the next changes end. */
internal class FakeReminders(vararg first: ShownReminder) {
    val all = MutableStateFlow(first.toList())
    val due = MutableStateFlow(emptyList<ShownReminder>())
    var end = ReminderEnd.DONE

    /** What was changed. */
    val written = mutableListOf<String>()

    val source = ReminderSource(
        all = { all },
        set = { channel, programme ->
            written += "set ${channel.key} ${programme.title}"
            if (end == ReminderEnd.DONE) all.update { it + reminderOf(channel, programme) }
            CompletableDeferred(end)
        },
        remove = { gone ->
            written += gone.map { "remove ${it.channel.key} ${it.title}" }
            if (end == ReminderEnd.DONE) all.update { it - gone.toSet() }
            if (end == ReminderEnd.DONE) due.update { it - gone.toSet() }
            CompletableDeferred(end)
        },
        due = { due },
        restore = { gone ->
            written += "restore ${gone.channel.key} ${gone.title}"
            if (end == ReminderEnd.DONE) all.update { it + gone }
            CompletableDeferred(end)
        },
    )
}
