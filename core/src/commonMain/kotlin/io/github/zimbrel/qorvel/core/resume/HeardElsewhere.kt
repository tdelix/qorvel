package io.github.zimbrel.qorvel.core.resume

import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.overlay.ResumeTarget
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * What the other devices of the household told while this app runs, for as long as it does: which of them may be playing now, and what the viewer
 * answered to it. The clocks of two devices are never alike: what one tells is dated here by [time], as it is heard. What was not heard so has its own date alone.
 */
class HeardElsewhere(private val clock: Clock, private val time: TimeSource = TimeSource.Monotonic) {
    private class Heard(val stoppedAt: Long, val since: TimeMark)

    private val heard = MutableStateFlow<Map<SharedRecord.Resume, Heard>>(emptyMap())

    /** By what one device plays in a row, the last date that the viewer answered to. */
    private val answered = MutableStateFlow<Map<String, Long>>(emptyMap())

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
            resume.updatedAt > (answered.value[record.inARow] ?: Long.MIN_VALUE) &&
                if (known == null) resume.mayStillPlayElsewhere(now) else resume.stoppedOn != null && known.since.elapsedNow() < STILL_PLAYING
        }.values.maxByOrNull { it.updatedAt }
    }

    /** The viewer plays one of [resumes] here all the same: what was told of them so far is not asked about again. */
    fun answer(resumes: Map<SharedRecord.Resume, MovieResume>) = resumes.filterValues { it.stoppedOn != null }.forEach { (record, resume) ->
        answered.update { it + (record.inARow to maxOf(resume.updatedAt, it[record.inARow] ?: Long.MIN_VALUE)) }
    }

    /** The movie, or the series whichever its episode: a device goes on from one to the next. */
    private val SharedRecord.Resume.inARow: String
        get() = (target as? ResumeTarget.Episode)?.let { SharedRecord.SeriesWatched(profileId, it.sourceId, it.series).encode() } ?: encode()

    private companion object {
        val STILL_PLAYING = STILL_PLAYING_MS.milliseconds

        /** How old what is told just now may look, by the clock of the device that tells it. */
        val CLOCKS_APART = 11.minutes
    }
}
