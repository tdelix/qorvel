package io.github.zimbrel.qorvel.ui.reminders

import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.ReminderEnd
import io.github.zimbrel.qorvel.core.db.ReminderState
import io.github.zimbrel.qorvel.core.db.ShownReminder
import io.github.zimbrel.qorvel.core.overlay.Channel
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow

/** Reminders kept in memory: every title is made up. */
internal class SampleReminders(vararg due: ShownReminder) {
    val all = MutableStateFlow(due.toList())
    val due = MutableStateFlow(due.toList())
    var end = ReminderEnd.DONE

    val source = ReminderSource(
        all, this.due,
        set = { channel, programme ->
            if (end == ReminderEnd.DONE) all.value += reminder(channel, programme)
            CompletableDeferred(end)
        },
        remove = { gone ->
            all.value -= gone.toSet()
            this.due.value -= gone.toSet()
            CompletableDeferred(ReminderEnd.DONE)
        },
    )

    companion object {
        fun reminder(channel: Channel, programme: ListedProgramme) =
            ShownReminder("${channel.key}@${programme.start}", channel, ReminderState.KEPT, programme.start, programme.stop, programme.title, programme.start, programme.stop, programme.title)

        fun onAir(channel: Channel, at: Instant, title: String = "La Grande Évasion du chat") = reminder(channel, ListedProgramme(at, at + 1.hours, title))
    }
}
