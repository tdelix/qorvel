package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.model.GroupMode
import io.github.zimbrel.qorvel.core.profile.PinPass
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

/** The records of the overlay in their types and scopes, in a real database. Fictive names only. */
class OverlayEditorTest {

    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private val device = OverlayTestDevice("device-a", io)
    private val household = device.editor.household
    private val profile = device.editor.profile("profile")

    @AfterTest
    fun closeDriver() = device.close()

    private fun test(body: suspend TestScope.() -> Unit) = testScope.runTest { body() }

    @Test
    fun everyCorrectionOfAChannelReadsBackWithTheSummaryOfItsTarget() = test {
        household.correctChannel(
            ONE,
            GroupCorrection.Name("Mine"),
            ChannelCorrection.Logo("http://logo.invalid/mine.png"),
            GroupCorrection.InCountry("BE"),
            GroupCorrection.WithTheme("news"),
            ChannelCorrection.Guide(GuideChannel("guide", "one.be")),
        ).issued()

        assertEquals(
            ChannelCorrections(
                name = "Mine",
                logoUrl = "http://logo.invalid/mine.png",
                country = "BE",
                theme = "news",
                guide = GuideChannel("guide", "one.be"),
                deliveredName = "One",
                deliveredLogoUrl = "http://logo.invalid/one.png",
            ),
            household.channel(ONE.item),
        )
        assertEquals(NOTHING, household.channel(TWO.item))
    }

    /** The qualities of one line are one channel to the user: a gesture on it is written on each, at once. */
    @Test
    fun aLineIsHiddenShownAndCorrectedWithAllItsQualities() = test {
        profile.hide(listOf(ONE, TWO)).issued()
        assertEquals(setOf(ONE.item, TWO.item), profile.hidden())
        profile.show(listOf(ONE.item, TWO.item)).issued()
        assertEquals(emptySet(), profile.hidden())

        profile.addFavourite(TWO).issued()
        profile.removeFavourites(listOf(ONE.item, TWO.item)).issued()
        assertEquals(emptySet(), profile.favourites())

        profile.correctChannels(listOf(ONE, TWO), GroupCorrection.Name("Mine"), GroupCorrection.InCountry("BE")).issued()
        listOf(ONE, TWO).forEach {
            val its = household.channel(it.item)
            assertEquals("Mine" to "BE", its.name to its.country)
            assertEquals(it.name, its.deliveredName)
        }
    }

    @Test
    fun theQualitiesOfAChannelAreOneLineUnlessTheProfileOrTheHouseholdSaysOtherwise() = test {
        assertTrue(profile.layout().groupsVariants)
        profile.setVariantsGrouped(false).issued()
        assertFalse(profile.layout().groupsVariants)
        assertTrue(device.editor.profile("another").layout().groupsVariants)

        assertFalse(household.channel(ONE.item).isAlone)
        profile.setAlone(ONE, isAlone = true).issued()
        assertTrue(household.channel(ONE.item).isAlone)
        profile.setAlone(ONE, isAlone = false).issued()
        assertFalse(household.channel(ONE.item).isAlone)
    }

    /** What a child's profile hides, or had hidden, is shown again with its PIN alone. */
    @Test
    fun aChildsProfileShowsNothingAgainWithoutItsPin() = test {
        device.insertChild("small")
        val child = device.editor.profile("small")
        val group = child.createGroup("Mine", position = null, listOf(ONE)).group
        child.hide(ONE).issued()
        child.hide(Country("BE")).issued()
        child.setGroupHidden(group, true).issued()
        val before = device.allFields() to child.hidden()

        for (pass in listOf(null, PinPass("profile"))) {
            for (item in before.second) assertNull(child.show(item, pass))
            assertNull(child.setGroupHidden(group, false, pass))
        }
        assertEquals(before, device.allFields() to child.hidden())
        assertEquals(setOf(ONE.item, Country("BE")), child.hidden())

        child.show(ONE.item, PinPass("small")).issued()
        child.setGroupHidden(group, false, PinPass("small")).issued()
        assertEquals(setOf<ListItem>(Country("BE")), child.hidden())
        assertEquals(false, child.groups().getValue(group).hidden)
    }

    /** They are those of everyone: a child's profile would change the lists of the others. */
    @Test
    fun aChildsProfileCorrectsNothingWithoutItsPin() = test {
        device.insertChild("small")
        val child = device.editor.profile("small")

        for (pass in listOf(null, PinPass("profile"))) {
            assertNull(child.correctChannel(ONE, GroupCorrection.Name("Mine"), pass = pass))
            assertNull(child.correctGroup(GROUP, GroupCorrection.Name("Mine"), pass = pass))
        }
        assertEquals(emptySet<Any>(), device.allFields() + device.allEntries())

        assertNotNull(child.correctChannel(ONE, GroupCorrection.Name("Mine"), pass = PinPass("small"))).issued()
        assertNotNull(child.correctGroup(GROUP, GroupCorrection.Name("Ours"), pass = PinPass("small"))).issued()
        assertEquals("Mine" to "Ours", household.channel(ONE.item).name to household.group(GROUP.item).name)
        assertNotNull(profile.correctChannel(ONE, GroupCorrection.Name(null)), "the others are free to").issued()
        assertNull(household.channel(ONE.item).name)
    }

    @Test
    fun goingBackToTheDeliveredValueLeavesTheOtherCorrections() = test {
        household.correctChannel(ONE, GroupCorrection.Name("Mine"), GroupCorrection.InCountry("BE")).issued()
        household.correctChannel(ONE, GroupCorrection.Name(null)).issued()

        val read = household.channel(ONE.item)
        assertEquals(null to "BE", read.name to read.country)
        assertEquals("One", read.deliveredName)
        val name = device.allFields().single { it.field == "name" }
        assertEquals(OverlayValue.Cleared, name.value, "a write as another, never a row taken away")
    }

    @Test
    fun theGuideAndItsChannelAreWrittenAndClearedAtOneClock() = test {
        suspend fun guideFields() = device.allFields().filter { it.field == "epg_source_id" || it.field == "xmltv_id" }
        household.correctChannel(ONE, ChannelCorrection.Guide(GuideChannel("guide", "one.be"))).issued()
        val cleared = household.correctChannel(ONE, ChannelCorrection.Guide(null)).issued()

        assertEquals(null, household.channel(ONE.item).guide)
        assertEquals(setOf(cleared), guideFields().map { it.hlc }.toSet())
        assertEquals(listOf<OverlayValue>(OverlayValue.Cleared, OverlayValue.Cleared), guideFields().map { it.value })
    }

    @Test
    fun aDeliveredGroupTakesItsOwnCorrections() = test {
        household.correctGroup(GROUP, GroupCorrection.Name("Mine"), GroupCorrection.InCountry("FR"), GroupCorrection.WithTheme("sport")).issued()

        assertEquals(GroupCorrections("Mine", "FR", "sport", deliveredName = "FR| SPORTS"), household.group(GROUP.item))
        assertEquals(NOTHING, household.channel(Channel(GROUP.item.sourceId, GROUP.item.key)), "the same key, as a channel")
    }

    /** Written by a later version, or by a faulty one. */
    @Test
    fun aValueThisVersionDoesNotKnowReadsAsNone() = test {
        val meta = OverlayRecord.ChannelMeta(ONE.item).encode()
        device.fields.write(meta, mapOf("name" to OverlayValue.Integer(1), "epg_source_id" to OverlayValue.Text("guide"))).issued()
        device.fields.write("layout/profile", mapOf("ranking" to OverlayValue.Text("by_mood"), "group_mode" to OverlayValue.Integer(1))).issued()
        device.fields.write("order/profile/groups", mapOf("country/FR" to OverlayValue.Text("V0"), "mood/glad" to OverlayValue.Text("V"))).issued()
        device.sets.add("hidden/profile", listOf("mood/glad", "theme/news")).issued()

        assertEquals(NOTHING, household.channel(ONE.item))
        assertEquals(ListLayout(null, null), profile.layout())
        assertEquals(emptyMap(), profile.positions(OrderContainer.Groups))
        assertEquals(setOf<ListItem>(Theme("news")), profile.hidden())
    }

    @Test
    fun theLayoutOfAProfileKeepsBothChoices() = test {
        assertEquals(ListLayout(null, null), profile.layout())
        ChannelRanking.entries.forEach { ranking ->
            profile.setRanking(ranking).issued()
            assertEquals(ranking, profile.layout().ranking)
        }
        GroupMode.entries.forEach { mode ->
            profile.setGroupMode(mode).issued()
            assertEquals(ListLayout(ChannelRanking.COUNTRY_THEME, mode), profile.layout())
        }
    }

    @Test
    fun everyKindOfItemIsHiddenAndShownAgain() = test {
        val detected = listOf(Country("BE"), Country(null), Theme("news"), Theme(null), CountryTheme("BE", "news"), CountryTheme(null, null))
        profile.hide(ONE).issued()
        profile.hide(GROUP).issued()
        detected.forEach { profile.hide(it).issued() }
        val all: Set<ListItem> = detected.toSet() + ONE.item + GROUP.item
        assertEquals(all, profile.hidden())
        assertEquals("FR| SPORTS", household.group(GROUP.item).deliveredName)

        all.forEach { item ->
            profile.show(item).issued()
            assertEquals(false, item in profile.hidden())
        }
        assertEquals(all.size, device.allEntries().count { it.removedAtMillis != null }, "undone by a removal, no row goes")
    }

    @Test
    fun favouritesAreAddedAndRemoved() = test {
        profile.addFavourite(ONE).issued()
        profile.addFavourite(TWO).issued()
        assertEquals(setOf(ONE.item, TWO.item), profile.favourites())

        profile.removeFavourite(ONE.item).issued()

        assertEquals(setOf(TWO.item), profile.favourites())
        assertEquals("One", household.channel(ONE.item).deliveredName)
    }

    @Test
    fun aPersonalGroupIsCreatedChangedDeletedAndBroughtBack() = test {
        val (group, result) = profile.createGroup("Mine", "V", listOf(ONE, TWO))
        val created = result.issued()
        assertEquals(mapOf(group to PersonalGroupState("Mine", OrderPosition("V", "device-a"), hidden = false)), profile.groups())
        assertEquals(setOf(ONE.item, TWO.item), profile.members(group))
        assertEquals(setOf(created), device.allFields().map { it.hlc }.toSet() + device.allEntries().map { it.tag }, "one gesture, one clock")

        profile.renameGroup(group, "Ours").issued()
        profile.placeGroup(group, "W").issued()
        profile.setGroupHidden(group, true).issued()
        profile.removeMember(group, ONE.item).issued()
        profile.addMembers(group, listOf(THREE)).issued()
        val changed = mapOf(group to PersonalGroupState("Ours", OrderPosition("W", "device-a"), hidden = true))
        assertEquals(changed, profile.groups())
        profile.setGroupHidden(group, false).issued()
        profile.deleteGroup(group).issued()
        assertEquals(emptyMap(), profile.groups())

        profile.renameGroup(group, "Ours").issued()

        assertEquals(changed.mapValues { it.value.copy(hidden = false) }, profile.groups())
        assertEquals(setOf(TWO.item, THREE.item), profile.members(group))
    }

    /** A group of One and Two made here, then what another device does of it by [change]. */
    private suspend fun madeThen(change: suspend ProfileOverlay.(PersonalGroup) -> Unit): CreatedGroup {
        val made = profile.createGroup("Mine", "V", listOf(ONE, TWO))
        OverlayTestDevice("device-b", io).use { other ->
            other.receive(device.allFields(), device.allEntries())
            other.editor.profile("profile").change(made.group)
            device.receive(other.allFields(), other.allEntries())
        }
        return made
    }

    private suspend fun undone(change: suspend ProfileOverlay.(PersonalGroup) -> Unit): Pair<PersonalGroup, UndoneGroup?> =
        madeThen(change).let { it.group to profile.undoGroup(it) }

    private fun UndoneGroup?.written(isKept: Boolean) {
        assertEquals(isKept, assertNotNull(this).isKept)
        assertNotNull(result).issued()
    }

    @Test
    fun aGroupJustMadeIsDeletedUnlessAnotherDeviceAddedToIt() = test {
        val (alone, whole) = undone { }
        whole.written(isKept = false)
        assertFalse(alone in profile.groups())

        val (lost, less) = undone { group -> removeMember(group, TWO.item).issued() }
        less.written(isKept = false)
        assertFalse(lost in profile.groups())

        val (passing, same) = undone { group ->
            addMembers(group, listOf(THREE)).issued()
            removeMember(group, THREE.item).issued()
        }
        same.written(isKept = false)
        assertFalse(passing in profile.groups())

        val (moved, elsewhere) = undone { group ->
            placeGroup(group, "X").issued()
            place(group, mapOf(TWO.item to "V", ONE.item to "W")).issued()
        }
        elsewhere.written(isKept = false)
        assertFalse(moved in profile.groups())
    }

    @Test
    fun aGroupThatAnotherDeviceAddedToStaysWithWhatItAdded() = test {
        val (group, kept) = undone { addMembers(it, listOf(THREE)).issued() }
        kept.written(isKept = true)
        assertEquals("Mine", profile.groups().getValue(group).name)
        assertEquals(setOf(THREE.item), profile.members(group))

        val (again, back) = undone {
            removeMember(it, TWO.item).issued()
            addMembers(it, listOf(TWO)).issued()
        }
        back.written(isKept = true)
        assertEquals(setOf(TWO.item), profile.members(again), "put back by the other device, it is of that one")

        val (twice, both) = undone { addMembers(it, listOf(TWO)).issued() }
        both.written(isKept = true)
        assertEquals(setOf(TWO.item), profile.members(twice), "added there too")
    }

    /** Each of them is as the other device left it. */
    @Test
    fun nothingIsWrittenWhenNothingIsLeftToTakeBack() = test {
        suspend fun untouched(expected: UndoneGroup?, change: suspend ProfileOverlay.(PersonalGroup) -> Unit): PersonalGroup {
            val made = madeThen(change)
            val before = device.allFields() to device.allEntries()
            assertEquals(expected, profile.undoGroup(made))
            assertEquals(before, device.allFields() to device.allEntries())
            return made.group
        }

        val renamed = untouched(null) { renameGroup(it, "Theirs").issued() }
        assertEquals("Theirs", profile.groups().getValue(renamed).name)
        assertEquals(setOf(ONE.item, TWO.item), profile.members(renamed))

        val gone = UndoneGroup(result = null, isKept = false)
        assertFalse(untouched(gone) { deleteGroup(it).issued() } in profile.groups())
        val addedThenDeleted = untouched(gone) {
            addMembers(it, listOf(THREE)).issued()
            deleteGroup(it).issued()
        }
        assertFalse(addedThenDeleted in profile.groups())

        val theirs = untouched(UndoneGroup(result = null, isKept = true)) {
            removeMembers(it, listOf(ONE.item, TWO.item)).issued()
            addMembers(it, listOf(ONE, TWO)).issued()
        }
        assertEquals(setOf(ONE.item, TWO.item), profile.members(theirs))
    }

    /** Received between the reading and the writing, it is read again. */
    @Test
    fun aChannelAddedWhileTheGroupIsTakenBackStays() = test {
        val made = profile.createGroup("Mine", "V", listOf(ONE))
        val added = "'${OverlayRecord.PersonalGroupMeta("profile", made.group).encode()}', '${TWO.item.encode()}', '${Hlc(5, 0, "device-b").encode()}'"
        var transactions = 0
        device.driver.beforeTransaction = {
            // Once the group was read, before the gesture is written.
            if (transactions++ == 1) {
                device.driver.execute(null, "INSERT INTO overlay_set (record_id, element, tag, removed_at) VALUES ($added, NULL)", 0)
            }
        }
        profile.undoGroup(made).written(isKept = true)
        device.driver.beforeTransaction = null
        assertEquals("Mine", profile.groups().getValue(made.group).name)
        assertEquals(setOf(TWO.item), profile.members(made.group))
    }

    @Test
    fun aPersonalGroupGoesBetweenTwoOthers() = test {
        listOf("V", "V", "V", "X").forEachIndexed { at, position -> profile.createGroup("Mine $at", position) }
        suspend fun order() = profile.groups().entries.sortedWith(compareBy({ it.value.position }, { it.key.id })).map { it.key }
        val (a, b, c, d) = order()

        assertNotNull(profile.moveGroup(d, after = null, before = a)).issued()
        assertEquals(listOf(d, a, b, c), order())
        assertNotNull(profile.moveGroup(d, after = a, before = b)).issued()
        assertEquals(listOf(a, d, b, c), order(), "those at one position make room")
        assertNotNull(profile.moveGroup(a, after = c, before = null)).issued()
        assertEquals(listOf(d, b, c, a), order())
        assertNull(profile.moveGroup(b, after = a, before = d), "the other way round")
        profile.deleteGroup(b).issued()
        assertNull(profile.moveGroup(a, after = b, before = c))
    }

    /** A deleted one keeps its place: it may be taken back. */
    @Test
    fun aPersonalGroupComesAfterTheOthersUnlessItIsGivenAPlace() = test {
        val groups = listOf("First", "Second", "Third").map { profile.createGroup(it, position = null).group }
        assertNotNull(profile.moveGroup(groups[2], after = null, before = groups[0])).issued()
        profile.deleteGroup(groups[1]).issued()
        val last = profile.createGroup("Last", position = null).group
        profile.renameGroup(groups[1], "Second").issued()

        assertEquals(listOf(groups[2], groups[0], groups[1], last), profile.groups().entries.sortedBy { it.value.position }.map { it.key })
        assertEquals(4, profile.groups().values.map { it.position?.key }.toSet().size)
    }

    /** The name kept from the list is a field as another: the last write wins, and nothing is lost. */
    @Test
    fun aGroupRenamedElsewhereAfterItsDeletionIsThereAgain() = test {
        OverlayTestDevice("device-b", io).use { other ->
            val group = profile.createGroup("Mine", "V", listOf(ONE)).group
            other.receive(device.allFields(), device.allEntries())
            profile.deleteGroup(group).issued()
            other.now += 1.days
            other.editor.profile("profile").renameGroup(group, "Theirs").issued()

            device.receive(other.allFields(), other.allEntries())

            assertEquals("Theirs", profile.groups().getValue(group).name)
            assertEquals(setOf(ONE.item), profile.members(group))
        }
    }

    @Test
    fun aMoveWritesOneRowAndReadsBackWithItsDevice() = test {
        val containers = listOf(OrderContainer.Favourites, OrderContainer.Groups, PersonalGroup("mine"), GROUP.item, Country("FR"), CountryTheme("FR", "news"))
        containers.forEach { profile.place(it, ONE.item, "V").issued() }
        assertEquals(containers.size, device.allFields().size)
        profile.place(OrderContainer.PreferredCountries, Country("BE"), "A").issued()
        profile.place(OrderContainer.PreferredCountries, Country("FR"), "B").issued()
        profile.place(OrderContainer.PreferredCountries, Country("FR"), null).issued()

        containers.forEach { assertEquals(mapOf<ListItem, OrderPosition>(ONE.item to OrderPosition("V", "device-a")), profile.positions(it)) }
        assertEquals(mapOf<ListItem, OrderPosition>(Country("BE") to OrderPosition("A", "device-a")), profile.positions(OrderContainer.PreferredCountries))
    }

    @Test
    fun aPositionReadsBackWithTheDeviceThatWroteItNotTheOneThatReads() = test {
        OverlayTestDevice("device-b", io).use { other ->
            other.editor.profile("profile").place(OrderContainer.Favourites, ONE.item, "V").issued()
            device.receive(other.allFields(), other.allEntries())
        }

        assertEquals(mapOf<ListItem, OrderPosition>(ONE.item to OrderPosition("V", "device-b")), profile.positions(OrderContainer.Favourites))
    }

    @Test
    fun hidingAChannelWritesTheSetAndTheSummaryAtOneClock() = test {
        val hlc = profile.hide(ONE).issued()

        assertEquals(setOf(hlc), device.allFields().map { it.hlc }.toSet())
        assertEquals(listOf(hlc), device.allEntries().map { it.tag })
    }

    @Test
    fun whatMakesNoSenseIsRefusedBeforeAnythingIsWritten() = test {
        val group = PersonalGroup("mine")
        listOf<suspend () -> Any>(
            { profile.place(OrderContainer.Favourites, ONE.item, "V0") },
            { profile.placeGroup(group, "") },
            { profile.createGroup("Mine", "not a position") },
            { profile.createGroup(" ", "V") },
            { profile.renameGroup(group, "") },
            { profile.addMembers(group, emptyList()) },
            { household.correctChannel(ONE) },
            { household.correctChannel(ONE, GroupCorrection.Name(" ")) },
        ).forEach { gesture -> assertFailsWith<IllegalArgumentException> { gesture() } }

        assertEquals(emptySet<Any>(), device.allFields() + device.allEntries())
    }

    @Test
    fun aCorrectionIsCommonToTheHouseholdWhoeverMadeIt() = test {
        device.editor.household.correctChannel(ONE, GroupCorrection.Name("Mine")).issued()

        val rows = device.allFields()
        assertEquals(setOf<String?>(null), rows.map { assertNotNull(OverlayRecord.decode(it.recordId)).profileId }.toSet())
        assertEquals("Mine", device.editor.household.channel(ONE.item).name)
    }

    /** The overlay has no `profile_id` column, so `ProfileScopeGuard` cannot tell: this test stands for it. */
    @Test
    fun nothingAProfileDoesIsSeenOrChangedByAnother() = test {
        // One starts with the other, or holds a separator: a prefix read too wide, or badly encoded, would mix them.
        val ids = listOf("profile", "profile2", "prof", "profile/x", "profile%2Fx", "")
        val profiles = ids.map(device.editor::profile)
        val untouched = OverlayTestDevice("device-b", io).use { it.editor.profile("profile").everything() }
        val groups = mutableMapOf<ProfileOverlay, PersonalGroup>()

        profiles.forEachIndexed { index, one ->
            val others = profiles - one
            val before = others.map { it.everything() }
            one.setRanking(ChannelRanking.THEME).issued()
            one.setGroupMode(GroupMode.GLOBAL).issued()
            one.hide(ONE).issued()
            one.hide(Country("BE")).issued()
            one.addFavourite(TWO).issued()
            one.place(OrderContainer.Favourites, TWO.item, "V").issued()
            one.place(OrderContainer.Groups, Country("FR"), "V").issued()
            groups[one] = one.createGroup("Group of $index", "V", listOf(THREE)).also { it.result.issued() }.group
            assertEquals(before, others.map { it.everything() }, "after the gestures of '${ids[index]}'")
        }

        profiles.forEachIndexed { index, one ->
            assertEquals(listOf("Group of $index"), one.groups().values.map { it.name })
            val others = profiles - one
            val before = others.map { it.everything() }
            one.show(ONE.item).issued()
            one.show(Country("BE")).issued()
            one.removeFavourite(TWO.item).issued()
            one.place(OrderContainer.Favourites, TWO.item, null).issued()
            one.place(OrderContainer.Groups, Country("FR"), null).issued()
            one.deleteGroup(groups.getValue(one)).issued()
            assertEquals(before, others.map { it.everything() }, "after '${ids[index]}' took its gestures back")
            assertEquals(untouched.copy(first = ListLayout(ChannelRanking.THEME, GroupMode.GLOBAL)), one.everything())
        }
    }

    private suspend fun ProfileOverlay.everything() = Pair(
        layout(),
        listOf(hidden(), favourites(), positions(OrderContainer.Favourites), positions(OrderContainer.Groups), groups().mapValues { it.value to members(it.key) }),
    )

    /** A profile that never chose reads the default, as what is not known does. */
    @Test
    fun theNumbersAreHiddenUntilTheProfileSaysOtherwise() = test {
        val another = device.editor.profile("another")
        assertFalse(profile.layout().showsNumbers)
        profile.setNumbersShown(true).issued()
        assertEquals(ListLayout(null, null, showsNumbers = true), profile.layout(), "that alone")
        assertFalse(another.layout().showsNumbers)
        another.setNumbersShown(false).issued()
        assertTrue(profile.layout().showsNumbers)
        profile.setNumbersShown(false).issued()
        assertFalse(profile.layout().showsNumbers)

        device.fields.write("layout/profile", mapOf("show_numbers" to OverlayValue.Text("some"))).issued()
        assertFalse(profile.layout().showsNumbers)
    }

    /** So are hundreds of categories, hidden then shown again. */
    @Test
    fun manyCategoriesAreHiddenAndShownAgainInOneGestureEach() = test {
        val categories = (1..500).associate { TitleCategory(TitleKind.MOVIES, "source", "$it") to "Category $it" }
        device.failOn("INSERT", "overlay_set", "NEW.element = '${categories.keys.elementAt(299).encode()}'")
        assertFails { profile.hide(categories) }
        assertEquals(emptySet<Any>(), device.allFields() + device.allEntries())
        device.driver.execute(null, "DROP TRIGGER fail_here", 0)

        val at = profile.hide(categories).issued()
        assertEquals(setOf(at), device.allEntries().map { it.tag }.toSet())
        assertEquals(500, device.allEntries().size)
        assertNotNull(profile.show(categories.keys)).issued()
        val removed = device.allEntries().map { it.removedAtMillis }
        assertEquals(500 to 1, removed.size to removed.toSet().size)
        assertNotNull(removed.first())
    }

    /** Hundreds of items hidden at once are one gesture: one clock value, one transaction, all or nothing. */
    @Test
    fun manyItemsAreHiddenInOneGestureWholeOrNotAtAll() = test {
        val channels = (1..500).map { Delivered(Channel("source", "c$it"), "Channel $it") }
        val groups = listOf(Country("BE"), CountryTheme("FR", "sport"))
        device.failOn("INSERT", "overlay_set", "NEW.element = '${channels[299].item.encode()}'")
        assertFails { profile.hide(channels + GROUP, groups) }
        assertEquals(emptySet<Any>(), device.allFields() + device.allEntries())
        device.driver.execute(null, "DROP TRIGGER fail_here", 0)

        var transactions = 0
        val writtenIn = mutableSetOf<Int>()
        device.driver.beforeTransaction = { transactions++ }
        device.driver.beforeExecute = { sql -> if ("overlay_" in sql) writtenIn += transactions }
        val at = profile.hide(channels + GROUP, groups).issued()
        device.driver.beforeTransaction = null
        device.driver.beforeExecute = null

        assertEquals(1, writtenIn.size)
        assertEquals((channels.map { it.item } + GROUP.item + groups).toSet(), profile.hidden())
        assertEquals(setOf(at), device.allEntries().map { it.tag }.toSet())
        assertEquals("Channel 300", household.channel(channels[299].item).deliveredName)
    }

    /** A gesture on thousands of channels, and the one that takes it back, keep the remote waiting for no one. */
    @Test
    fun tenThousandChannelsAreHiddenAndShownAgainQuickly() = test {
        val channels = (1..10_000).map { Delivered(Channel("source", "c$it"), "Channel $it") }
        val hidden = measureTime { profile.hide(channels, emptyList()).issued() }
        val shown = measureTime { profile.show(channels.map { it.item }).issued() }
        println("10 000 channels hidden in $hidden, shown again in $shown")
        assertEquals(emptySet(), profile.hidden())
        assertTrue(hidden < BATCH_BUDGET && shown < BATCH_BUDGET, "$hidden, $shown")
    }

    @Test
    fun favouritesAddedAtOnceKeepTheOrderAskedForAndComeBackWithoutTheirSummary() = test {
        val (first, second) = FractionalIndex.spread("V", null, 2)
        val at = profile.addFavourites(listOf(ONE, TWO), mapOf(TWO.item to first, ONE.item to second)).issued()
        assertEquals(setOf(ONE.item, TWO.item), profile.favourites())
        assertEquals(listOf(TWO.item, ONE.item), profile.positions(OrderContainer.Favourites).entries.sortedBy { it.value }.map { it.key })
        assertEquals(setOf(at), (device.allEntries().map { it.tag } + device.allFields().map { it.hlc }).toSet())

        profile.removeFavourites(listOf(ONE.item, TWO.item)).issued()
        val described = device.allFields()
        val back = profile.putBackFavourites(listOf(ONE.item), mapOf(ONE.item to "X")).issued()
        assertTrue(back > at)
        assertEquals(setOf(ONE.item), profile.favourites())
        val favouritesOrder = OverlayRecord.Order(profile.profileId, OrderContainer.Favourites).encode()
        assertEquals(described.filter { it.recordId != favouritesOrder }.toSet(), device.allFields().filter { it.recordId != favouritesOrder }.toSet(), "the summary untouched")
        assertEquals("X", profile.positions(OrderContainer.Favourites).getValue(ONE.item).key)

        val group = profile.createGroup("Mine", null, listOf(ONE, TWO)).group
        val made = device.allFields().toSet()
        val gone = profile.removeMembers(group, listOf(ONE.item, TWO.item)).issued()
        val returned = profile.putBackMembers(group, listOf(TWO.item), mapOf(TWO.item to "Y")).issued()
        assertTrue(returned > gone)
        assertEquals(setOf(TWO.item), profile.members(group))
        assertEquals("Y", profile.positions(group).getValue(TWO.item).key)
        val order = OverlayRecord.Order(profile.profileId, group).encode()
        assertEquals(made.filter { it.recordId != order }.toSet(), device.allFields().filter { it.recordId != order }.toSet(), "nothing rewritten but the position")
    }

    /** What had no position of its own goes back to the default order. */
    @Test
    fun aPositionTakenBackIsClearedForTheDefaultOrder() = test {
        profile.place(OrderContainer.Favourites, mapOf(ONE.item to "V", TWO.item to "W")).issued()
        profile.place(OrderContainer.Favourites, mapOf(ONE.item to null, TWO.item to "X")).issued()
        assertEquals(mapOf<ListItem, String>(TWO.item to "X"), profile.positions(OrderContainer.Favourites).mapValues { it.value.key })
        assertTrue(device.allFields().any { it.field == ONE.item.encode() && it.value == OverlayValue.Cleared })
    }

    @Test
    fun personalGroupsMoveTogetherBetweenTwoOthers() = test {
        val (a, b, c, d) = listOf("A", "B", "C", "D").map { profile.createGroup(it, null).group }
        profile.placeGroups(assertNotNull(profile.groupPlaces(listOf(d, b), after = a, before = c))).issued()
        assertEquals(listOf("A", "D", "B", "C"), profile.groups().values.sortedBy { it.position }.map { it.name })
        profile.placeGroups(assertNotNull(profile.groupPlaces(listOf(c, a), after = null, before = d))).issued()
        assertEquals(listOf("C", "A", "D", "B"), profile.groups().values.sortedBy { it.position }.map { it.name })
        assertNull(profile.groupPlaces(listOf(d), after = PersonalGroup("gone"), before = null))
    }

    /** The set, the summary and the fields are one gesture. */
    @Test
    fun aFailureAnywhereInAGestureWritesNothingOfIt() = test {
        device.failOn("INSERT", "overlay_field", "NEW.field = 'delivered_logo'")

        assertFails { profile.hide(ONE) }
        assertFails { profile.addFavourite(ONE) }
        assertFails { profile.createGroup("Mine", "V", listOf(ONE)) }
        assertFails { household.correctChannel(ONE, GroupCorrection.Name("Mine")) }

        assertEquals(emptySet<Any>(), device.allFields() + device.allEntries())
    }

    @Test
    fun aDeviceWhoseTimeIsWrongSaysSoForEveryGestureAndWritesNothing() = test {
        device.now = OverlayTestDevice.BUILD - 1.milliseconds
        val group = PersonalGroup("mine")

        listOf<suspend () -> HlcResult?>(
            { household.correctChannel(ONE, GroupCorrection.Name("Mine")) },
            { household.correctGroup(GROUP, GroupCorrection.Name("Mine")) },
            { profile.setRanking(ChannelRanking.THEME) },
            { profile.setGroupMode(GroupMode.GLOBAL) },
            { profile.hide(ONE) },
            { profile.hide(Country("BE")) },
            { profile.show(ONE.item) },
            { profile.addFavourite(ONE) },
            { profile.removeFavourite(ONE.item) },
            { profile.place(OrderContainer.Favourites, ONE.item, "V") },
            { profile.createGroup("Mine", "V", listOf(ONE)).result },
            { profile.renameGroup(group, "Ours") },
            { profile.placeGroup(group, "V") },
            { profile.setGroupHidden(group, true) },
            { profile.deleteGroup(group) },
            { profile.addMembers(group, listOf(ONE)) },
            { profile.removeMember(group, ONE.item) },
        ).forEach { gesture -> assertIs<HlcResult.ClockBeforeBuild>(gesture()) }

        assertEquals(emptySet<Any>(), device.allFields() + device.allEntries())
    }

    @Test
    fun noLogoAddressIsPrinted() = test {
        household.correctChannel(ONE, ChannelCorrection.Logo("http://logo.invalid/mine.png")).issued()

        val printed = listOf(ONE, ChannelCorrection.Logo("http://logo.invalid/mine.png"), household.channel(ONE.item)).joinToString()
        assertTrue("logo.invalid" !in printed, printed)

        val fields = device.editor.fields(OverlayRecord.ChannelMeta(ONE.item)).values
        assertTrue(fields.any { "logo.invalid" in ((it.value as? OverlayValue.Text)?.value.orEmpty()) }, "nothing to hide")
        assertTrue("logo.invalid" !in fields.joinToString(), fields.joinToString())
    }

    private companion object {
        val ONE = Delivered(Channel("source", "t:one"), "One", "http://logo.invalid/one.png")
        val TWO = Delivered(Channel("source", "t:two"), "Two")
        val THREE = Delivered(Channel("other/source", "n:3"), "Three")
        val GROUP = Delivered(ProviderGroup("source", "FR| SPORTS"), "FR| SPORTS")
        /** Far above what it takes on the JVM; the emulator measures the device. */
        val BATCH_BUDGET = 5.seconds
        val NOTHING = ChannelCorrections(null, null, null, null, null, null, null)
    }
}
