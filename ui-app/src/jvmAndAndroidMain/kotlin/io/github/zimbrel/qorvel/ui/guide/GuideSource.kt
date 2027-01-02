package io.github.zimbrel.qorvel.ui.guide

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.catchup.canReplay
import io.github.zimbrel.qorvel.core.catchup.replayFrom
import io.github.zimbrel.qorvel.core.db.GuideRows
import io.github.zimbrel.qorvel.core.db.GuideWindow
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.ShownProgramme
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.EffectiveList
import io.github.zimbrel.qorvel.ui.AppData
import io.github.zimbrel.qorvel.ui.reminders.ReminderSource
import java.util.Locale
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onStart

/** What the guide reads: the channels in groups, what a window of the grid holds, and all that is known of one programme. Nothing of it asks a provider. */
class GuideSource(
    val list: (ListGrouping) -> Flow<EffectiveList?>,
    val windows: (shown: Flow<GuideWindow>) -> Flow<GuideRows>,
    val programme: suspend (channel: Channel, start: Instant) -> ShownProgramme?,
    /** The time it is, again every few seconds as long as the app is in front. */
    val now: Flow<Instant>,
    val clock: Clock,
    val reminders: ReminderSource = ReminderSource.NONE,
) {
    /** [list] with the channels watched last, in their order as it opens, for the screen of the guide. */
    constructor(
        data: AppData, language: String = Locale.getDefault().language,
        list: (ListGrouping) -> Flow<EffectiveList?> = { grouping -> data.listWithRecent(grouping).onStart { data.readRecentAgain() } },
    ) : this(
        list = list,
        windows = { shown -> data.guideWindows(shown, language) },
        programme = { channel, start -> data.programme(channel, start, language) },
        now = data.time(),
        clock = data.clock,
        reminders = ReminderSource(data, language),
    )
}

/** What a programme is at a time: over, over but to be seen again, on air, or to come. */
internal enum class ProgrammeKind { OVER, REPLAYABLE, ON_AIR, TO_COME }

/** What [programme] is at [now], on a channel of which [details] are known. */
internal fun kindOf(programme: ListedProgramme, details: EffectiveChannel?, now: Instant): ProgrammeKind = kindOf(programme, details?.hasReplay == true, details?.replayDays, now)

/** The same, on a channel whose replay is known alone. */
internal fun kindOf(programme: ListedProgramme, hasReplay: Boolean, replayDays: Int?, now: Instant): ProgrammeKind = when {
    programme.start > now -> ProgrammeKind.TO_COME
    programme.stop > now -> ProgrammeKind.ON_AIR
    canReplay(programme.start, programme.stop, replayFrom(hasReplay, replayDays, now), now) -> ProgrammeKind.REPLAYABLE
    else -> ProgrammeKind.OVER
}

/**
 * The programmes of the lines on the screen, read a window at a time and never more often than [EVERY], however fast the grid is moved: a
 * window that another follows at once is skipped. What was read last is kept, to be shown at once when its line comes back.
 */
@Stable
internal class GuideLines(private val windows: (Flow<GuideWindow>) -> Flow<GuideRows>) {
    private val wanted = MutableStateFlow<GuideWindow?>(null)
    private var read by mutableStateOf(emptyMap<Channel, List<ListedProgramme>>())
    private var last by mutableStateOf<GuideWindow?>(null)

    /** What the screen shows now. */
    fun want(window: GuideWindow) {
        if (window.channels.isNotEmpty()) wanted.value = window
    }

    /** Reads what is [want]ed, until cancelled. */
    suspend fun run() {
        val steady = flow {
            wanted.filterNotNull().collect {
                emit(it)
                delay(EVERY)
            }
        }
        windows(steady).collect { rows ->
            val latest = rows.window.channels.zip(rows.rows) { channel, programmes -> channel to programmes.apart() }.toMap()
            val before = read
            val kept = before.entries.filter { it.key !in latest }.takeLast((KEPT - latest.size).coerceAtLeast(0))
            // A line that did not change stays the same object: nothing of it is composed again.
            last = rows.window
            read = kept.associate { it.toPair() } + latest.mapValues { (channel, programmes) -> before[channel]?.takeIf { it == programmes } ?: programmes }
        }
    }

    /** What was read of the guide of [channel], null as long as nothing was; empty when no guide covers it. */
    fun of(channel: Channel): List<ListedProgramme>? = read[channel]

    /** Whether what was read last tells all that [channels] show between [from] and [until]. */
    fun hasRead(channels: List<Channel>, from: Instant, until: Instant): Boolean = last?.let { it.from <= from && it.until >= until && it.channels.containsAll(channels) } == true

    /** What [channel] shows at [now], null where nothing is known of it. */
    fun onAir(channel: Channel, now: Instant): ListedProgramme? = read[channel]?.firstOrNull { it.start <= now && now < it.stop }

    private companion object {
        val EVERY = 60.milliseconds

        /** Several screens of lines. */
        const val KEPT = 96

        /** Each up to the next one where they overlap: one alone is on at a time. */
        fun List<ListedProgramme>.apart(): List<ListedProgramme> = mapIndexed { index, programme ->
            val next = getOrNull(index + 1)?.start
            if (next != null && next < programme.stop) programme.copy(stop = next) else programme
        }
    }
}
