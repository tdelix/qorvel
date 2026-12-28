package io.github.zimbrel.qorvel.tv.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FilmPlacesTest {
    /** A key picture every ten, the one between in the same place, and others between those. */
    private fun loaded(untilUs: Long) = FilmPlaces().apply {
        for (at in 0..untilUs) loaded(at, if (at % 5 == 0L) 1_000 + at / 10 * 100 else null)
    }

    @Test
    fun whatIsLoadedLeadsUpToItsLastPicture() {
        assertFalse(FilmPlaces().leadsTo(0))
        assertNull(FilmPlaces().before(0))
        val places = loaded(34)
        assertTrue(places.leadsTo(34))
        assertFalse(places.leadsTo(35))
        assertEquals(listOf(1_000L, 1_000L, 1_100L, 1_300L, 1_300L), listOf(0L, 9, 10, 30, 34).map(places::before))
    }

    /** Its first picture may come a little after its beginning. */
    @Test
    fun whatIsBeforeTheFirstPictureStartsFromIt() {
        val places = FilmPlaces()
        places.loaded(5, null)
        assertFalse("nothing to start from", places.leadsTo(0))
        places.loaded(20, 700)
        assertTrue(places.leadsTo(0))
        assertEquals(700L, places.before(0))
    }

    @Test
    fun whatIsLoadedAgainAfterAMoveBackChangesNothing() {
        val places = loaded(34)
        places.loaded(10, 1_100)
        places.loaded(12, null)
        assertTrue(places.leadsTo(34))
        assertEquals(1_300L, places.before(34))
        places.loaded(40, 1_400)
        assertEquals(1_300L, places.before(39))
        assertEquals(1_400L, places.before(40))
    }

    @Test
    fun theIndexLeadsAnywhereAndIsLearntOnce() {
        val places = loaded(34)
        assertFalse("empty", places.indexed(emptyList()))
        assertFalse(places.isWhole)
        assertTrue(places.indexed(listOf(50L to 9_000L, 0L to 1_000L)))
        assertTrue(places.isWhole)
        assertTrue(places.leadsTo(1_000_000))
        assertEquals(listOf(1_000L, 1_000L, 9_000L), listOf(0L, 49, 1_000).map(places::before))
        places.loaded(60, 10_000)
        assertEquals(9_000L, places.before(60))
    }

    @Test
    fun whatIsLearntIsToldOnceAndGoesOnFromThere() {
        assertNull(FilmPlaces().news())
        val places = loaded(34)
        val known = checkNotNull(places.news())
        assertEquals(34L, known.untilUs)
        assertFalse(known.isWhole)
        assertNull(places.news())
        val next = FilmPlaces().apply { restore(known) }
        assertTrue(next.leadsTo(34))
        assertNull("nothing new", next.news())
        for (at in 35L..200) next.loaded(at, if (at % 10 == 0L) 1_000 + at * 10 else null)
        assertEquals(3_000L, next.before(200))
        assertNotNull(next.news())
        next.indexIsBad()
        next.forget()
        assertFalse("that of another file", next.isIndexBad)
        assertFalse(next.leadsTo(0))
        assertNull(next.news())
    }

    /** What plays on without a picture to start from is still seen to be there. */
    @Test
    fun whatIsSeenWithoutANewPlaceIsNewsOnlyWithOne() {
        val places = loaded(30)
        places.news()
        places.loaded(38, null)
        assertTrue(places.leadsTo(38))
        assertNull(places.news())
    }
}
