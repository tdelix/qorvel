package io.github.zimbrel.qorvel.core.resume

import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.overlay.ResumeTarget
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

/** What another device may be playing, whatever its clock says. */
class HeardElsewhereTest {
    private val clock = SettableClock()
    private val time = TestTimeSource()
    private val heard = HeardElsewhere(clock, time)
    private val movie = SharedRecord.Resume("me", ResumeTarget.Movie("source", "1"))

    private fun episode(key: String, series: String = "s") = SharedRecord.Resume("me", ResumeTarget.Episode("source", series, key))

    private fun at(ago: Duration) = (clock.instant - ago).toEpochMilliseconds()

    private fun stopped(at: Long, on: String? = "Bedroom") = MovieResume(5_000, 60_000, at, on)

    private fun after(wait: Duration) {
        clock.instant += wait
        time += wait
    }

    private fun mayPlay(record: SharedRecord.Resume, resume: MovieResume) = heard.playing(mapOf(record to resume)) != null

    @Test
    fun whatIsToldNowMayPlayForAMinuteWhateverTheClockOfTheDevice() {
        for (behind in listOf(8.minutes, Duration.ZERO, (-8).minutes)) {
            val date = at(behind)
            heard.stopped(movie, date, isNews = true)
            assertEquals(true, mayPlay(movie, stopped(date)), "$behind")
            after(59.seconds)
            assertEquals(true, mayPlay(movie, stopped(date)), "$behind")
            after(1.seconds)
            assertEquals(false, mayPlay(movie, stopped(date)), "$behind")
        }
    }

    /** What waited for this device to listen, or for the other one to have a network, is as old as it says. */
    @Test
    fun whatWasWaitingDoesNotPassForWhatPlays() {
        for ((ago, isNews) in listOf(8.minutes to false, 60.seconds to false, 40.minutes to true)) {
            heard.stopped(movie, at(ago), isNews)
            assertEquals(false, mayPlay(movie, stopped(at(ago))), "$ago")
        }
        heard.stopped(movie, at(20.seconds), isNews = false)
        assertEquals(true, mayPlay(movie, stopped(at(20.seconds))))
    }

    /** Nothing was heard since the app started: the date alone tells. */
    @Test
    fun whatWasNotHeardHasItsDate() {
        assertEquals(listOf(true, false), listOf(59.seconds, 60.seconds).map { mayPlay(movie, stopped(at(it))) })
        heard.stopped(movie, at(8.minutes), isNews = true)
        assertEquals(true, mayPlay(movie, stopped(at(0.seconds))), "another date than that heard")
        assertEquals(false, mayPlay(movie, stopped(at(8.minutes), on = null)), "this device")
    }

    @Test
    fun theAnswerHoldsForTheWholeSeriesUntilTheDeviceTellsAgain() {
        val (first, second) = at(50.seconds) to at(20.seconds)
        val told = mapOf(episode("1") to stopped(first), episode("2") to stopped(second), episode("3") to stopped(at(1.seconds), on = null))
        assertEquals(second, heard.playing(told)?.updatedAt)
        heard.answer(told)
        assertEquals(null, heard.playing(told))
        assertEquals(second, heard.playing(mapOf(episode("2", series = "t") to stopped(second)))?.updatedAt, "another series")
        val again = at(0.seconds)
        assertEquals(again, heard.playing(told + (episode("2") to stopped(again)))?.updatedAt)
    }
}
