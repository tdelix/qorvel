package io.github.zimbrel.qorvel.tv.channels

import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The columns of the list, line by line. */
class ChannelLinesTest {

    private val samples = listOf(
        ListedSample(1, "Canal Meuse", "BE", null),
        ListedSample(2, "Arena", "BE", "sport"),
        ListedSample(3, "Hexa", "FR", null, source = "t"),
        ListedSample(4, "Stade", "FR", "sport", source = "t"),
        ListedSample(5, "Ciné", "FR", "movies", source = "t"),
    )
    private val lists = listsOf(samples, favourites = listOf(4), personal = mapOf("Soir" to emptyList()))

    private fun ChannelLines.told() = List(size) { index ->
        when (val line = get(index)) {
            is ChannelLine.Row -> "${line.group}.${line.channel}"
            is ChannelLine.Empty -> "empty ${line.group}"
        }
    }

    /** Only the group open shows: its name and its country are said above the column, not in it. */
    @Test
    fun aGroupHasItsOwnChannelsAloneOrSaysItIsEmpty() {
        val ranked = lists.of(ChannelRanking.COUNTRY)
        assertEquals(listOf("0.0"), ranked.lines(0).told())
        assertEquals(listOf("empty 1"), ranked.lines(1).told())
        assertEquals(listOf("3.0", "3.1", "3.2"), ranked.lines(3).told())
    }

    @Test
    fun aThemeHasItsChannelsAloneWithoutThoseOfItsCountry() {
        val ranked = lists.of(ChannelRanking.COUNTRY_THEME)
        assertEquals(listOf("2.0"), ranked.lines(2).told())
        assertEquals(listOf("5.0"), ranked.lines(5).told())
    }

    @Test
    fun aPositionIsFoundAtItsLine() = ChannelRanking.entries.forEach { ranking ->
        val ranked = lists.of(ranking)
        ranked.groups.forEachIndexed { group, it ->
            val lines = ranked.lines(group)
            if (it.channels.isEmpty()) assertEquals(ChannelLine.Empty(group), lines[lines.indexOf(ChannelListPosition(group, null))])
            it.channels.indices.forEach { channel ->
                assertEquals(ChannelLine.Row(group, channel), lines[lines.indexOf(ChannelListPosition(group, channel))])
            }
        }
    }

    /** A favourite is also in the group of its country: a key of its own in each. */
    @Test
    fun eachLineHasItsOwnKeyWhichFollowsTheChannel() {
        ChannelRanking.entries.map { lists.of(it) }.forEach { ranked ->
            val keys = ranked.groups.indices.flatMap { group -> ranked.lines(group).let { lines -> List(lines.size, lines::key) } }
            assertEquals(keys.size, keys.toSet().size)
        }
        val before = lists.of(ChannelRanking.COUNTRY)
        val after = listsOf(samples.filterNot { it.number == 1 }).of(ChannelRanking.COUNTRY)
        fun RankedList.keyOf(group: Int, channel: Int) = lines(group).let { it.key(it.indexOf(ChannelListPosition(group, channel))) }
        assertEquals(before.keyOf(2, 1), after.keyOf(0, 0))
    }

    @Test
    fun anEmptyListHasNoGroup() {
        val ranked = listsOf(emptyList()).of(ChannelRanking.COUNTRY)
        assertEquals(0, ranked.groups.size)
        assertEquals(emptyList<GroupEntry>(), ranked.entries(null))
        assertEquals(null, ranked.firstOf("s"))
    }

    /** A group of 100 channels, then another. */
    private val long = listsOf(List(150) { ListedSample(it, "Channel $it", if (it < 100) "BE" else "FR", null) }).of(ChannelRanking.COUNTRY).lines(0)

    private fun start(selected: Int, shown: Int = 7) = long.windowStart(selected, shown)

    @Test
    fun theWindowKeepsWhatIsAboveTheSelectionInSight() {
        assertEquals(0, start(0))
        assertEquals(0, start(2))
        assertEquals(28, start(30))
        assertEquals(29, start(31))
    }

    @Test
    fun theWindowStaysFullAtTheEndOfTheGroup() {
        assertEquals(100, long.size)
        assertEquals(93, start(99))
        assertEquals(93, start(96))
        assertEquals("no room for the lines above", 99, start(99, shown = 1))
        assertEquals("a group shorter than the column", 0, lists.of(ChannelRanking.COUNTRY).lines(3).windowStart(2, 7))
    }

    /** Whatever the place and the room, the line the remote is on shows whole, and the window jumps to the other end after a round. */
    @Test
    fun theSelectionIsAlwaysInTheWindow() = (1..7).forEach { shown ->
        (0 until long.size).forEach { selected -> assertTrue("$selected of $shown", selected in start(selected, shown).let { it until it + shown }) }
        assertEquals("round from the last to the first", 0, start(0, shown))
        assertEquals("round from the first to the last", 100 - shown, start(99, shown))
    }

    /** Folded, a country is one line with the number of its themes and of their channels; open, it heads its own themes alone. */
    @Test
    fun theCountriesAreFoldedButTheOneOpen() {
        val ranked = lists.of(ChannelRanking.COUNTRY_THEME)
        val belgium = GroupEntry.Country("BE", listOf(2, 3), channels = 2, isOpen = false)
        val france = GroupEntry.Country("FR", listOf(4, 5, 6), channels = 3, isOpen = false)
        val top = listOf(GroupEntry.Group(0, false), GroupEntry.Group(1, false))
        assertEquals(top + belgium + france, ranked.entries(open = null))
        assertEquals("no theme of another country", top + belgium + france.copy(isOpen = true) + (4..6).map { GroupEntry.Group(it, true) }, ranked.entries(Country("FR")))
        assertEquals(top + belgium + france, ranked.entries(Country("DE")))
        assertEquals(4, lists.of(ChannelRanking.THEME).entries(open = null).size - 1)
    }

    /** Counted once for the list, not at each key. */
    @Test
    fun theCountriesAreCountedOnce() {
        val ranked = lists.of(ChannelRanking.COUNTRY_THEME)
        assertSame(ranked.lines, ranked.lines)
        assertSame(ranked.entries(null), ranked.entries(null))
    }

    @Test
    fun theListOpensOnTheFirstChannelShownOfASource() {
        val ranked = lists.of(ChannelRanking.COUNTRY)
        assertEquals(ranked.groups[2].key to Channel("s", "1"), ranked.firstOf("s"))
        assertEquals(ranked.groups[0].key to Channel("t", "4"), ranked.firstOf("t"))
        assertEquals("a source that has none", ranked.groups[0].key to Channel("t", "4"), ranked.firstOf("gone"))
    }
}
