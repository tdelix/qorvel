package io.github.zimbrel.qorvel.ui.reminders

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.ReminderEnd
import io.github.zimbrel.qorvel.core.db.ShownReminder
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.ui.AppData
import java.util.Locale
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch

/** The reminders of the profile in use, as the screens show and change them. A change asked for is made whatever becomes of the screen. */
class ReminderSource(
    /** All of them, then each time they change. */
    val all: Flow<List<ShownReminder>>,
    /** Those whose programme is on, as [all] gives them; looked for while the app is in front, and only then. */
    val due: Flow<List<ShownReminder>>,
    val set: (Channel, ListedProgramme) -> Deferred<ReminderEnd>,
    val remove: (List<ShownReminder>) -> Deferred<ReminderEnd>,
    /** Sets again one just taken off, as it was. */
    val restore: (ShownReminder) -> Deferred<ReminderEnd> = { CompletableDeferred(ReminderEnd.FAILED) },
) {
    constructor(data: AppData, language: String = Locale.getDefault().language) : this(
        all = data.reminders(language),
        due = data.dueReminders(language),
        set = data::remind,
        remove = data::forgetReminders,
        restore = data::restoreReminder,
    )

    companion object {
        /** Where none can be set. */
        val NONE = ReminderSource(emptyFlow(), emptyFlow(), { _, _ -> CompletableDeferred(ReminderEnd.FAILED) }, { CompletableDeferred(ReminderEnd.FAILED) })
    }
}

/** What setting or removing the reminder of the programme [channel] shows from [start] on came to. */
internal data class ReminderAnswer(val channel: Channel, val start: Instant, val wasSet: Boolean, val end: ReminderEnd)

/** The reminders over the programmes of a screen: which of them have one, and the touch that sets it or takes it off. */
@Stable
internal class ProgrammeReminders(listed: State<List<ShownReminder>>, private val source: ReminderSource, private val scope: CoroutineScope) {
    // Several: one that moved may join another.
    private val byProgramme by derivedStateOf { listed.value.groupBy { it.channel to it.start } }

    /** What the last touch came to. */
    var answer by mutableStateOf<ReminderAnswer?>(null)
        private set

    fun isSet(channel: Channel, start: Instant): Boolean = (channel to start) in byProgramme

    /** Sets the reminder of [programme], or takes it off where it has one. */
    fun toggle(channel: Channel, programme: ListedProgramme) {
        val had = byProgramme[channel to programme.start]
        // Asked for here: a screen left at once would never start it.
        val end = if (had == null) source.set(channel, programme) else source.remove(had)
        scope.launch { answer = ReminderAnswer(channel, programme.start, wasSet = had == null, end.await()) }
    }
}

@Composable
internal fun rememberProgrammeReminders(source: ReminderSource): ProgrammeReminders {
    val listed = produceState(emptyList<ShownReminder>(), source) { source.all.collect { value = it } }
    val scope = rememberCoroutineScope()
    return remember(source, listed) { ProgrammeReminders(listed, source, scope) }
}
