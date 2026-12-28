package io.github.zimbrel.qorvel.tv.live

import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectivePlaylist
import io.github.zimbrel.qorvel.core.overlay.PlaylistChannel
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteAction.LAST_CHANNEL
import io.github.zimbrel.qorvel.core.remote.RemoteAction.NEXT_CHANNEL
import io.github.zimbrel.qorvel.core.remote.RemoteAction.PREVIOUS_CHANNEL
import io.github.zimbrel.qorvel.tv.channels.ChannelGroup
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.listsOf
import org.junit.Assert.assertEquals
import org.junit.Test

/** The channel after and the one before, for what plays from a playlist. */
class PlaylistZappingTest {

    private val samples = List(6) { ListedSample(it + 1, "Channel ${it + 1}", if (it < 3) "FR" else "BE", null) }
    private val gone = Channel("s", "gone")

    private fun of(number: Int) = samples[number - 1].channel

    /** 10 is channel 5, 11 is gone, 12 is not told for the profile may not see it, 13 is channel 2, 14 is channel 6. */
    private val evening = playlist("evening", 10 to of(5), 11 to gone, 13 to of(2), 14 to of(6))

    private fun playlist(id: String, vararg lines: Pair<Int, Channel>) =
        EffectivePlaylist(id, id, lines.map { (number, channel) -> PlaylistChannel(channel, number, null, listOf(channel), isMissing = channel == gone) })

    private fun LiveState<Channel>.after(vararg actions: RemoteAction, playlists: List<EffectivePlaylist> = listOf(evening), row: Int? = null, last: LiveState<Channel>? = null) =
        actions.fold(this) { state, action -> stepLive(listsOf(samples, playlists = playlists).zapped(ChannelRanking.COUNTRY), state, action, last?.channel, last?.group, row).state }

    @Test
    fun theZapGoesRoundThePlaylistInTheOrderOfItsNumbers() {
        val first = openLive(of(5), evening.key)
        assertEquals("over the one gone and the one locked", openLive(of(2), evening.key), first.after(NEXT_CHANNEL))
        assertEquals(openLive(of(6), evening.key), first.after(NEXT_CHANNEL, NEXT_CHANNEL))
        assertEquals("round it", first, first.after(NEXT_CHANNEL, NEXT_CHANNEL, NEXT_CHANNEL))
        assertEquals(openLive(of(6), evening.key), first.after(PREVIOUS_CHANNEL))
        assertEquals("over them again", first, openLive(of(2), evening.key).after(PREVIOUS_CHANNEL))
    }

    /** The same channel is in the list too: its group is the one it was opened in. */
    @Test
    fun outOfThePlaylistTheZapIsThatOfTheList() {
        val fromList = openLive(of(2), listsOf(samples).of(ChannelRanking.COUNTRY).groups.first().key)
        assertEquals(of(3), fromList.after(NEXT_CHANNEL).channel)
        assertEquals("from a group not known", of(3), openLive(of(2)).after(NEXT_CHANNEL).channel)
    }

    /** Gone since it plays: the zap goes on from its place, not from the group it has in the list. */
    @Test
    fun aChannelThatWentWhileItPlayedIsLeftForItsNeighbours() {
        val playing = openLive(of(2), evening.key)
        val since = playlist("evening", 10 to of(5), 14 to of(6))
        assertEquals(openLive(of(6), evening.key), playing.after(NEXT_CHANNEL, playlists = listOf(since), row = 1))
        assertEquals(openLive(of(5), evening.key), playing.after(PREVIOUS_CHANNEL, playlists = listOf(since), row = 1))
    }

    /** Neither the list nor another playlist is opened by a key that asks for the next one of this one. */
    @Test
    fun withNothingElseToPlayThereTheZapStays() {
        val playing = openLive(of(2), evening.key)
        for (left in listOf(playlist("evening"), playlist("evening", 10 to gone), playlist("evening", 10 to gone, 13 to of(2)))) for (key in listOf(NEXT_CHANNEL, PREVIOUS_CHANNEL)) {
            assertEquals("$key in ${left.channels}", playing, playing.after(key, playlists = listOf(left, playlist("other", 1 to of(4))), row = 1))
        }
    }

    @Test
    fun aDeletedPlaylistGivesTheZapBackToTheList() {
        val next = openLive(of(2), evening.key).after(NEXT_CHANNEL, playlists = emptyList())
        assertEquals(of(3), next.channel)
    }

    /** Its own group being hidden, the favourites have it still: they come before a playlist nobody opened. */
    @Test
    fun aChannelOpenedWithoutAGroupIsNotTakenIntoAPlaylist() {
        val groups = listOf(ChannelGroup("favourites", listOf("a", "b"), favourites = true), ChannelGroup("list", listOf("d")), ChannelGroup("playlist/evening", listOf("a", "c"), playlist = true))
        assertEquals(openLive("b", "favourites"), stepLive(groups, openLive("a"), NEXT_CHANNEL).state)
    }

    @Test
    fun theLastChannelComesBackInItsPlaylist() {
        val before = openLive(of(5), evening.key)
        assertEquals(before, openLive(of(4), null).after(LAST_CHANNEL, last = before))
    }

    /** What the list adds, as the channels watched last, takes no playlist away. */
    @Test
    fun theListsWithTheChannelsWatchedLastKeepThePlaylists() {
        val lists = listsOf(samples, playlists = listOf(evening)).withRecent(listOf(of(1)))
        assertEquals(listOf(evening), lists.playlists)
        assertEquals(evening.key, lists.zapped(ChannelRanking.THEME).last().key)
    }
}
