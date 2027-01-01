package io.github.zimbrel.qorvel.tv.organize

import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.tv.channels.ChannelGroup
import io.github.zimbrel.qorvel.tv.organize.BatchAction.ADD_FAVOURITES
import io.github.zimbrel.qorvel.tv.organize.BatchAction.ADD_TO_GROUP
import io.github.zimbrel.qorvel.tv.organize.BatchAction.ADD_TO_PLAYLIST
import io.github.zimbrel.qorvel.tv.organize.BatchAction.HIDE
import io.github.zimbrel.qorvel.tv.organize.BatchAction.MOVE
import io.github.zimbrel.qorvel.tv.organize.BatchAction.REMOVE_FAVOURITES
import io.github.zimbrel.qorvel.tv.organize.BatchAction.REMOVE_FROM_GROUP
import org.junit.Assert.assertEquals
import org.junit.Test

/** An action is offered for what is ticked only when it holds for each item of it: nothing is done to a part in silence. */
class SelectionActionsTest {

    private val favourites = ChannelGroup("FAV", listOf(1, 2), favourites = true)
    private val evening = ChannelGroup("M1", listOf(1, 3), personal = true)
    private val night = ChannelGroup("M2", listOf(4), personal = true)
    private val france = ChannelGroup("FR", listOf(1, 2, 3))
    private val belgium = ChannelGroup("BE", listOf(4, 5))
    private val frSport = ChannelGroup("FR/sport", listOf(6), country = Country("FR"))
    private val frNews = ChannelGroup("FR/news", listOf(7), country = Country("FR"))
    private val beSport = ChannelGroup("BE/sport", listOf(8), country = Country("BE"))
    private val groups = listOf(favourites, evening, night, france, belgium)
    private val themes = listOf(favourites, frSport, frNews, beSport)

    private fun offered(selection: Selection<Int>, here: ChannelGroup<Int> = france, groups: List<ChannelGroup<Int>> = this.groups) =
        batchActions(selection, groups, here)

    @Test
    fun channelsAlone() {
        assertEquals(listOf(HIDE, MOVE, ADD_TO_GROUP, ADD_TO_PLAYLIST, ADD_FAVOURITES), offered(Selection(channels = setOf(2, 3))))
        assertEquals("not all in the group of the remote", listOf(HIDE, ADD_TO_GROUP, ADD_TO_PLAYLIST, ADD_FAVOURITES), offered(Selection(channels = setOf(3, 4))))
        assertEquals("all favourites already", listOf(HIDE, MOVE, ADD_TO_GROUP, ADD_TO_PLAYLIST, REMOVE_FAVOURITES), offered(Selection(channels = setOf(1, 2))))
        assertEquals(
            "the personal group of the remote has them all",
            listOf(HIDE, MOVE, ADD_TO_GROUP, ADD_TO_PLAYLIST, REMOVE_FROM_GROUP, ADD_FAVOURITES),
            offered(Selection(channels = setOf(1, 3)), here = evening),
        )
        assertEquals("one is not in it", listOf(HIDE, ADD_TO_GROUP, ADD_TO_PLAYLIST, ADD_FAVOURITES), offered(Selection(channels = setOf(1, 2, 3)), here = evening))
    }

    /** Out of a group that the app makes and out of a playlist too: another one may be filled from it. */
    @Test
    fun aPlaylistIsFilledFromAnyGroup() {
        val recent = ChannelGroup("REC", listOf(1), recent = true)
        val playlist = ChannelGroup("P1", listOf(1), playlist = true)
        for (here in listOf(favourites, recent, playlist)) {
            assertEquals(here.key, true, ADD_TO_PLAYLIST in offered(Selection(channels = setOf(1)), here, listOf(playlist, recent) + groups))
        }
    }

    @Test
    fun groupsAloneMoveAmongTheSame() {
        assertEquals(listOf(HIDE, MOVE), offered(Selection(groups = setOf("FR", "BE"))))
        assertEquals("themes of one country", listOf(HIDE, MOVE), offered(Selection(groups = setOf("FR/sport", "FR/news")), groups = themes))
        assertEquals("themes of two countries", listOf(HIDE), offered(Selection(groups = setOf("FR/sport", "BE/sport")), groups = themes))
        assertEquals("a country folded does not move", listOf(HIDE), offered(Selection(countries = setOf(Country("BE"))), groups = themes))
        assertEquals("nor with a theme", listOf(HIDE), offered(Selection(groups = setOf("FR/sport"), countries = setOf(Country("BE"))), groups = themes))
    }

    @Test
    fun personalGroupsAloneOnlyMove() {
        assertEquals(listOf(MOVE), offered(Selection(groups = setOf("M1", "M2"))))
    }

    @Test
    fun channelsAndGroupsAreOnlyHidden() {
        assertEquals(listOf(HIDE), offered(Selection(channels = setOf(1), groups = setOf("BE"))))
        assertEquals("a country folded", listOf(HIDE), offered(Selection(channels = setOf(1), countries = setOf(Country("BE"))), groups = themes))
    }

    @Test
    fun aPersonalGroupWithAnythingElseOffersNothing() {
        assertEquals(emptyList<BatchAction>(), offered(Selection(channels = setOf(1), groups = setOf("M1"))))
        assertEquals(emptyList<BatchAction>(), offered(Selection(groups = setOf("M1", "FR"))))
        assertEquals(emptyList<BatchAction>(), offered(Selection(groups = setOf("FR/sport", "M1"), countries = setOf(Country("BE"))), groups = themes + evening))
    }

    @Test
    fun whatIsNotInTheListCountsForNothing() {
        assertEquals(emptyList<BatchAction>(), offered(Selection(channels = setOf(99), groups = setOf("GONE"), countries = setOf(Country("IT")))))
        assertEquals("a group gone leaves the channels alone", listOf(HIDE, MOVE, ADD_TO_GROUP, ADD_TO_PLAYLIST, ADD_FAVOURITES), offered(Selection(channels = setOf(3), groups = setOf("GONE"))))
        assertEquals(SelectionCount(1, 2), Selection(channels = setOf(3, 99), groups = setOf("FR", "GONE"), countries = setOf(Country("FR"), Country("IT"))).presentIn(groups + frSport))
    }
}
