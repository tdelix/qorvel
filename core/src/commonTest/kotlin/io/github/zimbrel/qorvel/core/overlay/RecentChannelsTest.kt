package io.github.zimbrel.qorvel.core.overlay

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RecentChannelsTest {

    private fun channel(key: Int) = Channel("s", "$key")

    private fun shown(vararg keys: Int) = keys.associate { channel(it) to EffectiveChannel("Name $it", it, CountryTheme(null, null), false, null) }

    @Test
    fun theLastWatchedComesFirst() {
        val group = RecentChannels.group(listOf(3, 1, 2).map(::channel), shown(1, 2, 3))
        assertEquals(listOf(3, 1, 2).map(::channel), group?.channels)
        assertEquals(OrderContainer.Recent, group?.container)
        assertNull(group?.name, "named by the app")
    }

    /** Hidden, gone or out of the list of the profile: none of them takes a place. */
    @Test
    fun whatTheListDoesNotShowIsLeftOutBeforeTheCut() {
        val watched = (1..25).map(::channel)
        val listed = shown(*(1..25).filter { it !in setOf(2, 4, 6, 8, 10) }.toIntArray())

        val group = RecentChannels.group(watched, listed)

        assertEquals((1..25).filter { it !in setOf(2, 4, 6, 8, 10) }.map(::channel), group?.channels)
        assertEquals(RecentChannels.SHOWN, group?.channels?.size)
    }

    @Test
    fun twentyAtMost() {
        assertEquals((1..20).map(::channel), RecentChannels.group((1..30).map(::channel), shown(*(1..30).toList().toIntArray()))?.channels)
    }

    @Test
    fun withoutAnythingToShowThereIsNoGroup() {
        assertNull(RecentChannels.group(emptyList(), shown(1, 2)))
        assertNull(RecentChannels.group(listOf(channel(3)), shown(1, 2)))
    }

    /** Computed as it is read: nothing is ever written under its key. */
    @Test
    fun itsKeyIsNotReadBack() {
        assertNull(OrderContainer.decode(OrderContainer.Recent.encode()))
        assertNull(ListItem.decode(OrderContainer.Recent.encode()))
    }
}
