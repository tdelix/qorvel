package io.github.zimbrel.qorvel.tv.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource

/** What is told of the time a film takes to open, by what its player asks for. */
class FilmOpeningsTest {
    private val time = TestTimeSource()
    private val films = FilmOpenings(time)

    private fun choose(): FilmOpeningWatch {
        films.chosen()
        return checkNotNull(films.begin()) { "the film just chosen is not followed" }
    }

    private fun after(ms: Long, what: () -> Unit) {
        time += ms.milliseconds
        what()
    }

    /** Asked for after [waitMs], through as many [requests], answered after [answerMs]. */
    private fun FilmOpeningWatch.part(waitMs: Long, answerMs: Long, requests: Int = 1) {
        after(waitMs) { asked() }
        repeat(requests) { sent() }
        after(answerMs) { answered() }
    }

    @Test
    fun anIndexAtTheEndIsToldApartFromTheBeginningAndFromTheReturn() {
        val watch = choose()
        watch.part(waitMs = 100, answerMs = 600, requests = 2)
        watch.part(waitMs = 20, answerMs = 300)
        after(40) { watch.known(FilmKind.MKV) }
        watch.part(waitMs = 10, answerMs = 300)
        after(200) { watch.shown() }
        assertEquals(FilmOpening(FilmKind.MKV, beforeNetworkMs = 100, beginningMs = 620, indexMs = 340, returnMs = 310, pictureMs = 200, requests = 4), films.last.value)
    }

    @Test
    fun anIndexAtTheBeginningIsAPartOfIt() {
        val watch = choose()
        watch.part(waitMs = 100, answerMs = 300)
        after(400) { watch.known(FilmKind.MP4) }
        after(50) { watch.shown() }
        assertEquals(FilmOpening(FilmKind.MP4, beforeNetworkMs = 100, beginningMs = 700, indexMs = null, returnMs = null, pictureMs = 50, requests = 1), films.last.value)
    }

    /** What was kept of it tells it before anything is asked for. */
    @Test
    fun aFilmOpenedAgainHasNoIndexToAskFor() {
        val watch = choose()
        after(30) { watch.known(FilmKind.MP4) }
        watch.part(waitMs = 10, answerMs = 300)
        after(60) { watch.shown() }
        assertEquals(FilmOpening(FilmKind.MP4, beforeNetworkMs = 40, beginningMs = 300, indexMs = null, returnMs = null, pictureMs = 60, requests = 1), films.last.value)
    }

    @Test
    fun aPartGivenUpBeforeItsAnswerCountsAsARequestAlone() {
        val watch = choose()
        watch.part(waitMs = 100, answerMs = 300)
        after(0) { watch.known(FilmKind.MP4) }
        after(10) { watch.asked() }
        watch.sent()
        watch.part(waitMs = 50, answerMs = 200)
        after(20) { watch.shown() }
        assertEquals(FilmOpening(FilmKind.MP4, beforeNetworkMs = 100, beginningMs = 300, indexMs = null, returnMs = 260, pictureMs = 20, requests = 3), films.last.value)
    }

    /** Its server let the first request drop: that wait is not the app's. */
    @Test
    fun aFirstRequestAskedAgainIsAPartOfTheBeginning() {
        val watch = choose()
        after(100) { watch.asked() }
        watch.sent()
        watch.part(waitMs = 10_000, answerMs = 300)
        watch.known(FilmKind.MP4)
        after(20) { watch.shown() }
        assertEquals(FilmOpening(FilmKind.MP4, beforeNetworkMs = 100, beginningMs = 10_300, indexMs = null, returnMs = null, pictureMs = 20, requests = 2), films.last.value)
    }

    @Test
    fun whatFollowsTheFirstPictureChangesNothing() {
        val watch = choose()
        watch.part(waitMs = 10, answerMs = 10)
        watch.known(FilmKind.TS)
        watch.shown()
        val told = films.last.value
        assertEquals(1, told?.requests)
        watch.part(waitMs = 10, answerMs = 10)
        watch.shown()
        assertEquals(told, films.last.value)
    }

    /** Asked for again after a failure, or as the app comes back in front: nobody waited for it from its choice. */
    @Test
    fun aFilmIsFollowedOncePerChoice() {
        assertNull("none was chosen", films.begin())
        choose()
        assertNull("opened again", films.begin())
    }

    @Test
    fun anotherChoiceForgetsTheOneBeforeWhichTellsNothingMore() {
        val first = choose()
        first.part(waitMs = 10, answerMs = 10)
        first.known(FilmKind.MKV)
        val second = choose()
        first.shown()
        assertNull(films.last.value)
        second.part(waitMs = 30, answerMs = 10)
        second.known(FilmKind.MP4)
        second.shown()
        assertEquals(FilmKind.MP4, films.last.value?.kind)
        films.chosen()
        assertNull("the next one is not there yet", films.last.value)
    }
}
