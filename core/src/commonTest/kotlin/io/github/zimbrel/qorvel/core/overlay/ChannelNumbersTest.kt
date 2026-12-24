package io.github.zimbrel.qorvel.core.overlay

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ChannelNumbersTest {

    private fun typed(vararg digits: Int) = digits.fold(NumberEntry.NONE) { entry, digit -> entry.type(digit) }

    @Test
    fun theDigitsMakeTheNumberUpToSix() {
        assertEquals(123, typed(1, 2, 3).value)
        assertEquals("123", typed(1, 2, 3).digits)
        assertEquals(123456, typed(1, 2, 3, 4, 5, 6, 7).value)
    }

    @Test
    fun leadingZerosChangeNothingAndZeroAloneIsShown() {
        assertEquals("7", typed(0, 0, 7).digits)
        assertEquals(7, typed(0, 0, 7).value)
        assertEquals(654321, typed(0, 6, 5, 4, 3, 2, 1).value, "a leading zero takes no place")
        assertEquals("0", typed(0).digits)
        assertEquals(0, typed(0, 0).value)
    }

    // --- finding a channel

    private val one = ProviderGroup("s", "one")
    private val two = ProviderGroup("s", "two")
    private val other = ProviderGroup("t", "other")

    private fun channel(source: String, key: String) = Channel(source, key)

    private fun shown(number: Int, delivered: Boolean = true) = EffectiveChannel("Name $number", number, CountryTheme(null, null), false, null, delivered)

    private fun find(
        number: Int,
        groups: List<EffectiveGroup>,
        channels: Map<Channel, EffectiveChannel>,
        playing: Channel? = null,
        group: String? = null,
    ) = ChannelNumbers.find(number, groups, channels, playing, group)

    @Test
    fun zeroAndANumberNoChannelHasLeadNowhere() {
        val a = channel("s", "a")
        val groups = listOf(EffectiveGroup(one, "One", listOf(a)))
        assertNull(find(0, groups, mapOf(a to shown(0, delivered = false))))
        assertNull(find(5, groups, mapOf(a to shown(4))))
        assertEquals(NumberedChannel(a, one.encode()), find(4, groups, mapOf(a to shown(4))))
    }

    /** A hidden channel, or one for adults while they are locked, is not in the list: a group naming it does not make it found. */
    @Test
    fun aChannelTheListDoesNotShowIsNotFound() {
        val a = channel("s", "a")
        assertNull(find(4, listOf(EffectiveGroup(one, "One", listOf(a))), emptyMap()))
    }

    @Test
    fun theNumberSoughtIsTheOneShownWhetherTheProviderGaveItOrNot() {
        val a = channel("s", "a")
        val b = channel("s", "b")
        val groups = listOf(EffectiveGroup(one, "One", listOf(a, b)))
        val channels = mapOf(a to shown(101), b to shown(2, delivered = false))
        assertEquals(b, find(2, groups, channels)?.channel)
        assertEquals(a, find(101, groups, channels)?.channel)
        assertNull(find(1, groups, channels), "a numbered channel is not found by its rank")
    }

    /** Each source numbers from 1. */
    @Test
    fun theSourceOfTheChannelPlayingComesFirst() {
        val first = channel("s", "a")
        val ofOther = channel("t", "a")
        val groups = listOf(EffectiveGroup(one, "One", listOf(first)), EffectiveGroup(other, "Other", listOf(ofOther)))
        // Even against a number of the provider and against the group playing.
        val channels = mapOf(first to shown(3, delivered = false), ofOther to shown(3))
        assertEquals(ofOther, find(3, groups, channels, playing = channel("t", "x"), group = one.encode())?.channel)
        assertEquals(first, find(3, groups, channels, playing = channel("s", "x"), group = other.encode())?.channel)
    }

    @Test
    fun thenANumberOfTheProviderComesBeforeARank() {
        val ranked = channel("s", "a")
        val numbered = channel("s", "b")
        val groups = listOf(EffectiveGroup(one, "One", listOf(ranked)), EffectiveGroup(two, "Two", listOf(numbered)))
        val channels = mapOf(ranked to shown(3, delivered = false), numbered to shown(3))
        assertEquals(numbered, find(3, groups, channels, playing = channel("s", "x"), group = one.encode())?.channel)
    }

    @Test
    fun thenTheGroupPlayingThenTheOrderOfTheList() {
        val first = channel("s", "a")
        val second = channel("s", "b")
        val groups = listOf(EffectiveGroup(one, "One", listOf(first)), EffectiveGroup(two, "Two", listOf(second)))
        val channels = mapOf(first to shown(3), second to shown(3))
        assertEquals(NumberedChannel(second, two.encode()), find(3, groups, channels, playing = channel("s", "x"), group = two.encode()))
        assertEquals(NumberedChannel(first, one.encode()), find(3, groups, channels, playing = channel("s", "x"), group = null))
        assertEquals(second, find(3, groups.asReversed(), channels)?.channel, "the order is that of the groups")
    }

    /** A favourite has a second row: outside the group playing, the zap goes on from its own group. */
    @Test
    fun theGroupIsTheOnePlayingElseTheChannelsOwn() {
        val a = channel("s", "a")
        val favourites = EffectiveGroup(OrderContainer.Favourites, null, listOf(a))
        val mine = EffectiveGroup(PersonalGroup("mine"), "Mine", listOf(a))
        val own = EffectiveGroup(one, "One", listOf(a))
        val channels = mapOf(a to shown(7))
        assertEquals(favourites.key, find(7, listOf(favourites, mine, own), channels, group = favourites.key)?.group)
        assertEquals(own.key, find(7, listOf(favourites, mine, own), channels, group = two.encode())?.group)
        assertEquals(favourites.key, find(7, listOf(favourites, mine), channels)?.group, "without a group of its own, the first")
    }

    /** The channels watched last are a row more: outside the group playing, the zap goes on from the channel's own group. */
    @Test
    fun theRecentChannelsAreNotTheGroupOfANumber() {
        val a = channel("s", "a")
        val recent = EffectiveGroup(OrderContainer.Recent, null, listOf(a))
        val own = EffectiveGroup(one, "One", listOf(a))
        val channels = mapOf(a to shown(7))
        assertEquals(own.key, find(7, listOf(recent, own), channels)?.group)
        assertEquals(recent.key, find(7, listOf(recent, own), channels, group = recent.key)?.group, "the group playing")
        val mine = EffectiveGroup(PersonalGroup("mine"), "Mine", listOf(a))
        assertEquals(mine.key, find(7, listOf(recent, mine), channels)?.group, "kept by the user alone")
    }

    /** A line stands for each of its qualities: the number of another one leads to it, which plays that one. */
    @Test
    fun theNumberOfAnotherQualityLeadsToItsLine() {
        val a = channel("s", "a")
        val b = channel("s", "b")
        val c = channel("s", "c")
        val qualities = listOf(Variant(a, "A FHD", 1, true, "FHD"), Variant(b, "A HD", 7, true, "HD"))
        val groups = listOf(EffectiveGroup(one, "One", listOf(a, c)))
        val channels = mapOf(a to shown(1).copy(variants = qualities), c to shown(2))

        assertEquals(NumberedChannel(a, one.encode(), variant = b), find(7, groups, channels))
        assertEquals(NumberedChannel(a, one.encode()), find(1, groups, channels))
        assertEquals(NumberedChannel(c, one.encode()), find(2, groups, channels))
    }

    // --- from a playlist

    private val a = channel("s", "a")
    private val b = channel("t", "b")
    private val c = channel("s", "c")

    /** 100 is b, 101 is gone, 102 is not told for the profile may not see it, 103 is a. */
    private val evening = EffectivePlaylist("evening", "Evening", listOf(line(b, 100), line(channel("s", "gone"), 101, isMissing = true), line(a, 103)))
    private val listed = listOf(EffectiveGroup(one, "One", listOf(a, c)), EffectiveGroup(other, "Other", listOf(b)))
    private val details = mapOf(a to shown(1), b to shown(2), c to shown(100))

    private fun line(channel: Channel, number: Int, isMissing: Boolean = false) = PlaylistChannel(channel, number, null, listOf(channel), isMissing)

    private fun findIn(playlist: String?, number: Int, playlists: List<EffectivePlaylist> = listOf(evening)) =
        ChannelNumbers.find(number, listed, details, playing = b, playlist, playlists)

    @Test
    fun aNumberTypedInAPlaylistIsOneOfItsOwn() {
        assertEquals(NumberedChannel(a, evening.key), findIn(evening.key, 103))
        assertEquals(NumberedChannel(b, evening.key), findIn(evening.key, 100), "the list has another 100")
    }

    /** The list has channels of these numbers, or could have: none of them is opened. */
    @Test
    fun aNumberThePlaylistDoesNotHaveLeadsNowhere() {
        assertNull(findIn(evening.key, 1), "a number of the list")
        assertNull(findIn(evening.key, 101), "a channel that is gone")
        assertNull(findIn(evening.key, 102), "a channel the profile may not see")
        assertNull(findIn(evening.key, 0))
        assertNull(findIn("playlist/empty", 1, listOf(EffectivePlaylist("empty", "Empty", emptyList()))), "nothing in it")
    }

    /** Nor once the playlist was deleted: what plays from it is then a channel of the list as any other. */
    @Test
    fun outOfAPlaylistItsNumbersAreNotThoseOfTheList() {
        assertEquals(NumberedChannel(c, one.encode()), findIn(one.encode(), 100))
        assertNull(findIn(one.encode(), 103))
        assertEquals(NumberedChannel(a, one.encode()), findIn(evening.key, 1, playlists = emptyList()))
    }

    @Test
    fun noGroupHasTheKeyOfAPlaylist() {
        val group = PersonalGroup("evening").encode()
        assertEquals(listOf(evening.key), (listed.map { it.key } + group + evening.key).filter { it == evening.key })
        assertNull(OrderContainer.decode(evening.key))
    }
}
