package io.github.zimbrel.qorvel.tv.groups

import io.github.zimbrel.qorvel.core.model.GroupMode.COUNTRY
import io.github.zimbrel.qorvel.core.model.GroupMode.GLOBAL
import io.github.zimbrel.qorvel.tv.groups.GroupsFocus.ENTRIES
import io.github.zimbrel.qorvel.tv.groups.GroupsFocus.GROUPS
import io.github.zimbrel.qorvel.tv.groups.GroupsFocus.MODE
import io.github.zimbrel.qorvel.tv.groups.GroupsKey.BACK
import io.github.zimbrel.qorvel.tv.groups.GroupsKey.DOWN
import io.github.zimbrel.qorvel.tv.groups.GroupsKey.LEFT
import io.github.zimbrel.qorvel.tv.groups.GroupsKey.OK
import io.github.zimbrel.qorvel.tv.groups.GroupsKey.RIGHT
import io.github.zimbrel.qorvel.tv.groups.GroupsKey.UP
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Groups that change while the screen is open: a refresh, a classification that goes on, a correction made from the
 * screen itself. The cursor stays on what it was on, and never acts on something the viewer did not choose.
 */
class GroupsChangingListTest {

    private val belgium = GroupsRow("BE", listOf("gen", "info", "sport"))
    private val france = GroupsRow("FR", listOf("gen", "film", "doc"))
    private val spain = GroupsRow("ES", listOf("gen", "music"))
    private val groups = listOf(belgium, france, spain)

    private fun GroupsState<String>.press(vararg keys: GroupsKey, on: List<GroupsRow<String>> = groups) =
        keys.fold(this) { state, key -> stepGroups(on, state, key).state }

    private fun GroupsState<String>.seen(on: List<GroupsRow<String>>): Triple<GroupsFocus, String?, String?> {
        val position = positionIn(on)
        val group = position.group?.let { on[it] }
        return Triple(position.focus, group?.key, position.entry?.let { group?.entries?.get(it) })
    }

    private val onFrance = openGroups<String>(COUNTRY).press(DOWN)
    private val onFilm = onFrance.press(RIGHT, DOWN)

    @Test
    fun theChosenGroupAndEntryAreFollowedWhenOthersComeOrGo() {
        val grown = listOf(GroupsRow("DE", listOf("gen")), belgium, france.copy(entries = listOf("kids") + france.entries))
        val shrunk = listOf(france.copy(entries = listOf("film", "doc")), spain)
        for (changed in listOf(grown, shrunk)) {
            assertEquals(Triple(GROUPS, "FR", null), onFrance.seen(changed))
            assertEquals(Triple(ENTRIES, "FR", "film"), onFilm.seen(changed))
            assertEquals(Triple(ENTRIES, "FR", "doc"), onFilm.press(DOWN, on = changed).seen(changed))
        }
        assertEquals(Triple(GROUPS, "ES", null), onFrance.press(DOWN, on = shrunk).seen(shrunk))
        assertEquals(Triple(GROUPS, "BE", null), onFrance.press(UP, on = grown).seen(grown))
    }

    @Test
    fun theEntryThatTookThePlaceOfTheOneGoneIsSelected() {
        val withoutFilm = listOf(belgium, france.copy(entries = listOf("gen", "doc")), spain)
        assertEquals(Triple(ENTRIES, "FR", "doc"), onFilm.seen(withoutFilm))
        assertEquals(Triple(ENTRIES, "FR", "gen"), onFilm.press(UP, on = withoutFilm).seen(withoutFilm))
        val shorter = listOf(belgium, france.copy(entries = listOf("gen")), spain)
        assertEquals(Triple(ENTRIES, "FR", "gen"), onFilm.seen(shorter))
    }

    @Test
    fun aGroupGoneGivesItsPlaceToTheNextOneInTheColumnOfGroups() {
        val withoutFrance = listOf(belgium, spain)
        for (state in listOf(onFrance, onFilm)) {
            assertEquals(Triple(GROUPS, "ES", null), state.seen(withoutFrance))
            assertEquals(Triple(GROUPS, "BE", null), state.seen(listOf(belgium)))
            assertEquals(Triple(GROUPS, "BE", null), state.press(UP, on = withoutFrance).seen(withoutFrance))
        }
        assertTrue("the entries are no longer shown", stepGroups(withoutFrance, onFilm, BACK).closes)
    }

    @Test
    fun aGroupWithoutEntriesIsSelectedButNotEntered() {
        val emptied = listOf(belgium, france.copy(entries = emptyList()), spain)
        assertEquals(Triple(GROUPS, "FR", null), onFilm.seen(emptied))
        for (key in listOf(RIGHT, OK)) assertEquals(Triple(GROUPS, "FR", null), onFrance.press(key, on = emptied).seen(emptied))
        assertEquals("not back among the entries by itself", Triple(GROUPS, "FR", null), onFilm.press(LEFT, on = emptied).seen(groups))
    }

    @Test
    fun withoutAnyGroupOnlyTheSelectorAndBackAnswer() {
        val opened = openGroups<String>(COUNTRY)
        assertEquals(Triple(GROUPS, null, null), opened.seen(emptyList()))
        for (key in listOf(DOWN, LEFT, RIGHT, OK)) assertEquals("$key", opened, opened.press(key, on = emptyList()))
        assertTrue(stepGroups(emptyList(), opened, BACK).closes)
        val selector = opened.press(UP, on = emptyList())
        for (key in listOf(DOWN, OK)) assertEquals(Triple(MODE, null, null), selector.press(key, on = emptyList()).seen(emptyList()))
        assertEquals(GLOBAL, selector.press(RIGHT, on = emptyList()).mode)
        assertEquals("once read", Triple(GROUPS, "BE", null), opened.seen(groups))
    }

    @Test
    fun downFromTheSelectorGoesToTheFirstGroupOfTheMoment() {
        val selector = openGroups<String>(COUNTRY).press(UP)
        val changed = listOf(spain, belgium)
        assertEquals(Triple(MODE, "ES", null), selector.seen(changed))
        assertEquals(Triple(GROUPS, "ES", null), selector.press(DOWN, on = changed).seen(changed))
    }
}
