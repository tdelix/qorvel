package io.github.zimbrel.qorvel.core.overlay

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ListLinesTest {

    private val channels = (0..4).map { Channel("source", "$it") }
    private val news = ProviderGroup("source", "news")
    private val sports = ProviderGroup("source", "sports")

    /** A favourite keeps its place in its own group, and an empty group has no line. */
    @Test
    fun theLinesFollowTheGroupsAndAChannelOfTwoGroupsHasTwo() {
        val lines = ListLines(
            listOf(
                EffectiveGroup(OrderContainer.Favourites, null, listOf(channels[3], channels[0])),
                EffectiveGroup(PersonalGroup("empty"), "Empty", emptyList()),
                EffectiveGroup(news, "News", channels.take(2)),
                EffectiveGroup(sports, "Sports", channels.drop(2)),
                EffectiveGroup(PersonalGroup("last"), "Last", emptyList()),
            ),
        )

        val expected = listOf(OrderContainer.Favourites to 3, OrderContainer.Favourites to 0, news to 0, news to 1, sports to 2, sports to 3, sports to 4)
            .map { (container, index) -> ListLine(container, channels[index]) }
        assertEquals(7, lines.size)
        assertEquals(expected, lines.toList())
        assertEquals(expected.subList(2, 5), lines.subList(2, 5))
        assertEquals(listOf(0, 0, 2, 2, 3, 3, 3), lines.indices.map(lines::groupOf))
        assertEquals(listOf(0, 2, 2, 4, 7), (0..4).map(lines::startOf))
        assertFailsWith<IndexOutOfBoundsException> { lines.groupOf(7) }
        assertFailsWith<IndexOutOfBoundsException> { lines[7] }
        assertFailsWith<IndexOutOfBoundsException> { lines[-1] }
    }

    @Test
    fun aListWithoutChannelHasNoLine() {
        assertEquals(0, ListLines(emptyList()).size)
        assertEquals(emptyList(), ListLines(listOf(EffectiveGroup(OrderContainer.Favourites, null, emptyList()))).toList())
        assertFailsWith<IndexOutOfBoundsException> { ListLines(emptyList())[0] }
    }
}
