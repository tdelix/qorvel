package io.github.zimbrel.qorvel.core.resume

import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.overlay.ResumePoint
import io.github.zimbrel.qorvel.core.overlay.ResumeTarget
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import kotlin.math.abs
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** Where another device stopped [record], heard of too late to go on from there. */
data class Missed(val record: SharedRecord.Resume, val resume: MovieResume)

/** Whether going on from [kept], which this device wrote since, leaves the place of this one behind: neither where [kept] is of another device, nor close to it. */
fun MovieResume.isLostTo(kept: MovieResume): Boolean = kept.stoppedOn == null && abs(kept.positionMs - positionMs) > ResumeRule.FLOOR_MS

/**
 * What the other devices of the household told while this app runs, for as long as it does: which of them may be playing now, and what the viewer
 * answered to it. The clocks of two devices are never alike: what one tells is dated here by [time], as it is heard. What was not heard so has its own date alone.
 */
class HeardElsewhere(private val clock: Clock, private val time: TimeSource = TimeSource.Monotonic) {
    private class Heard(val stoppedAt: Long, val since: TimeMark)

    private val heard = MutableStateFlow<Map<SharedRecord.Resume, Heard>>(emptyMap())

    /** What is played in a row, and the name of the device that plays it. */
    private data class Answer(val inARow: String, val device: String)

    /** The last date of each device that the viewer answered to: their clocks are not alike. */
    private val answered = MutableStateFlow<Map<Answer, Long>>(emptyMap())

    /** What was known as something was opened here: the last date of all, and that of each device by its name. */
    private class Known(val last: Long, val ofDevices: Map<String, Long>)

    /** What was opened here, by what is played in a row. */
    private val opened = MutableStateFlow<Map<String, Known>>(emptyMap())

    /** What was played to its end here, and when. */
    private val ended = MutableStateFlow<Map<SharedRecord.Resume, Long>>(emptyMap())
    private val missed = MutableStateFlow<Map<String, Missed>>(emptyMap())

    /**
     * A device told that it stopped [record] at [stoppedAt] of its own clock. [isNews] when it told it just now, as far as this one can say, rather than
     * while this one was not listening: only then may a date that is too old be that of a clock that is behind.
     */
    fun stopped(record: SharedRecord.Resume, stoppedAt: Long, isNews: Boolean) {
        val age = clock.now() - Instant.fromEpochMilliseconds(stoppedAt)
        val isLate = age >= if (isNews) CLOCKS_APART else STILL_PLAYING
        heard.update { if (isLate) it - record else it + (record to Heard(stoppedAt, time.markNow())) }
    }

    /** The latest of [resumes] that another device may be playing now, the viewer having answered to none as late of what it plays in a row; null when there is none. */
    fun playing(resumes: Map<SharedRecord.Resume, MovieResume>): MovieResume? {
        val now = clock.now().toEpochMilliseconds()
        return resumes.filter { (record, resume) ->
            val known = heard.value[record]?.takeIf { it.stoppedAt == resume.updatedAt }
            resume.updatedAt > (resume.stoppedOn?.let { answered.value[Answer(record.inARow, it)] } ?: Long.MIN_VALUE) &&
                if (known == null) resume.mayStillPlayElsewhere(now) else resume.stoppedOn != null && known.since.elapsedNow() < STILL_PLAYING
        }.values.maxByOrNull { it.updatedAt }
    }

    /** The viewer plays one of [resumes] here all the same: what was told of them so far is not asked about again. */
    fun answer(resumes: Map<SharedRecord.Resume, MovieResume>) = resumes.forEach { (record, resume) ->
        val of = Answer(record.inARow, resume.stoppedOn ?: return@forEach)
        answered.update { it + (of to maxOf(resume.updatedAt, it[of] ?: Long.MIN_VALUE)) }
    }

    /**
     * The viewer opens [record] here, [resumes] being all that is known of what is played in a row with it: what was [missed] before was there to be chosen. [late] is
     * where another device stopped it, when that was heard of after the viewer had chosen to have it play from elsewhere: it is [missed].
     */
    fun opened(record: SharedRecord.Resume, resumes: Map<SharedRecord.Resume, MovieResume>, late: MovieResume? = null) {
        val ofDevices = resumes.values.filter { it.stoppedOn != null }.groupBy { it.stoppedOn.orEmpty() }.mapValues { (_, its) -> its.maxOf(MovieResume::updatedAt) }
        opened.update { it + (record.inARow to Known(resumes.values.maxOfOrNull(MovieResume::updatedAt) ?: Long.MIN_VALUE, ofDevices)) }
        missed.update { if (late == null) it - record.inARow else it + (record.inARow to Missed(record, late)) }
    }

    /** [record] was played to its end here: where another device had stopped it before is of no use any more. */
    fun ended(record: SharedRecord.Resume) {
        ended.update { it + (record to clock.now().toEpochMilliseconds()) }
        forget(record)
    }

    private fun forget(record: SharedRecord.Resume) = missed.update { if (it[record.inARow]?.record == record) it - record.inARow else it }

    /**
     * Another device told that it stopped [record] there, or ended it for null, whether that is written here or what was played here since took its place. When it
     * comes after what was known of that device as it was [opened], it is kept as [missed]: the clocks being apart, the date of another one tells but what is far older.
     */
    fun told(record: SharedRecord.Resume, stop: ResumePoint?) {
        if (stop == null) return forget(record)
        val known = opened.value[record.inARow] ?: return
        val isOld = known.ofDevices[stop.deviceName]?.let { stop.stoppedAt <= it } == true || (known.last > 0 && stop.stoppedAt < known.last - CLOCKS_APART.inWholeMilliseconds)
        if (isOld || stop.stoppedAt <= (ended.value[record] ?: Long.MIN_VALUE)) return
        val told = Missed(record, MovieResume(stop.positionMs, stop.durationMs, stop.stoppedAt, stop.deviceName))
        missed.update { if ((it[record.inARow]?.resume?.updatedAt ?: Long.MIN_VALUE) > stop.stoppedAt) it else it + (record.inARow to told) }
    }

    /**
     * Where another device last stopped what is played in a row with [record], when that was heard of only once it was opened here, then each time it changes: the
     * viewer went on from an older place, and is to be told of this one. For as long as the app runs.
     */
    fun missed(record: SharedRecord.Resume): Flow<Missed?> = missed.map { it[record.inARow] }.distinctUntilChanged()

    /** The movie, or the series whichever its episode: a device goes on from one to the next. */
    private val SharedRecord.Resume.inARow: String
        get() = (target as? ResumeTarget.Episode)?.let { SharedRecord.SeriesWatched(profileId, it.sourceId, it.series).encode() } ?: encode()

    private companion object {
        val STILL_PLAYING = STILL_PLAYING_MS.milliseconds

        /** How old what is told just now may look, by the clock of the device that tells it. */
        val CLOCKS_APART = 11.minutes
    }
}
