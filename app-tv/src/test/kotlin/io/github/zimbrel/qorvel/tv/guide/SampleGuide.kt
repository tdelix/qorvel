package io.github.zimbrel.qorvel.tv.guide

/**
 * A fictional evening of 21 channels in five countries, its programmes one after the other, without a hole. Times are
 * milliseconds since midnight.
 */
object SampleGuide {

    val NOW = at(20, 41)

    /** End of the evening, where the recorded keys of step-guide-trace.txt stop. */
    val EVENING_END = at(23, 30)

    /** Info 24, where the journeys look for « Le Grand Débat », at 21:00. */
    const val INFO_24 = 6
    const val NACHRICHTEN_7 = 15
    val GRAND_DEBAT = at(21, 0)

    private val COUNTRIES = List(5) { "BE" } + List(5) { "FR" } + List(4) { "UK" } + List(3) { "DE" } + List(4) { "ES" }
    private val DURATIONS = listOf(30, 45, 60, 90, 60, 30, 120, 45)

    /** One channel in four has no catch-up; the others go back seven days. */
    val rows: List<GuideRow> = COUNTRIES.mapIndexed { i, country ->
        GuideRow(country, programmes(i), replayFrom = if (i % 4 == 3) null else NOW - 7 * 24 * 60 * 60_000L)
    }

    val rowsWithoutReplay: List<GuideRow> = rows.map { it.copy(replayFrom = null) }

    fun at(hour: Int, minute: Int = 0): Long = (hour * 60 + minute) * 60_000L

    private fun programmes(i: Int): List<GuideProgramme> = when (i) {
        INFO_24 -> chain(18 * 60, listOf(60, 60, 60, 60, 45, 15, 60))
        3 -> chain(18 * 60, listOf(90, 30, 120, 60, 60)) // Arena 2
        else -> {
            val durations = generateSequence(i) { it + 1 }.map { k -> DURATIONS[(k * 3 + i) % DURATIONS.size] }
            val start = 18 * 60 - (i * 15) % 60
            var t = start
            chain(start, durations.takeWhile { d -> (t < 24 * 60 + 30).also { t += d } }.toList())
        }
    }

    private fun chain(start: Int, durations: List<Int>): List<GuideProgramme> {
        var t = start
        return durations.map { d -> GuideProgramme(at(0, t), at(0, t + d)).also { t += d } }
    }
}
