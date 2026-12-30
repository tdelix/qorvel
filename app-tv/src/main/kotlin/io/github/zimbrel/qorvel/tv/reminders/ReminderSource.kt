package io.github.zimbrel.qorvel.tv.reminders

import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.ReminderEnd
import io.github.zimbrel.qorvel.core.db.ShownReminder
import io.github.zimbrel.qorvel.core.overlay.Channel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** The reminders of one profile, as the screens show and change them. Each change goes on whatever becomes of the screen. */
class ReminderSource(
    /** All of them, their titles in a language (BCP 47), then each time they change. */
    val all: (language: String) -> Flow<List<ShownReminder>>,
    val set: (channel: Channel, programme: ListedProgramme) -> Deferred<ReminderEnd>,
    val remove: (List<ShownReminder>) -> Deferred<ReminderEnd>,
    /** Those whose programme is on, as [all] gives them. */
    val due: (language: String) -> Flow<List<ShownReminder>> = { flowOf(emptyList()) },
    /** Sets one that [remove] took off again, as it was. */
    val restore: (ShownReminder) -> Deferred<ReminderEnd> = { CompletableDeferred(ReminderEnd.FAILED) },
) {
    companion object {
        /** Where none can be set. */
        val NONE = ReminderSource({ flowOf(emptyList()) }, { _, _ -> CompletableDeferred(ReminderEnd.FAILED) }, { CompletableDeferred(ReminderEnd.FAILED) })
    }
}
