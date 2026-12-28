package io.github.zimbrel.qorvel.core.sources.xtream

import io.github.zimbrel.qorvel.core.sources.TitleFacts
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class XtreamTitleFactsTest {

    private val now = Instant.parse("2027-03-10T12:00:00Z")
    private val facts = XtreamTitleFacts(now)

    private fun movie(json: String) = facts.ofMovie(Json.parseToJsonElement(json).jsonObject)
    private fun series(json: String) = facts.ofSeries(Json.parseToJsonElement(json).jsonObject)
    private fun yearOf(title: String) = movie("""{"name":${JsonPrimitive(title)}}""").year

    @Test
    fun aMovieTellsItsDateItsYearAndItsRatingAsTextOrAsNumbers() {
        val told = TitleFacts(Instant.fromEpochSeconds(1_700_000_000), 2019, 7.5)
        assertEquals(told, movie("""{"name":"Alpha","added":"1700000000","year":"2019","rating":"7.5"}"""))
        assertEquals(told, movie("""{"name":"Alpha","added":1700000000,"year":2019,"rating":7.5}"""))
        assertEquals(TitleFacts.NONE, movie("""{"name":"Alpha","added":"","year":null,"rating":[]}"""))
        assertEquals(TitleFacts.NONE, movie("{}"))
    }

    @Test
    fun aSeriesTellsWhenItLastChangedAndWhenItCameOut() {
        assertEquals(TitleFacts(Instant.fromEpochSeconds(1_700_000_000), 2008, 8.0), series("""{"last_modified":"1700000000","releaseDate":"2008-01-20","rating":8}"""))
        assertEquals(2011, series("""{"release_date":"17/04/2011"}""").year)
        assertEquals(2011, series("""{"releaseDate":"","year":2011}""").year)
        assertNull(series("""{"added":"1700000000"}""").addedAt)
    }

    @Test
    fun aDateThatCannotBeTrueIsNone() {
        val refused = listOf("0", "1", "-5", "946684799", "${(now + 30.days).epochSeconds}", "1700000000000", "9223372036854775807", "2024-01-01", "soon")
        refused.forEach { assertNull(movie("""{"added":"$it"}""").addedAt, it) }
        val tomorrow = now + 1.days
        assertEquals(tomorrow, movie("""{"added":${tomorrow.epochSeconds}}""").addedAt, "the clock of the provider may be ahead")
    }

    /** A box without its battery starts in 1970 until it has the time. */
    @Test
    fun aDeviceThatLostItsClockStillReadsTheDatesAndTheYears() {
        val read = XtreamTitleFacts(Instant.fromEpochSeconds(0)).ofMovie(Json.parseToJsonElement("""{"added":1700000000,"year":2026}""").jsonObject)
        assertEquals(TitleFacts(Instant.fromEpochSeconds(1_700_000_000), 2026), read)
    }

    @Test
    fun aRatingIsOutOfTenAndZeroIsNone() {
        assertEquals(listOf(10.0, 0.5, 6.8, 7.0), listOf("10", "0.5", "6,8", "7").map { movie("""{"rating":"$it"}""").rating })
        listOf("0", "0.0", "", "-1", "10.1", "85", "NaN", "Infinity", "N/A").forEach { assertNull(movie("""{"rating":"$it"}""").rating, it) }
    }

    @Test
    fun aYearOutOfTheHistoryOfFilmsIsNoneAndTheNextFieldIsRead() {
        listOf("1879", "2030", "0", "9999", "19").forEach { assertNull(movie("""{"year":"$it"}""").year, it) }
        assertEquals(listOf(1880, 2028), listOf(1880, 2028).map { movie("""{"year":$it}""").year })
        assertEquals(2015, movie("""{"year":"0","releaseDate":"2015-06-01"}""").year)
        assertEquals(2016, movie("""{"name":"Alpha (2016)","year":"0"}""").year)
        assertEquals(2015, movie("""{"name":"Alpha (2016)","year":"2015"}""").year, "the field before the title")
    }

    @Test
    fun theYearThatEndsATitleBetweenBracketsIsRead() {
        val read = listOf("Alpha (2019)", "Alpha [2019]", "Alpha (2019) ", "Alpha ( 2019 )", "Alpha (2019) [4K]", "Alpha (2019) (VOSTFR) [HDR]", "Alpha (1984) (2019)", "2012 (2019)", "É (2019)", "${"x".repeat(5_000)} (2019)")
        read.forEach { assertEquals(2019, yearOf(it), it.takeLast(40)) }
    }

    @Test
    fun aTitleThatIsANumberOrOnlyHoldsOneHasNoYear() {
        listOf("1917", "2012", "(2012)", " [2012]", "Alpha 2019", "Alpha (2019) the return", "Alpha (3019)", "Alpha (1080p)", "Alpha (20190)", "Alpha (2019", "").forEach { assertNull(yearOf(it), it) }
    }
}
