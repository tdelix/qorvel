package io.github.zimbrel.qorvel.core.overlay

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Fictive values only. */
class ListGesturesTest {
    private var state = OverlayState()
    private var at = 1_000L
    private val sources = listOf(
        IndexedSource(
            "S", 1, listOf(IndexedGroup("news", "News", 0, isAdult = false), IndexedGroup("sport", "Sport", 1, isAdult = false), IndexedGroup("late", "Late", 2, isAdult = true)),
            listOf(
                channel("one-uhd", "news", 0, line = "one", rank = 0),
                channel("one-fhd", "news", 1, line = "one", rank = 2),
                channel("one-hd", "news", 2, line = "one", rank = 4),
                channel("b", "news", 3),
                channel("c", "news", 4),
                channel("d", "news", 5),
                channel("e", "sport", 6),
                channel("x", "late", 7),
            ),
        ),
        IndexedSource("T", 2, emptyList(), listOf(channel("t", null, 0))),
    )
    private val news = ProviderGroup("S", "news")

    private fun channel(key: String, group: String?, order: Long, line: String? = null, rank: Int = 6) =
        IndexedChannel(DeliveredChannel(key, group, order, country = null, theme = null, variantKey = line, variantRank = rank), "Delivered $key", "Shown $key", null, isAdult = false, quality = null)

    private fun of(key: String, source: String = "S") = Channel(source, key)

    private val gestures get() = ListGestures(state, "P", sources)

    private fun write(changes: List<RecordChange>) {
        // As the site does: a clock value for each change, in their order.
        at++
        var counter = 0
        val standing = state.entries.filter { it.removedAtMillis == null }
        val elements = changes.filterIsInstance<RecordChange.Element>().flatMap { change ->
            val its = standing.filter { it.recordId == change.recordId && it.element == change.element }
            when {
                !change.isIn -> its.map { it.copy(removedAtMillis = at) }
                its.isEmpty() -> listOf(OverlaySetEntry(change.recordId, change.element, Hlc(at, counter++, "a"), null))
                else -> emptyList()
            }
        }
        state = state.mergedWith(changes.filterIsInstance<RecordChange.Field>().map { OverlayField(it.recordId, it.field, it.value, Hlc(at, counter++, "a")) }, elements)
    }

    private fun ListGesture?.made(): ListGesture = assertNotNull(this).also { write(it.changes) }

    private fun shownIn(container: OrderContainer) = state.listOf("P", sources).groups.firstOrNull { it.container == container }

    private fun keysOf(container: OrderContainer): List<String> = shownIn(container)?.channels.orEmpty().map { it.channel.key }

    private val hidden get() = state.elementsOf("hidden/P")

    @Test
    fun hidingALineTakesItsQualitiesAndUndoingShowsThoseAloneAgain() {
        write(listOf(RecordChange.Element("hidden/P", of("one-hd").encode(), isIn = true)))
        val hide = gestures.hide(listOf(of("one-uhd"))).made()
        assertEquals(setOf("one-uhd", "one-fhd", "one-hd"), hidden.mapTo(HashSet()) { (ListItem.decode(it) as Channel).key })
        assertEquals(listOf("b", "c", "d"), keysOf(news))
        assertTrue(RecordChange.Field("channel_meta/S/one-fhd", DELIVERED_NAME, OverlayValue.Text("Delivered one-fhd")) in hide.changes)
        write(hide.undo)
        assertEquals(setOf(of("one-hd").encode()), hidden)
    }

    @Test
    fun whatWasHiddenAlreadyStaysSoOnceUndone() {
        gestures.hide(listOf(news)).made()
        val again = gestures.hide(listOf(news, Theme("other"), Country(null))).made()
        assertEquals(3, hidden.size)
        write(again.undo)
        assertEquals(setOf(news.encode()), hidden)
    }

    @Test
    fun showingTheBestHiddenQualityShowsTheLine() {
        gestures.hide(listOf(of("one-uhd"), of("b"), news)).made()
        val category = TitleCategory(TitleKind.MOVIES, "S", "drama")
        write(listOf(RecordChange.Element("hidden_categories/P", category.encode(), isIn = true)))
        val before = hidden
        val show = gestures.show(listOf(of("one-uhd"), news, category, of("never"))).made()
        assertEquals(setOf(of("b").encode()), hidden)
        assertEquals(emptySet(), state.elementsOf("hidden_categories/P"))
        write(show.undo)
        assertEquals(before, hidden)
        assertEquals(setOf(category.encode()), state.elementsOf("hidden_categories/P"))
    }

    @Test
    fun aLineEntersTheFavouritesByTheChannelThatLeadsItAndLeavesThemByAny() {
        gestures.addFavourites(listOf(of("e"), of("one-uhd"), of("t", "T"))).made()
        assertEquals(listOf("e", "one-uhd", "t"), keysOf(OrderContainer.Favourites))
        assertEquals(3, state.elementsOf("favorites/P").size)
        // Another device put a quality that does not lead.
        write(gestures.removeFavourites(listOf(of("one-uhd"))).changes + RecordChange.Element("favorites/P", of("one-hd").encode(), isIn = true))
        assertEquals(emptyList(), gestures.addFavourites(listOf(of("one-uhd")))?.changes)
        gestures.removeFavourites(listOf(of("one-uhd"))).made()
        assertEquals(listOf("e", "t"), keysOf(OrderContainer.Favourites))
    }

    @Test
    fun aFavouriteTakenOutComesBackWhereItWas() {
        // One after the other, without a position: the time of their addition alone places them.
        listOf("e", "b", "c").forEach { write(listOf(RecordChange.Element("favorites/P", of(it).encode(), isIn = true))) }
        val remove = gestures.removeFavourites(listOf(of("e"), of("d"))).made()
        assertEquals(listOf("b", "c"), keysOf(OrderContainer.Favourites))
        write(remove.undo)
        assertEquals(listOf("e", "b", "c"), keysOf(OrderContainer.Favourites))
    }

    @Test
    fun addingFavouritesIsUndoneWithTheirPlaces() {
        gestures.addFavourites(listOf(of("e"))).made()
        val add = gestures.addFavourites(listOf(of("e"), of("c"), of("b"))).made()
        assertEquals(setOf(of("c"), of("b")), state.listOverlay("P").positions.getValue(OrderContainer.Favourites).keys)
        assertEquals(listOf("e", "c", "b"), keysOf(OrderContainer.Favourites))
        write(add.undo)
        assertEquals(listOf("e"), keysOf(OrderContainer.Favourites))
        assertEquals(null, state.listOverlay("P").positions[OrderContainer.Favourites])
    }

    /** One the app adds later comes after it, as after one it added itself. */
    @Test
    fun aFavouriteAddedAloneIsPlacedByItsTime() {
        val add = gestures.addFavourites(listOf(of("e"))).made()
        assertEquals(null, state.listOverlay("P").positions[OrderContainer.Favourites])
        write(listOf(RecordChange.Element("favorites/P", of("b").encode(), isIn = true)))
        assertEquals(listOf("e", "b"), keysOf(OrderContainer.Favourites))
        write(add.undo)
        assertEquals(listOf("b"), keysOf(OrderContainer.Favourites))
    }

    @Test
    fun aLineMovesBetweenTwoOthersAndBack() {
        val move = gestures.moveChannels(news, listOf(of("d"), of("one-uhd")), after = of("b"), before = of("c")).made()
        assertEquals(listOf("b", "d", "one-uhd", "c"), keysOf(news))
        write(move.undo)
        assertEquals(listOf("one-uhd", "b", "c", "d"), keysOf(news))
        assertEquals(null, state.listOverlay("P").positions[news])
    }

    @Test
    fun aLineMovesToEitherEnd() {
        gestures.moveChannels(news, listOf(of("c")), after = null, before = of("one-uhd")).made()
        assertEquals(listOf("c", "one-uhd", "b", "d"), keysOf(news))
        gestures.moveChannels(news, listOf(of("c")), after = of("d"), before = null).made()
        assertEquals(listOf("one-uhd", "b", "d", "c"), keysOf(news))
    }

    @Test
    fun withoutRoomBetweenTwoTheNextOnesArePushed() {
        val order = "order/P/${news.encode()}"
        // Two devices put two of them at one spot.
        write(listOf("one-uhd" to "V", "b" to "V", "c" to "k").map { (key, position) -> RecordChange.Field(order, of(key).encode(), OverlayValue.Text(position)) })
        assertEquals(listOf("d", "one-uhd", "b", "c"), keysOf(news))
        val move = gestures.moveChannels(news, listOf(of("d")), after = of("one-uhd"), before = of("b")).made()
        assertEquals(listOf("one-uhd", "d", "b", "c"), keysOf(news))
        assertEquals(setOf(of("d").encode(), of("b").encode()), move.changes.mapTo(HashSet()) { (it as RecordChange.Field).field })
        write(move.undo)
        assertEquals(listOf("d", "one-uhd", "b", "c"), keysOf(news))
    }

    @Test
    fun whatIsGoneCannotBeUsed() {
        val gone = of("gone")
        assertNull(gestures.hide(listOf(of("b"), gone)))
        assertNull(gestures.hide(listOf(ProviderGroup("S", "gone"))))
        assertNull(gestures.hide(emptyList()))
        assertNull(gestures.addFavourites(listOf(of("b"), gone)))
        assertNull(gestures.renameChannel(gone, "Mine"))
        assertNull(gestures.renameProviderGroup(ProviderGroup("S", "gone"), "Mine"))
        assertNull(gestures.moveChannels(news, listOf(of("b")), after = gone, before = null))
        assertNull(gestures.moveChannels(news, listOf(gone), after = null, before = of("b")))
        assertNull(gestures.moveChannels(news, listOf(of("d")), after = of("c"), before = of("b")), "the other way round")
        assertNull(gestures.moveGroups(listOf(news), after = ProviderGroup("S", "gone"), before = null))
        val group = PersonalGroup("G")
        assertNull(gestures.addToGroup(group, listOf(of("b"))))
        assertNull(gestures.removeFromGroup(group, listOf(of("b"))))
        assertNull(gestures.renameGroup(group, "Mine"))
        assertNull(gestures.deleteGroup(group))
        assertNull(gestures.moveGroups(listOf(group), after = null, before = null))
        assertNull(gestures.createGroup(group, "Mine", listOf(gone)))
        assertFailsWith<IllegalArgumentException> { gestures.createGroup(group, " ", emptyList()) }
    }

    @Test
    fun aGroupKeepsItsChannelsWhenItIsDeleted() {
        val group = PersonalGroup("G")
        val create = gestures.createGroup(group, "Mine", listOf(of("e"), of("one-uhd"))).made()
        assertEquals("Mine", shownIn(group)?.name)
        assertEquals(listOf("one-uhd", "e"), keysOf(group), "added at once, they are as delivered")
        gestures.renameGroup(group, "Ours").made()
        val delete = gestures.deleteGroup(group).made()
        assertNull(shownIn(group))
        write(delete.undo)
        assertEquals("Ours" to listOf("one-uhd", "e"), shownIn(group)?.name to keysOf(group))
        val remove = gestures.removeFromGroup(group, listOf(of("one-uhd"))).made()
        assertEquals(listOf("e"), keysOf(group))
        write(remove.undo)
        assertEquals(listOf("one-uhd", "e"), keysOf(group))
        val add = gestures.addToGroup(group, listOf(of("e"), of("t", "T"), of("d"), of("b"))).made()
        assertEquals(listOf("one-uhd", "e", "t", "b", "d"), keysOf(group), "a source after the other, each as delivered")
        write(add.undo)
        assertEquals(listOf("one-uhd", "e"), keysOf(group))
        write(create.undo)
        assertNull(shownIn(group))
    }

    private val own get() = state.listOf("P", sources).groups.mapNotNull { (it.container as? PersonalGroup)?.id }

    @Test
    fun aNewGroupComesAfterTheDeletedOnesToo() {
        listOf("A", "B").forEach { gestures.createGroup(PersonalGroup(it), it, emptyList()).made() }
        val delete = gestures.deleteGroup(PersonalGroup("B")).made()
        gestures.createGroup(PersonalGroup("C"), "C", emptyList()).made()
        write(delete.undo)
        assertEquals(listOf("A", "B", "C"), own)
        val move = gestures.moveGroups(listOf(PersonalGroup("C")), after = null, before = PersonalGroup("A")).made()
        assertEquals(listOf("C", "A", "B"), own)
        write(move.undo)
        assertEquals(listOf("A", "B", "C"), own)
    }

    @Test
    fun theGroupsOfAProviderMoveAmongThemselves() {
        fun groups() = state.listOf("P", sources).groups.mapNotNull { (it.container as? ProviderGroup)?.key }
        assertEquals(listOf("news", "sport", ""), groups())
        val move = gestures.moveGroups(listOf(news), after = ProviderGroup("S", "sport"), before = ProviderGroup("T", "")).made()
        assertEquals(listOf("sport", "news", ""), groups())
        write(move.undo)
        assertEquals(listOf("news", "sport", ""), groups())
        assertFailsWith<IllegalArgumentException> { gestures.moveGroups(listOf(news), after = Theme("other"), before = null) }
    }

    /** The site does not show it, and it is in the way all the same. */
    @Test
    fun anAdultChannelHasItsPlace() {
        val container = Theme(DefaultPosition.OTHER)
        write(listOf("b", "e", "x").map { RecordChange.Field("order/P/${container.encode()}", of(it).encode(), OverlayValue.Text("V")) })
        assertEquals(listOf("b", "e"), keysOf(container).takeLast(2))
        val move = gestures.moveChannels(container, listOf(of("d")), after = of("b"), before = of("e")).made()
        assertEquals(listOf("b", "d", "e"), keysOf(container).takeLast(3))
        assertEquals(listOf("d", "e", "x").map { of(it).encode() }, move.changes.map { (it as RecordChange.Field).field })
    }

    @Test
    fun aNameIsGivenToEveryQualityAndTheOneDeliveredIsNone() {
        write(listOf(RecordChange.Field("channel_meta/S/one-hd", NAME, OverlayValue.Text("Former"))))
        val rename = gestures.renameChannel(of("one-uhd"), "Mine").made()
        fun names() = listOf("one-uhd", "one-fhd", "one-hd").map { state.listOverlay("P").channelCorrections[of(it)]?.name }
        assertEquals(listOf<String?>("Mine", "Mine", "Mine"), names())
        write(rename.undo)
        assertEquals(listOf(null, null, "Former"), names())
        gestures.renameChannel(of("one-uhd"), "Delivered one-uhd").made()
        assertEquals(listOf<String?>(null, null, null), names())

        val group = gestures.renameProviderGroup(news, "Headlines").made()
        assertEquals("Headlines", shownIn(news)?.name)
        write(group.undo)
        assertEquals("News", shownIn(news)?.name)
    }

    /** No index tells the logo: what a device kept of it is not to be cleared. */
    @Test
    fun aGestureSaysNothingOfTheLogo() {
        val said = listOf(gestures.hide(listOf(of("b"))), gestures.addFavourites(listOf(of("b"))), gestures.renameChannel(of("b"), "Mine"))
        assertEquals(setOf(DELIVERED_NAME, NAME), said.flatMap { it!!.changes }.filterIsInstance<RecordChange.Field>().mapTo(HashSet()) { it.field })
    }
}
