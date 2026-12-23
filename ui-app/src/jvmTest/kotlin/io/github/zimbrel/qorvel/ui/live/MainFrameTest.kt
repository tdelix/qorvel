package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.tv.live.LiveFailure
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.ui.HeightClass
import io.github.zimbrel.qorvel.ui.WidthClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MainFrameTest {
    @Test
    fun theMenuIsFiveEntriesInOrder() {
        assertEquals(listOf("TV", "GUIDE", "MOVIES", "SEARCH", "SETTINGS"), MainEntry.entries.map { it.name })
    }

    @Test
    fun theMenuIsAtTheBottomOnlyOfANarrowWindowHeldUpright() {
        assertTrue(menuAtBottom(WidthClass.COMPACT, HeightClass.REGULAR))
        assertFalse(menuAtBottom(WidthClass.COMPACT, HeightClass.SHORT))
        assertFalse(menuAtBottom(WidthClass.MEDIUM, HeightClass.REGULAR))
        assertFalse(menuAtBottom(WidthClass.EXPANDED, HeightClass.REGULAR))
    }

    @Test
    fun aFailedChannelOffersToTryAgainAndToGoOn() {
        val choices = LiveFailure.Stream(PlaybackError.NETWORK).choices()
        assertTrue(choices.retry && choices.next)
    }

    @Test
    fun aRefusedConnectionOffersToTryAgainOnly() {
        val limit = LiveFailure.Stream(PlaybackError.LIMIT_REACHED).choices()
        assertTrue(limit.retry)
        assertFalse(limit.next)
        val portal = LiveFailure.Address(NetException.HttpStatus(509)).choices()
        assertFalse(portal.next, "the portal's own limit is the same case")
    }
}
