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
                channel("two-hd", "sport", 8, line = "two", rank = 4),
                channel("two-sd", "sport", 9, line = "two", rank = 6),
                channel("f", "sport", 10),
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
        val before = state.listOverlay("P").positions
        val add = gestures.addFavourites(listOf(of("e"), of("c"), of("b"))).made()
        assertEquals(listOf("e", "c", "b"), keysOf(OrderContainer.Favourites))
        assertTrue(add.changes.none { it is RecordChange.Field && it.recordId == "order/P/favorites" && it.field == of("e").encode() }, "nothing is written of one already there")
        write(add.undo)
        assertEquals(listOf("e"), keysOf(OrderContainer.Favourites))
        assertEquals(before, state.listOverlay("P").positions)
    }

    /** Alone or with others, what is added goes last: after a batch, before one, and when it was a favourite once. */
    @Test
    fun aFavouriteIsAlwaysAddedLast() {
        gestures.addFavourites(listOf(of("c"), of("b"))).made()
        gestures.addFavourites(listOf(of("e"))).made()
        assertEquals(listOf("c", "b", "e"), keysOf(OrderContainer.Favourites), "alone after a batch")
        gestures.addFavourites(listOf(of("d"), of("t", "T"))).made()
        assertEquals(listOf("c", "b", "e", "d", "t"), keysOf(OrderContainer.Favourites), "a batch after one alone")
        gestures.removeFavourites(listOf(of("c"))).made()
        val again = gestures.addFavourites(listOf(of("c"))).made()
        assertEquals(listOf("b", "e", "d", "t", "c"), keysOf(OrderContainer.Favourites), "taken out, then added again")
        // Its former place is given back with the undoing: it is there for whoever puts it back.
        write(again.undo)
        write(listOf(RecordChange.Element("favorites/P", of("c").encode(), isIn = true)))
        assertEquals(listOf("c", "b", "e", "d", "t"), keysOf(OrderContainer.Favourites))
    }

    /** Whatever was given a place there, and by whichever quality of its line. */
    @Test
    fun aLineAddedDropsTheFormerPlacesOfItsQualities() {
        // Another device put a quality that does not lead, moved it, then took it out.
        val given = RecordChange.Field("order/P/favorites", of("one-hd").encode(), OverlayValue.Text("k"))
        write(listOf(given))
        gestures.addFavourites(listOf(of("b"))).made()
        assertTrue(state.listOverlay("P").positions.getValue(OrderContainer.Favourites).getValue(of("b")).key > "k", "after one that is out of the list too")
        val add = gestures.addFavourites(listOf(of("one-uhd"), of("c"))).made()
        assertEquals(listOf("b", "one-uhd", "c"), keysOf(OrderContainer.Favourites))
        assertEquals(setOf(of("b"), of("one-uhd"), of("c")), state.listOverlay("P").positions.getValue(OrderContainer.Favourites).keys)
        assertTrue(given in add.undo)
    }

    /** Those that are hidden keep their places, as those that have no position. */
    @Test
    fun aFavouriteAddedComesAfterThoseThatAreHiddenOrWereNeverMoved() {
        listOf("e", "b").forEach { write(listOf(RecordChange.Element("favorites/P", of(it).encode(), isIn = true))) }
        gestures.addFavourites(listOf(of("c"))).made()
        assertEquals(listOf("e", "b", "c"), keysOf(OrderContainer.Favourites))
        assertEquals(setOf(of("c")), state.listOverlay("P").positions.getValue(OrderContainer.Favourites).keys)
        val hide = gestures.hide(listOf(of("c"))).made()
        gestures.addFavourites(listOf(of("d"))).made()
        gestures.addFavourites(listOf(of("t", "T"), of("one-uhd"))).made()
        write(hide.undo)
        assertEquals(listOf("e", "b", "c", "d", "t", "one-uhd"), keysOf(OrderContainer.Favourites))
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

    /** Another quality leads it on a device that shows the lighter one first. */
    @Test
    fun aLineMovedKeepsNoFormerPlaceOfItsQualities() {
        fun place(group: ProviderGroup, vararg at: Pair<String, String>) = write(at.map { (key, position) -> RecordChange.Field("order/P/${group.encode()}", of(key).encode(), OverlayValue.Text(position)) })
        fun placed(group: ProviderGroup = news) = state.listOverlay("P").positions[group].orEmpty().entries.associate { (item, position) -> (item as Channel).key to position.key }
        place(news, "one-hd" to "zz")
        val move = gestures.moveChannels(news, listOf(of("one-uhd")), after = null, before = of("b")).made()
        assertEquals(setOf("one-uhd"), placed().keys)
        assertEquals(listOf("one-uhd", "b", "c", "d"), keysOf(news))
        write(move.undo)
        assertEquals(mapOf("one-hd" to "zz"), placed())

        // One that is pushed is moved too.
        val sport = ProviderGroup("S", "sport")
        place(sport, "e" to "V", "two-hd" to "V", "two-sd" to "zz")
        assertEquals(listOf("f", "e", "two-hd"), keysOf(sport))
        gestures.moveChannels(sport, listOf(of("f")), after = of("e"), before = of("two-hd")).made()
        assertEquals(listOf("e", "f", "two-hd"), keysOf(sport))
        assertEquals(setOf("e", "f", "two-hd"), placed(sport).keys)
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
        assertEquals(listOf("one-uhd", "e", "b", "d", "t"), keysOf(group), "as delivered, after those there already")
        write(add.undo)
        assertEquals(listOf("one-uhd", "e"), keysOf(group))
        write(create.undo)
        assertNull(shownIn(group))
    }

    /** As the favourites: after one the user moved, alone or with others, and when it was in the group once. */
    @Test
    fun aChannelIsAlwaysAddedLastToAPersonalGroup() {
        val group = PersonalGroup("G")
        gestures.createGroup(group, "Mine", listOf(of("b"), of("c"))).made()
        gestures.moveChannels(group, listOf(of("b")), after = of("c"), before = null).made()
        gestures.addToGroup(group, listOf(of("one-uhd"))).made()
        assertEquals(listOf("c", "b", "one-uhd"), keysOf(group), "alone")
        gestures.removeFromGroup(group, listOf(of("c"))).made()
        val again = gestures.addToGroup(group, listOf(of("b"), of("c"))).made()
        assertEquals(listOf("b", "one-uhd", "c"), keysOf(group), "taken out, then added again")
        assertTrue(again.changes.none { it is RecordChange.Field && it.recordId == "order/P/${group.encode()}" && it.field == of("b").encode() }, "nothing is written of one already there")
        write(again.undo)
        assertEquals(listOf("b", "one-uhd"), keysOf(group))
        val hide = gestures.hide(listOf(of("one-uhd"))).made()
        gestures.addToGroup(group, listOf(of("e"), of("d"))).made()
        write(hide.undo)
        assertEquals(listOf("b", "one-uhd", "d", "e"), keysOf(group), "after one that is hidden")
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
        val fields = said.flatMap { it!!.changes }.filterIsInstance<RecordChange.Field>().filter { it.recordId.startsWith("channel_meta/") }
        assertEquals(setOf(DELIVERED_NAME, NAME), fields.mapTo(HashSet()) { it.field })
    }
}
