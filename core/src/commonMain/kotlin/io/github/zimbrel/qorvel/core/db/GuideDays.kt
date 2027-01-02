package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.overlay.Channel
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest

/** A day of the calendar of the device, up to the [end] that the next one starts at: it has not always 24 hours. */
data class GuideDay(val start: Instant, val end: Instant) {
    operator fun contains(at: Instant): Boolean = at >= start && at < end
}

/** What a channel shows on [day], by time: the one on as it starts too, and the one that goes past its end. None where no guide tells anything of it, or where it [could not be read][isUnread]. */
data class DayProgrammes(val day: GuideDay, val programmes: List<ListedProgramme>, val isUnread: Boolean = false) {
    /** Whether the guide says nothing of what comes at [now], which is of this day: it covers no such channel, or stopped coming. */
    fun isBehind(now: Instant): Boolean = now in day && programmes.none { it.stop > now }

    /** These, then those of [later] that start once the last of these is over, and before the day is. */
    fun followedBy(later: List<ListedProgramme>): DayProgrammes {
        val ofDay = later.filter { it.stop > day.start && it.start < day.end }
        val last = programmes.maxOfOrNull { it.stop } ?: return copy(programmes = ofDay)
        return copy(programmes = programmes + ofDay.filter { it.start >= last })
    }
}

/**
 * What [channel] shows on each of [days], one at a time, as [GuideWindows.follow] reads it: from the guides kept alone. Those that are gone
 * through are not read, only the one that is stayed on, and the reading of one that is left is given up.
 */
fun GuideWindows.ofDays(channel: Channel, days: Flow<GuideDay>, language: String, standIns: Flow<Map<Channel, Channel>> = flowOf(emptyMap())): Flow<DayProgrammes> =
    follow(days.stayedOn().map { GuideWindow(listOf(channel), it.start, it.end) }, language, standIns).map { read ->
        val day = GuideDay(read.window.from, read.window.until)
        DayProgrammes(day, read.rows.single().filter { it.stop > day.start && it.start < day.end })
    }.distinctUntilChanged()

/**
 * These, and from when the guide says nothing of what comes at [time], be it while they are shown, those of the day it is completed by what
 * [later] tells, which is asked for from then on alone.
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun Flow<DayProgrammes>.completedBy(time: Flow<Instant>, later: () -> Flow<List<ListedProgramme>>): Flow<DayProgrammes> = flatMapLatest { read ->
    time.map { read.isBehind(it) }.distinctUntilChanged().flatMapLatest { isBehind -> if (isBehind) later().map(read::followedBy) else flowOf(read) }
}

/** The first at once. */
@OptIn(ExperimentalCoroutinesApi::class)
private fun Flow<GuideDay>.stayedOn(): Flow<GuideDay> = flow {
    var isFirst = true
    emitAll(
        distinctUntilChanged().transformLatest { day ->
            if (!isFirst) delay(STAYED_ON)
            isFirst = false
            emit(day)
        },
    )
}

/** Longer than between two repeats of a key held down. */
private val STAYED_ON = 150.milliseconds
