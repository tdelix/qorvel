package io.github.zimbrel.qorvel.core.search

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SearchQueryTest {

    @Test
    fun eachWordAsksForItsBeginning() {
        val query = assertNotNull(SearchQuery.of(" Grand  DÉB"))
        assertEquals(listOf("grand", "deb"), query.words)
        assertEquals("grand* deb*", query.match)
    }

    @Test
    fun nothingIsAskedForWithoutALetterOrADigit() = listOf("", "   ", "\"", "*", "-()", "📺").forEach { assertNull(SearchQuery.of(it), it) }

    /** The operators and the marks of the expression are words like any others, or spaces. */
    @Test
    fun noInputMeansAnythingToTheIndex() {
        assertEquals("a* or* b* and* not* c* near* 2*", SearchQuery.of("a OR b AND NOT (c NEAR/2")?.match)
        assertEquals("titles* x* y*", SearchQuery.of("titles:\"x\"* -^y")?.match)
    }

    @Test
    fun lessThanTwoLettersIsNotEnough() {
        listOf("", "a", " é ", "a-", "a a").forEach { assertNull(SearchQuery.ofEnough(it), it) }
        listOf("ab", "a b", "4k", "Météo").forEach { assertEquals(SearchQuery.of(it), assertNotNull(SearchQuery.ofEnough(it)), it) }
    }

    @Test
    fun aSpaceMoreIsTheSameQuery() = assertEquals(SearchQuery.of("le débat"), SearchQuery.of("Le  Debat "))

    @Test
    fun wordsBeyondTheMostAreLeftOut() {
        val query = assertNotNull(SearchQuery.of((1..100).joinToString(" ") { "w$it" }))
        assertTrue(query.words.size == SearchQuery.MOST_WORDS && query.words.first() == "w1")
    }

    @Test
    fun aNameIsFoundByTheBeginningsOfItsWordsAndFirstByItsOwn() {
        val query = assertNotNull(SearchQuery.of("Été FR"))
        listOf("Été FR", "ETE à la France").forEach { assertEquals(true, query.isFirst(FindableName(it)), it) }
        listOf("Été", "Bete fr", "").forEach { assertNull(query.isFirst(FindableName(it)), it) }
        assertEquals(false, query.isFirst(FindableName("L'été FR")))
        assertEquals(false, query.isFirst(FindableName("Fr. ete")))
    }
}
