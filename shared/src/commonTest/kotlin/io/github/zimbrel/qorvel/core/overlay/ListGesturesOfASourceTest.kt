package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.settings.ProfileSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What is arranged in the list of source `S`, in a household that has others: profile `P` is an adult's and `C` a child's. Fictive values only. */
class ListGesturesOfASourceTest {
    private var state = OverlayState()
    private var at = 1_000L
    private var sources = emptyList<IndexedSource>()

    private val belgium = Country("BE")
    private val france = Country("FR")
    private val group = PersonalGroup("G")
    private val s1 = Channel("S", "s1")
    private val s2 = Channel("S", "s2")
    private val t1 = Channel("T", "t1")

    /** `U` has nothing of Belgium. */
    private fun household(vararg ids: String) {
        sources = ids.mapIndexed { rank, id ->
            val countries = if (id == "U") listOf("FR", "FR") else listOf("BE", "FR")
            val channels = countries.mapIndexed { order, country ->
                IndexedChannel(DeliveredChannel("${id.lowercase()}${order + 1}", "g", order.toLong(), country, if (order == 0) "news" else null), "Name $id$order", null, null, isAdult = false, quality = null)
            }
            IndexedSource(id, rank.toLong(), listOf(IndexedGroup("g", "Group $id", 0, isAdult = false)), channels)
        }
        ids.forEachIndexed { rank, id -> say("source/$id", SourceContent(id, null, null, 0, 1, null, rank.toLong()).fields()) }
        listOf("P" to 0L, "C" to 1L).forEach { (id, isChild) ->
            say("profile/$id", mapOf("name" to OverlayValue.Text(id), "is_child" to OverlayValue.Integer(isChild), "created_at" to OverlayValue.Integer(1)))
        }
    }

    private fun say(record: String, fields: Map<String, OverlayValue>) = write(fields.map { (field, value) -> RecordChange.Field(record, field, value) })

    /** As the app does: one clock value for a gesture. */
    private fun write(changes: List<RecordChange>) {
        val clock = Hlc(++at, 0, "a")
        val standing = state.entries.filter { it.removedAtMillis == null }
        val elements = changes.filterIsInstance<RecordChange.Element>().flatMap { change ->
            val its = standing.filter { it.recordId == change.recordId && it.element == change.element }
            if (change.isIn) listOf(OverlaySetEntry(change.recordId, change.element, clock, null)) else its.map { it.copy(removedAtMillis = at) }
        }
        state = state.mergedWith(changes.filterIsInstance<RecordChange.Field>().map { OverlayField(it.recordId, it.field, it.value, clock) }, elements)
    }

    private fun gestures(source: String? = "S", profile: String = "P") = ListGestures(state, profile, sources, source)

    private fun ListGesture?.made(): ListGesture = assertNotNull(this).also { write(it.changes) }

    private fun list(source: String, profile: String = "P") = state.listOf(profile, sources, source).groups

    private fun shows(source: String, container: OrderContainer, profile: String = "P") = list(source, profile).any { it.container == container }

    private fun countries(source: String, profile: String = "P") = list(source, profile).mapNotNull { (it.container as? Country)?.code }

    private fun hidden(profile: String = "P") = state.elementsOf("hidden/$profile")

    /** What a household says, but for what was cleared and for the clock values. */
    private fun said(record: String) = state.fieldsOf(record).filterValues { it.value != OverlayValue.Cleared }.mapValues { it.value.value }

    private fun own(name: String, source: String = "S") = SourceField(name, source).encode()

    // --- one source

    @Test
    fun withOneSourceEachGestureWritesWhatItAlwaysDid() {
        household("S")
        write(gestures(null).createGroup(group, "Mine", listOf(s1, s2))!!.changes)
        write(gestures(null).createGroup(PersonalGroup("H"), "Other", emptyList())!!.changes)
        fun same(what: String, make: ListGestures.() -> ListGesture?) {
            val (alone, together) = listOf("S", null).map { assertNotNull(gestures(it).make(), what) }
            assertEquals(together.changes, alone.changes, what)
            assertEquals(together.undo, alone.undo, "$what, taken back")
        }
        same("hide") { hide(listOf(s1, belgium, Theme("news"), CountryTheme("BE", "news"))) }
        same("move a country") { moveGroups(listOf(france), after = null, before = belgium) }
        same("create") { createGroup(PersonalGroup("N"), "New", listOf(s1)) }
        same("create, empty") { createGroup(PersonalGroup("N"), "New", emptyList()) }
        same("rename") { renameGroup(group, "Ours") }
        same("move a group") { moveGroups(listOf(PersonalGroup("H")), after = null, before = group) }
        same("empty") { removeFromGroup(group, listOf(s1, s2)) }
        same("delete") { deleteGroup(group) }
        same("delete, empty") { deleteGroup(PersonalGroup("H")) }
        gestures(null).hide(listOf(belgium, Theme("news"))).made()
        same("show") { show(listOf(belgium, Theme("news"))) }
        fun choose(source: String?) = ProfileSettings(state, "P", source).set(mapOf(RANKING to OverlayValue.Text("theme"), GROUP_MODE to OverlayValue.Text("provider")))!!
        assertEquals(choose(null).changes, choose("S").changes)
        assertEquals(choose(null).undo, choose("S").undo)
    }

    /** The household had another one, which is gone. */
    @Test
    fun withOneSourceLeftWhatWasSaidForItAloneGoesWithTheNextGesture() {
        household("S", "T")
        gestures().hide(listOf(belgium)).made()
        gestures().createGroup(group, "Mine", listOf(s1, t1)).made()
        gestures().renameGroup(group, "Here").made()
        gestures().moveGroups(listOf(france), after = null, before = null).made()
        write(ProfileSettings(state, "P", "S").set(mapOf(RANKING to OverlayValue.Text("theme")))!!.changes)
        state = state.mergedWith(emptyList(), listOf(OverlaySetEntry("deleted_sources", "T", Hlc(++at, 0, "a"), null)))
        sources = sources.take(1)

        val show = gestures().show(listOf(belgium)).made()
        assertEquals(emptySet(), hidden())
        gestures().renameGroup(group, "Ours").made()
        assertEquals(OverlayValue.Text("Ours"), said("personal_group/P/G")[NAME])
        assertNull(said("personal_group/P/G")[own(NAME)])
        val chosen = ProfileSettings(state, "P", "S").set(mapOf(RANKING to OverlayValue.Text("country"))).made()
        assertEquals(mapOf(RANKING to OverlayValue.Text("country")), said("layout/P"))
        write(chosen.undo)
        assertEquals(mapOf(RANKING to OverlayValue.Text("theme")), said("layout/P"), "a former version has it too")
        write(show.undo)
        assertEquals(setOf(InSource("S", belgium).encode()), hidden())
    }

    /** `T` goes, and with [isSaidAgain] a former version then says [again] for every list what [before] said for this one alone: whichever holds, it holds again once [gesture] is taken back. */
    private fun takenBackOnceAlone(before: () -> Unit, again: (() -> Unit)?, gesture: () -> ListGesture?) = listOf(false, true).filter { !it || again != null }.forEach { isSaidAgain ->
        state = OverlayState()
        household("S", "T")
        gestures().createGroup(group, "Mine", listOf(s1, t1)).made()
        gestures().createGroup(PersonalGroup("H"), "Other", listOf(s2, t1)).made()
        before()
        state = state.mergedWith(emptyList(), listOf(OverlaySetEntry("deleted_sources", "T", Hlc(++at, 0, "a"), null)))
        sources = sources.take(1)
        if (isSaidAgain) again?.invoke()
        fun seen() = list("S").map { group -> Triple(group.container, group.name, group.channels.map { it.channel }) } to
            listOf(RANKING, GROUP_MODE).map { ProfileSettings(state, "P", "S").chosen.getValue(it) }
        val seen = seen()
        val made = gesture().made()
        assertNotEquals(seen, seen(), "said again: $isSaidAgain")
        write(made.undo)
        assertEquals(seen, seen(), "said again: $isSaidAgain")
    }

    @Test
    fun aNameIsAsItWasOnceTakenBackWithOneSourceLeft() =
        takenBackOnceAlone({ gestures().renameGroup(group, "Here").made() }, { gestures(null).renameGroup(group, "Everywhere").made() }) { gestures().renameGroup(group, "Ours") }

    @Test
    fun aDeletedGroupHasTheNameItHadOnceTakenBackWithOneSourceLeft() =
        takenBackOnceAlone({ gestures().renameGroup(group, "Here").made() }, { gestures(null).renameGroup(group, "Everywhere").made() }) { gestures().deleteGroup(group) }

    @Test
    fun aRankingIsAsItWasOnceTakenBackWithOneSourceLeft() = listOf(RANKING, GROUP_MODE).forEach { field ->
        fun choose(source: String?, value: String) = ProfileSettings(state, "P", source).set(mapOf(field to OverlayValue.Text(value)))
        takenBackOnceAlone({ choose("S", "one").made() }, { choose(null, "two").made() }) { choose("S", "three") }
    }

    @Test
    fun theOrderOfTheCountriesIsAsItWasOnceTakenBackWithOneSourceLeft() {
        fun lastFirst() = countries("S").map(::Country).let { gestures().moveGroups(listOf(it.last()), after = null, before = it.first()) }
        takenBackOnceAlone({ lastFirst().made() }, { gestures(null).moveGroups(listOf(france), after = belgium, before = null).made() }, ::lastFirst)
    }

    @Test
    fun theOrderOfTheGroupsOfTheUserIsAsItWasOnceTakenBackWithOneSourceLeft() {
        fun lastFirst() = list("S").map { it.container }.filterIsInstance<PersonalGroup>().distinct().let { gestures().moveGroups(listOf(it.last()), after = null, before = it.first()) }
        takenBackOnceAlone({ lastFirst().made() }, { gestures(null).moveGroups(listOf(PersonalGroup("H")), after = group, before = null).made() }, ::lastFirst)
    }

    @Test
    fun whatIsHiddenOrShownIsAsItWasOnceTakenBackWithOneSourceLeft() {
        takenBackOnceAlone({ gestures().hide(listOf(belgium)).made() }, { gestures(null).hide(listOf(belgium)).made() }) { gestures().show(listOf(belgium)) }
        takenBackOnceAlone({ gestures(null).hide(listOf(belgium)).made(); gestures().show(listOf(belgium)).made() }, again = null) { gestures().hide(listOf(belgium)) }
    }

    /** It would come back with the group, over the name that a former version gave it since. */
    @Test
    fun aGroupThatIsDeletedForGoodKeepsNoNameOfOneList() {
        household("S", "T")
        gestures().createGroup(group, "Mine", listOf(s1, t1)).made()
        gestures().renameGroup(group, "Here").made()
        gestures("T").deleteGroup(group).made()
        val delete = gestures().deleteGroup(group).made()
        assertEquals(emptySet(), said("personal_group/P/G").keys.filterTo(HashSet()) { it == NAME || it == own(NAME) })
        write(delete.undo)
        assertEquals("Here", list("S").first { it.container == group }.name)
    }

    /** Former versions wrote the theme of no name in another way: hidden in both, it is shown again by either. */
    @Test
    fun aThemeHiddenUnderBothItsNamesIsShownAgainAtOnce() {
        household("S")
        val both = listOf(Theme(null), Theme(DefaultPosition.OTHER))
        for (asked in both.map(::listOf) + listOf(both)) {
            write(both.map { RecordChange.Element("hidden/P", it.encode(), isIn = true) })
            assertEquals(false, list("S").any { it.container == both.last() })
            val show = gestures().show(asked).made()
            assertEquals(emptySet(), hidden(), "$asked")
            assertEquals(true, list("S").any { it.container == both.last() })
            write(show.undo)
            assertEquals(both.mapTo(HashSet()) { it.encode() }, hidden(), "$asked")
        }
    }

    // --- several

    @Test
    fun aCountryIsHiddenThenShownInOneListAlone() {
        household("S", "T")
        val hide = gestures().hide(listOf(belgium)).made()
        assertEquals(setOf(InSource("S", belgium).encode()), hidden())
        assertEquals(listOf("FR") to listOf("BE", "FR"), countries("S") to countries("T"))
        val show = gestures().show(listOf(belgium)).made()
        assertEquals(listOf("BE", "FR"), countries("S"))
        assertEquals(emptySet(), hidden())
        write(show.undo)
        assertEquals(listOf("FR"), countries("S"))
        write(hide.undo)
        assertEquals(listOf("BE", "FR"), countries("S"))
        assertEquals(emptySet(), hidden())
    }

    @Test
    fun aCountryHiddenEverywhereIsShownInOneListAloneAndHiddenThereAgain() {
        household("S", "T")
        gestures(null).hide(listOf(belgium)).made()
        val show = gestures().show(listOf(belgium)).made()
        assertEquals(setOf(belgium.encode(), InSource("S", belgium, isShown = true).encode()), hidden())
        assertEquals(listOf("BE", "FR") to listOf("FR"), countries("S") to countries("T"))
        val hide = gestures().hide(listOf(belgium)).made()
        assertEquals(listOf("FR"), countries("S"))
        write(hide.undo)
        write(show.undo)
        assertEquals(listOf("FR"), countries("S"))
        assertEquals(setOf(belgium.encode()), hidden())
    }

    /** Whatever another source delivers of it, and one that is added later. */
    @Test
    fun whatIsHiddenFromAChildInOneListIsHiddenFromThemEverywhereButWhereItShowsNow() {
        household("S", "T", "U")
        listOf("S", "T", "U").forEach { say("child_sources/C", mapOf("allowed/$it" to OverlayValue.Integer(1))) }
        val before = hidden("C")
        val hide = gestures(profile = "C").hide(listOf(belgium)).made()
        assertEquals(setOf(InSource("S", belgium).encode(), belgium.encode(), InSource("T", belgium, isShown = true).encode()), hidden("C"))
        assertEquals(listOf("FR"), countries("S", "C"))
        assertEquals(listOf("BE", "FR"), countries("T", "C"))
        write(hide.undo)
        assertEquals(before, hidden("C"))

        // One where it was hidden already, and one that is closed to them, are no exception.
        gestures("T", "C").hide(listOf(belgium)).made()
        assertTrue(InSource("T", belgium, isShown = true).encode() !in hidden("C"))
        assertEquals(setOf(InSource("T", belgium).encode(), belgium.encode(), InSource("S", belgium, isShown = true).encode()), hidden("C"))
    }

    @Test
    fun aSourceClosedToAChildIsNoExceptionToWhatIsHiddenFromThem() {
        household("S", "T")
        say("child_sources/C", mapOf("allowed/S" to OverlayValue.Integer(1), "allowed/T" to OverlayValue.Integer(0)))
        gestures(profile = "C").hide(listOf(belgium)).made()
        assertEquals(setOf(InSource("S", belgium).encode(), belgium.encode()), hidden("C"))
    }

    @Test
    fun aCountryMovesInOneListAlone() {
        household("S", "T")
        assertEquals(listOf("BE", "FR"), countries("S"))
        val move = gestures().moveGroups(listOf(france), after = null, before = belgium).made()
        assertEquals(listOf("FR", "BE") to listOf("BE", "FR"), countries("S") to countries("T"))
        assertTrue(said("order/P/groups").keys.all { it == InSource("S", france).encode() })
        write(move.undo)
        assertEquals(listOf("BE", "FR"), countries("S"))
        assertEquals(emptyMap(), said("order/P/groups"))
    }

    @Test
    fun aGroupIsNamedAndPlacedInOneListAlone() {
        household("S", "T")
        gestures().createGroup(group, "Mine", listOf(s1, t1)).made()
        val other = PersonalGroup("H")
        gestures().createGroup(other, "Other", listOf(s2, t1)).made()
        fun names(source: String) = list(source).filter { it.container is PersonalGroup }.map { it.name }
        assertEquals(listOf<String?>("Mine", "Other") to listOf<String?>("Mine", "Other"), names("S") to names("T"))
        val rename = gestures().renameGroup(group, "Here").made()
        val move = gestures().moveGroups(listOf(other), after = null, before = group).made()
        assertEquals(listOf<String?>("Other", "Here") to listOf<String?>("Mine", "Other"), names("S") to names("T"))
        write(move.undo)
        write(rename.undo)
        assertEquals(listOf<String?>("Mine", "Other") to listOf<String?>("Mine", "Other"), names("S") to names("T"))
    }

    /** Nobody else has it: a former version would go on showing the name of before. */
    @Test
    fun aGroupOfOneListAloneIsRenamedForGood() {
        household("S", "T")
        gestures().createGroup(group, "Mine", listOf(s1)).made()
        gestures().renameGroup(group, "Ours").made()
        assertEquals(OverlayValue.Text("Ours"), said("personal_group/P/G")[NAME])
        assertNull(said("personal_group/P/G")[own(NAME)])
    }

    @Test
    fun aGroupMadeEmptyIsInItsListAlone() {
        household("S", "T")
        val create = gestures().createGroup(group, "Mine", emptyList()).made()
        assertEquals(true to false, shows("S", group) to shows("T", group))
        write(create.undo)
        assertEquals(false, shows("S", group))
    }

    @Test
    fun aGroupThatIsEmptiedStaysInItsList() {
        household("S", "T")
        gestures().createGroup(group, "Mine", listOf(s1, s2, t1)).made()
        gestures().removeFromGroup(group, listOf(s1)).made()
        assertNull(said("personal_group/P/G")[own(SHOWN_IN)], "a channel is left")
        val empty = gestures().removeFromGroup(group, listOf(s2)).made()
        assertEquals(true to true, shows("S", group) to shows("T", group))
        assertEquals(OverlayValue.Integer(1), said("personal_group/P/G")[own(SHOWN_IN)])
        write(empty.undo)
        assertNull(said("personal_group/P/G")[own(SHOWN_IN)])
        assertEquals(listOf("s2"), list("S").single { it.container == group }.channels.map { it.channel.key })
    }

    @Test
    fun aGroupIsDeletedFromOneListAndGoesOnInTheOther() {
        household("S", "T")
        gestures().createGroup(group, "Mine", listOf(s1, s2, t1)).made()
        gestures().moveChannels(group, listOf(s2), after = null, before = s1).made()
        val delete = gestures().deleteGroup(group).made()
        assertEquals(false to true, shows("S", group) to shows("T", group))
        assertEquals(OverlayValue.Text("Mine"), said("personal_group/P/G")[NAME])
        assertEquals(listOf("t1"), list("T").single { it.container == group }.channels.map { it.channel.key })
        write(delete.undo)
        assertEquals(listOf("s2", "s1"), list("S").single { it.container == group }.channels.map { it.channel.key })

        // Then from the other: nobody has it any more.
        gestures().deleteGroup(group).made()
        val last = gestures("T").deleteGroup(group).made()
        assertNull(said("personal_group/P/G")[NAME])
        write(last.undo)
        assertEquals(false to true, shows("S", group) to shows("T", group))
    }

    /** The empty one is of every list, made so by a former version. */
    @Test
    fun aGroupOfOneListAloneOrOfNoneIsDeletedForGood() {
        household("S", "T")
        gestures(null).createGroup(group, "Mine", emptyList()).made()
        assertEquals(true to true, shows("S", group) to shows("T", group))
        val empty = gestures().deleteGroup(group).made()
        assertEquals(false to false, shows("S", group) to shows("T", group))
        assertNull(said("personal_group/P/G")[NAME])
        write(empty.undo)
        assertEquals(true to true, shows("S", group) to shows("T", group))

        gestures().addToGroup(group, listOf(s1)).made()
        val alone = gestures().deleteGroup(group).made()
        assertNull(said("personal_group/P/G")[NAME])
        write(alone.undo)
        assertEquals(listOf("s1"), list("S").single { it.container == group }.channels.map { it.channel.key })
    }

    @Test
    fun theRankingIsChosenForOneListAlone() {
        household("S", "T")
        fun chosen(source: String?) = ProfileSettings(state, "P", source).chosen.getValue(RANKING)
        write(ProfileSettings(state, "P").set(mapOf(RANKING to OverlayValue.Text("country")))!!.changes)
        val set = ProfileSettings(state, "P", "S").set(mapOf(RANKING to OverlayValue.Text("theme"), "simple_names" to OverlayValue.Integer(0))).made()
        assertEquals(listOf("country", "theme", "country").map { OverlayValue.Text(it) }, listOf(null, "S", "T").map(::chosen))
        assertEquals(OverlayValue.Integer(0), said("layout/P")["simple_names"], "of every list")
        write(set.undo)
        assertEquals(mapOf(RANKING to OverlayValue.Text("country")), said("layout/P"))
    }

    @Test
    fun nothingIsDoneInTheListOfASourceThatIsGone() {
        household("S", "T")
        assertNull(gestures("gone").hide(listOf(belgium)))
        assertNull(gestures("gone").moveGroups(listOf(france), after = null, before = belgium))
        assertEquals(emptyList(), gestures("gone").show(listOf(belgium)).changes)
    }
}
