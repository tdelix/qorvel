package io.github.zimbrel.qorvel.tv.live

import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.Variant
import io.github.zimbrel.qorvel.core.remote.Gesture
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteAction.CHANNEL_LIST
import io.github.zimbrel.qorvel.core.remote.RemoteAction.GUIDE
import io.github.zimbrel.qorvel.core.remote.RemoteAction.HIDE_OVERLAY_OR_CHANNEL_LIST
import io.github.zimbrel.qorvel.core.remote.RemoteAction.INFO_BANNER
import io.github.zimbrel.qorvel.core.remote.RemoteAction.LAST_CHANNEL
import io.github.zimbrel.qorvel.core.remote.RemoteAction.MINI_GUIDE
import io.github.zimbrel.qorvel.core.remote.RemoteAction.NEXT_CHANNEL
import io.github.zimbrel.qorvel.core.remote.RemoteAction.PAUSE_LIVE
import io.github.zimbrel.qorvel.core.remote.RemoteAction.PREVIOUS_CHANNEL
import io.github.zimbrel.qorvel.core.remote.RemoteAction.SEARCH
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.core.remote.RemoteMapping
import io.github.zimbrel.qorvel.tv.channels.ChannelGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Instant

/**
 * The live screen's transitions. A new channel shows the banner, a pause and a failure too, and Back without a banner
 * opens the list.
 */
class LiveReducerTest {

    /** As many channels as step-direct-trace.txt walks through; it opens on the sixth. */
    private val channels = List(21) { "channel-$it" }
    private val whole = listOf(ChannelGroup(ALL, channels))
    private val hexa = channels[5]
    private val mapping = RemoteMapping()

    private fun LiveState<String>.after(vararg actions: RemoteAction, on: List<String> = channels) = through(*actions, groups = listOf(ChannelGroup(ALL, on)))

    private fun LiveState<String>.through(vararg actions: RemoteAction, groups: List<ChannelGroup<String>>) =
        actions.fold(this) { state, action -> stepLive(groups, state, action).state }

    private fun openLive(channel: String) = openLive(channel, ALL)

    /** What the default table makes of [keyCode], banner visible or not. */
    private fun LiveState<String>.actionFor(keyCode: Int): RemoteAction =
        checkNotNull(mapping.actionFor(if (bannerVisible) RemoteContext.LIVE_OVERLAY else RemoteContext.LIVE, keyCode, Gesture.SHORT))

    @Test
    fun opensPlayingWithTheBanner() {
        assertEquals(LiveState(hexa, bannerVisible = true, paused = false, ALL), openLive(hexa))
    }

    /** Typed while it plays, the number of the channel shows its banner and touches nothing else; it plays on. */
    @Test
    fun theNumberOfTheChannelPlayingShowsItsBanner() {
        val paused = openLive(hexa).copy(bannerVisible = false, paused = true)
        assertEquals(paused.copy(bannerVisible = true), paused.tuneTo(hexa, "other"))
    }

    @Test
    fun theNumberOfTheChannelOfAReplayGivesItsLiveBack() {
        val replaying = openLive(hexa).copy(bannerVisible = false, replay = LiveReplay(ReplaySlot(Instant.fromEpochSeconds(0), Instant.fromEpochSeconds(60)), "Film"))
        assertEquals(openLive(hexa), replaying.tuneTo(hexa, ALL))
    }

    @Test
    fun theNumberOfAnotherChannelOpensItInItsGroup() {
        assertEquals(openLive(channels[3], "other"), openLive(hexa).copy(bannerVisible = false).tuneTo(channels[3], "other"))
    }

    @Test
    fun zappingGoesToTheNeighbourAndShowsTheBanner() {
        for (banner in listOf(true, false)) {
            val state = openLive(hexa).copy(bannerVisible = banner)
            assertEquals(openLive(channels[4]), state.after(PREVIOUS_CHANNEL))
            assertEquals(openLive(channels[6]), state.after(NEXT_CHANNEL))
        }
    }

    @Test
    fun zappingWrapsAroundBothWays() {
        assertEquals(channels.last(), openLive(channels.first()).after(PREVIOUS_CHANNEL).channel)
        assertEquals(channels.first(), openLive(channels.last()).after(NEXT_CHANNEL).channel)
    }

    @Test
    fun okShowsTheBannerThenOpensItInFull() {
        val hidden = openLive(hexa).copy(bannerVisible = false)
        assertEquals(openLive(hexa), hidden.after(INFO_BANNER))
        assertEquals(openLive(hexa).copy(bannerOpen = true), openLive(hexa).after(INFO_BANNER))
    }

    @Test
    fun backHidesTheBannerThenOpensTheList() {
        val hidden = openLive(hexa).copy(bannerVisible = false)
        assertEquals(LiveStep(hidden, opensList = false), stepLive(whole, openLive(hexa), HIDE_OVERLAY_OR_CHANNEL_LIST))
        assertEquals(LiveStep(hidden, opensList = true), stepLive(whole, hidden, HIDE_OVERLAY_OR_CHANNEL_LIST))
    }

    @Test
    fun leftOpensTheListAndHidesTheBanner() {
        val step = stepLive(whole, openLive(hexa), CHANNEL_LIST)
        assertEquals(LiveStep(openLive(hexa).copy(bannerVisible = false), opensList = true), step)
        for (action in RemoteAction.entries - CHANNEL_LIST) {
            assertFalse("$action", stepLive(whole, openLive(hexa), action).opensList)
        }
    }

    /** With the group it played in, as long as that one still has it; without it, the zap finds one as for a number. */
    @Test
    fun theLastChannelPlaysUnderItsBannerInTheGroupItPlayedIn() {
        val away = LiveState(hexa, bannerVisible = false, paused = true, ALL)
        assertEquals(openLive(channels[17], ALL), stepLive(whole, away, LAST_CHANNEL, last = channels[17], lastGroup = ALL).state)
        val replay = LiveReplay(ReplaySlot(Instant.fromEpochSeconds(0), Instant.fromEpochSeconds(3600)), "The news")
        assertEquals("from a replay", openLive(channels[17], ALL), stepLive(whole, away.copy(replay = replay), LAST_CHANNEL, last = channels[17], lastGroup = ALL).state)
        assertEquals("group unknown", openLive(channels[17], null), stepLive(whole, away, LAST_CHANNEL, last = channels[17]).state)
        assertEquals("group gone", openLive(channels[17], null), stepLive(whole, away, LAST_CHANNEL, last = channels[17], lastGroup = "gone").state)
        assertEquals("without one", LiveStep(away), stepLive(whole, away, LAST_CHANNEL, last = null))
    }

    /** There is no smaller guide: what asks for it has the grid. */
    @Test
    fun theGuideOpensOverWhatPlaysItsBannerGone() {
        for (action in listOf(GUIDE, MINI_GUIDE)) for (state in listOf(openLive(hexa), openLive(hexa).copy(paused = true))) {
            assertEquals("$action", LiveStep(state.copy(bannerVisible = false), opensGuide = true), stepLive(whole, state, action))
        }
    }

    @Test
    fun theSearchOpensInTheSameWay() {
        assertEquals(LiveStep(openLive(hexa).copy(bannerVisible = false), opensSearch = true), stepLive(whole, openLive(hexa), SEARCH))
    }

    @Test
    fun otherActionsChangeNothing() {
        val handled = setOf(PREVIOUS_CHANNEL, NEXT_CHANNEL, INFO_BANNER, HIDE_OVERLAY_OR_CHANNEL_LIST, CHANNEL_LIST, PAUSE_LIVE, GUIDE, MINI_GUIDE, SEARCH, RemoteAction.MENU)
        val playing = openLive(hexa)
        for (state in listOf(playing, playing.copy(bannerVisible = false), playing.copy(paused = true))) {
            for (action in RemoteAction.entries - handled) assertEquals("$action", state, state.after(action))
        }
    }

    /**
     * step-direct-trace.txt: 2,000 keys drawn at random, each with the channel index, whether the banner shows and whether
     * the key opened the list (0 or 1). It was recorded when a zap left the banner as it was, Back without a banner did
     * nothing and OK hid the banner, and before Right opened the guide: the expected step corrects all four, and each step starts from the recorded state, not from the previous result.
     */
    @Test
    fun followsTheRecordedKeysStepByStep() {
        val keys = mapOf(
            "U" to RemoteKeys.DPAD_UP, "D" to RemoteKeys.DPAD_DOWN, "L" to RemoteKeys.DPAD_LEFT, "R" to RemoteKeys.DPAD_RIGHT,
            "P" to RemoteKeys.CHANNEL_UP, "M" to RemoteKeys.CHANNEL_DOWN, "OK" to RemoteKeys.DPAD_CENTER, "B" to RemoteKeys.BACK,
        )
        val trace = checkNotNull(javaClass.getResource("/live/step-direct-trace.txt")).readText().trim().lines()
        assertEquals(2000, trace.size)
        var before = openLive(hexa)
        trace.forEachIndexed { index, line ->
            val (key, channel, banner, list) = line.split(' ')
            val recorded = LiveState(channels[channel.toInt()], bannerVisible = banner == "1", paused = false, ALL)
            val opensGuide = before.actionFor(keys.getValue(key)) == MINI_GUIDE
            val opensInFull = key == "OK" && before.bannerVisible
            val expected = LiveStep(
                state = if (opensInFull) before.copy(bannerOpen = true) else if (opensGuide) recorded.copy(bannerVisible = false) else if (recorded.channel != before.channel) recorded.copy(bannerVisible = true) else recorded,
                opensList = list == "1" || (key == "B" && !before.bannerVisible),
                opensGuide = opensGuide,
            )
            assertEquals("step ${index + 1}: $line", expected, stepLive(whole, before, before.actionFor(keys.getValue(key))))
            before = recorded
        }
    }

    /**
     * Play/Pause, absent from the recorded keys, pauses live in place, until time-shifted playback
     * replaces it.
     */
    @Test
    fun playPausePausesWithTheBannerAndResumes() {
        for (banner in listOf(true, false)) {
            val state = openLive(hexa).copy(bannerVisible = banner)
            val paused = state.after(state.actionFor(RemoteKeys.MEDIA_PLAY_PAUSE))
            assertEquals(openLive(hexa).copy(paused = true), paused)
            assertEquals(openLive(hexa), paused.after(paused.actionFor(RemoteKeys.MEDIA_PLAY_PAUSE)))
        }
    }

    @Test
    fun aBannerHiddenDuringThePauseStaysHiddenWhenItResumes() {
        val hidden = openLive(hexa).copy(bannerVisible = false)
        assertEquals(hidden, openLive(hexa).after(PAUSE_LIVE, HIDE_OVERLAY_OR_CHANNEL_LIST, PAUSE_LIVE))
    }

    @Test
    fun zappingWhilePausedPlaysTheNextChannel() {
        val paused = openLive(hexa).after(PAUSE_LIVE)
        assertEquals(openLive(channels[6]), paused.after(NEXT_CHANNEL))
        assertEquals(openLive(channels[4]), paused.after(PREVIOUS_CHANNEL))
    }

    @Test
    fun theBannerAndTheListLeaveThePause() {
        val paused = openLive(hexa).after(PAUSE_LIVE)
        for (action in listOf(INFO_BANNER, HIDE_OVERLAY_OR_CHANNEL_LIST, CHANNEL_LIST)) {
            assertTrue("$action", paused.after(action).paused)
        }
    }

    @Test
    fun withNoOtherChannelZappingChangesNothing() {
        for (state in listOf(openLive(hexa), openLive(hexa).after(PAUSE_LIVE))) {
            for (list in listOf(emptyList(), listOf(hexa))) {
                for (action in listOf(NEXT_CHANNEL, PREVIOUS_CHANNEL)) assertEquals(state, state.after(action, on = list))
            }
        }
    }

    /**
     * Gone from its group, it plays on; the next zap goes on from the row it had there, when it is known: down to the one that took
     * its place, up to the one before. Without that row, from the first or the last of the group.
     */
    @Test
    fun aChannelGoneFromItsGroupIsZappedFromItsRowThere() {
        val shortened = listOf(ChannelGroup(ALL, channels - hexa))
        val state = openLive(hexa)
        assertEquals(hexa, state.after(INFO_BANNER, PAUSE_LIVE, on = channels - hexa).channel)
        assertEquals(channels[6], stepLive(shortened, state, NEXT_CHANNEL, row = 5).state.channel)
        assertEquals(channels[4], stepLive(shortened, state, PREVIOUS_CHANNEL, row = 5).state.channel)
        val last = openLive(channels.last())
        assertEquals("round", channels.first(), stepLive(listOf(ChannelGroup(ALL, channels.dropLast(1))), last, NEXT_CHANNEL, row = 20).state.channel)
        assertEquals(channels.first(), state.after(NEXT_CHANNEL, on = channels - hexa).channel)
        assertEquals(channels.last(), state.after(PREVIOUS_CHANNEL, on = channels - hexa).channel)
    }

    private val favourites = ChannelGroup("FAV", listOf("sport", "news"), favourites = true)
    private val empty = ChannelGroup("M1", emptyList<String>(), personal = true)
    private val belgium = ChannelGroup("BE", listOf("news", "one"))
    private val france = ChannelGroup("FR", listOf("two", "sport"))
    private val groups = listOf(favourites, empty, belgium, france)

    private fun zapped(from: LiveState<String>, action: RemoteAction, presses: Int, on: List<ChannelGroup<String>> = groups) =
        generateSequence(from) { it.through(action, groups = on) }.take(presses + 1).map { it.group to it.channel }.toList()

    /** Favourites, a group of the user, a group of the ranking: each one goes round itself. */
    @Test
    fun zappingGoesRoundTheGroupTheChannelWasChosenIn() {
        assertEquals(List(4) { "FAV" to if (it % 2 == 0) "sport" else "news" }, zapped(openLive("sport", "FAV"), NEXT_CHANNEL, 3))
        assertEquals(listOf("FR" to "sport", "FR" to "two", "FR" to "sport"), zapped(openLive("sport", "FR"), PREVIOUS_CHANNEL, 2))
        val mine = listOf(favourites, ChannelGroup("M2", listOf("one", "two", "sport"), personal = true), belgium, france)
        assertEquals(listOf("one", "sport", "two", "one").map { "M2" to it }, zapped(openLive("one", "M2"), PREVIOUS_CHANNEL, 3, mine))
        assertEquals(listOf("one", "two", "sport", "one").map { "M2" to it }, zapped(openLive("one", "M2"), NEXT_CHANNEL, 3, mine))
    }

    /** One channel is in two groups: the zap stays in the one it was chosen in. A group of one channel is not zapped. */
    @Test
    fun aChannelInSeveralGroupsIsZappedInItsOwnAlone() {
        assertEquals(listOf("BE" to "news", "BE" to "one", "BE" to "news"), zapped(openLive("news", "BE"), NEXT_CHANNEL, 2))
        val alone = listOf(ChannelGroup("FAV", listOf("news"), favourites = true), ChannelGroup("BE", listOf("news", "one")))
        val playing = openLive("news", "FAV").copy(bannerVisible = false)
        for (action in listOf(NEXT_CHANNEL, PREVIOUS_CHANNEL)) assertEquals("no other channel in it", playing, playing.through(action, groups = alone))
    }

    /** Its group gone, as with another ranking: the one a number would give it, out of the favourites and the groups of the user. */
    @Test
    fun aGroupGoneLeadsToTheGroupTheChannelHasForItsNumber() {
        val themes = listOf(favourites, ChannelGroup("Tnews", listOf("news")), ChannelGroup("Tsport", listOf("sport", "two")))
        assertEquals("Tsport" to "two", zapped(openLive("sport", "FR"), NEXT_CHANNEL, 1, themes).last())
        assertEquals("the favourites are in every ranking", "FAV" to "news", zapped(openLive("sport", "FAV"), NEXT_CHANNEL, 1, themes).last())
        val mine = listOf(favourites, ChannelGroup("M2", listOf("one", "news"), personal = true), belgium)
        assertEquals("not in a group of the user", "BE" to "news", zapped(openLive("one", "M9"), NEXT_CHANNEL, 1, mine).last())
        assertEquals("not known either", "BE" to "news", zapped(openLive("one", null), NEXT_CHANNEL, 1, mine).last())
        assertEquals("only a favourite, alone there", listOf(null to "two"), zapped(openLive("two", null), NEXT_CHANNEL, 1, listOf(favourites.copy(channels = listOf("two")), belgium.copy(channels = listOf("one")))).distinct())
    }

    /** The channel itself gone with its group: the first group that has channels. */
    @Test
    fun aChannelGoneWithItsGroupLeadsToTheFirstGroupWithChannels() {
        val left = listOf(empty, belgium, france)
        assertEquals("BE" to "news", zapped(openLive("gone", "M9"), NEXT_CHANNEL, 1, left).last())
        assertEquals("BE" to "one", zapped(openLive("gone", "M9"), PREVIOUS_CHANNEL, 1, left).last())
    }

    /** Out of the favourites, it stays in them: from the row it had there. */
    @Test
    fun aChannelNoLongerAFavouriteIsZappedInTheFavourites() {
        val fewer = listOf(favourites.copy(channels = listOf("sport")), belgium)
        assertEquals("FAV" to "sport", zapped(openLive("news", "FAV"), NEXT_CHANNEL, 1, fewer).last())
    }

    /** A line of several qualities plays its best until another is chosen, and only as long as it plays. */
    @Test
    fun aQualityChosenHoldsAsLongAsTheLinePlays() {
        val line = openLive(hexa)
        assertEquals(null, line.variant)
        val hd = line.copy(bannerVisible = false, paused = true).withQuality("hexa-hd")
        assertEquals(LiveState(hexa, bannerVisible = true, paused = true, ALL, variant = "hexa-hd"), hd)
        assertEquals("back to the best", null, hd.withQuality(null).variant)
        assertEquals("a zap opens the next line on its best", openLive(channels[6]), hd.after(NEXT_CHANNEL))
        assertEquals("a replay is that of the line", null, openReplay(hexa, LiveReplay(ReplaySlot(Instant.fromEpochSeconds(0), Instant.fromEpochSeconds(60)), null)).variant)
    }

    /** The number of a quality plays it; that of the line, its best. */
    @Test
    fun theNumberOfAQualityPlaysIt() {
        val line = openLive(hexa)
        assertEquals(openLive(hexa, "other").copy(variant = "hexa-hd"), line.tuneTo(hexa, "other", "hexa-hd"))
        val hd = line.withQuality("hexa-hd").copy(bannerVisible = false)
        assertEquals("the same one: its banner", hd.copy(bannerVisible = true), hd.tuneTo(hexa, "other", "hexa-hd"))
        assertEquals("the line's own number: its best", openLive(hexa, "other"), hd.tuneTo(hexa, "other"))
        val switched = hd.copy(switch = LiveSwitch(null, "hexa-hd"))
        assertEquals("what plays by itself is now asked for", hd.copy(bannerVisible = true), switched.tuneTo(hexa, "other", "hexa-hd"))
    }

    /** Opened again from another screen while it plays live, the line keeps its quality: nothing is asked again. */
    @Test
    fun theLinePlayingOpenedAgainKeepsItsQuality() {
        val hd = openLive(hexa).withQuality("hexa-hd").copy(bannerVisible = false)
        assertEquals(openLive(hexa, "other").copy(variant = "hexa-hd"), openLive(hexa, "other").reopenedFrom(hd) { true })
        assertEquals("another line", openLive(channels[6]), openLive(channels[6]).reopenedFrom(hd) { true })
        assertEquals("nothing playing", openLive(hexa), openLive(hexa).reopenedFrom(null) { true })
        val slot = ReplaySlot(Instant.fromEpochSeconds(0), Instant.fromEpochSeconds(60))
        val replay = openReplay(hexa, LiveReplay(slot, null))
        assertEquals("a replay of it", replay, replay.reopenedFrom(hd) { true })
        assertEquals("from its replay", openLive(hexa), openLive(hexa).reopenedFrom(replay.copy(variant = null)) { true })
        val switched = hd.copy(switch = LiveSwitch(null, "hexa-hd"))
        assertEquals("one put apart since: the line's own", openLive(hexa), openLive(hexa).reopenedFrom(switched) { it != "hexa-hd" })
        assertEquals("its own, whatever is offered", openLive(hexa), openLive(hexa).reopenedFrom(openLive(hexa)) { false })
    }

    /** The panel of the qualities: on the one playing, Up and Down within it, OK chooses, Back leaves; nothing for one quality or a replay. */
    @Test
    fun thePanelOfTheQualitiesGoesFromOneToTheOther() {
        val qualities = listOf(hexa, "hexa-hd", "hexa-sd")
        val hd = openLive(hexa).withQuality("hexa-hd")
        val panel = checkNotNull(openQualities(hd, qualities))
        assertEquals(LivePanel(hexa, 1), panel)
        assertEquals(null, openQualities(openLive(hexa), listOf(hexa)))
        assertEquals(null, openQualities(openReplay(hexa, LiveReplay(ReplaySlot(Instant.fromEpochSeconds(0), Instant.fromEpochSeconds(60)), null)), qualities))
        assertEquals("a quality gone: the first", LivePanel(hexa, 0), openQualities(openLive(hexa).withQuality("gone"), qualities))

        val navigate = RemoteAction.NAVIGATE
        assertEquals(LivePanelStep(panel.copy(selected = 2)), panel.step(3, navigate, RemoteKeys.DPAD_DOWN))
        assertEquals("not past the last", LivePanelStep(panel.copy(selected = 2)), panel.copy(selected = 2).step(3, navigate, RemoteKeys.DPAD_DOWN))
        assertEquals(LivePanelStep(panel.copy(selected = 0)), panel.step(3, navigate, RemoteKeys.DPAD_UP))
        assertEquals("not past the first", LivePanelStep(panel.copy(selected = 0)), panel.copy(selected = 0).step(3, navigate, RemoteKeys.DPAD_UP))
        assertEquals(LivePanelStep<String>(null, chosen = 1), panel.step(3, navigate, RemoteKeys.DPAD_CENTER))
        assertEquals(LivePanelStep<String>(null), panel.step(3, RemoteAction.GO_BACK, RemoteKeys.BACK))
        assertEquals("the sides do nothing", LivePanelStep(panel), panel.step(3, navigate, RemoteKeys.DPAD_LEFT))
        assertEquals("a long OK neither", LivePanelStep(panel), panel.step(3, RemoteAction.MENU, RemoteKeys.DPAD_CENTER))
    }

    /** Opened in full, called back if it was gone, the banner is folded by OK into the closed one, which stays; Back takes it all away. */
    @Test
    fun theBannerOpenedInFullIsFoldedByOkAndTakenAwayByBack() {
        val hidden = openLive(hexa).copy(bannerVisible = false)
        val open = hidden.after(RemoteAction.MENU)
        assertEquals(hidden.copy(bannerVisible = true, bannerOpen = true), open)
        assertEquals("opened again, it stays", open, open.after(RemoteAction.MENU))
        assertEquals("Back takes it away", hidden, open.after(HIDE_OVERLAY_OR_CHANNEL_LIST))
        assertFalse("without opening the list", stepLive(whole, open, HIDE_OVERLAY_OR_CHANNEL_LIST).opensList)
        assertTrue("the next Back opens it", stepLive(whole, hidden, HIDE_OVERLAY_OR_CHANNEL_LIST).opensList)
        assertEquals("OK folds it", open.copy(bannerOpen = false), open.after(INFO_BANNER))
    }

    /** From one item that acts to the next, without going round nor out of the row; one that went leaves the remote on the first. */
    @Test
    fun theSidesGoFromAnItemOfTheBannerToTheNext() {
        val row = BannerRow(listOf("a", "b", "c"))
        assertEquals("a", row.focused)
        assertEquals("a", row.step(forward = false).focused)
        assertEquals("b", row.step(forward = true).focused)
        val last = row.step(forward = true).step(forward = true)
        assertEquals("c", last.focused)
        assertEquals("c", last.step(forward = true).focused)
        assertEquals("b", last.step(forward = false).focused)
        assertEquals("a", BannerRow(listOf("a", "b"), chosen = "c").focused)
        assertEquals(null, BannerRow(emptyList<String>()).step(forward = true).focused)
    }

    /** Up from the qualities to what is drawn above them, Down back to them; nothing that way, the remote stays. */
    @Test
    fun upAndDownFollowWhatIsDrawnInTheBanner() {
        val whole = BannerRow(BannerItem.entries)
        assertEquals(BannerItem.SOUND, whole.climb(up = true).focused)
        assertEquals(BannerItem.QUALITIES, whole.climb(up = false).focused)
        assertEquals(BannerItem.SUBTITLES, BannerRow(listOf(BannerItem.QUALITIES, BannerItem.SUBTITLES)).climb(up = true).focused)
        for (above in listOf(BannerItem.SOUND, BannerItem.SUBTITLES)) {
            val row = whole.copy(chosen = above)
            assertEquals("$above", above, row.climb(up = true).focused)
            assertEquals("$above", BannerItem.QUALITIES, row.climb(up = false).focused)
        }
        val tracks = BannerRow(listOf(BannerItem.SOUND, BannerItem.SUBTITLES), BannerItem.SUBTITLES)
        assertEquals("no line of the qualities", BannerItem.SUBTITLES, tracks.climb(up = false).focused)
        assertEquals(null, BannerRow(emptyList<BannerItem>()).climb(up = true).focused)
    }

    /** By their marks alone; those of one mark, or without any, by their place among them. */
    @Test
    fun qualitiesAreNamedApart() {
        fun names(vararg marks: String?) = qualityNames(marks.mapIndexed { at, mark -> Variant(Channel("s", "$at"), "Alpha $mark", at, true, mark) }, "Standard")
        assertEquals(listOf("FHD", "HD", "HD HEVC", "Standard"), names("FHD", "HD", "HD HEVC", null))
        assertEquals(listOf("HD (1)", "SD", "HD (2)"), names("HD", "SD", "HD"))
        assertEquals(listOf("Standard (1)", "HD", "Standard (2)"), names(null, "HD", null))
    }

    /** The lists part the quality from the name of a channel alone in its source: it is told all the same, and the name only where there is none. */
    @Test
    fun theQualityOfAnotherSourceIsToldWhereItIsKnown() {
        val line = Channel("s", "1")
        val other = Channel("t", "2")
        fun names(its: EffectiveChannel) = offeredFor(line, listOf(other), mapOf(line to sampleQualities(line), other to its), emptyMap())
            .let { qualityNames(it.qualities, "Standard") }
        assertEquals(listOf("FHD", "HD", "SD", "HD"), names(SAMPLE_CHANNEL.copy(deliveredName = "FR| Hexa HD")))
        assertEquals(listOf("FHD", "HD", "SD", "FHD HEVC"), names(SAMPLE_CHANNEL.copy(name = "Hexa FHD HEVC")))
        assertEquals(listOf("FHD", "HD", "SD", "4K"), names(SAMPLE_CHANNEL.copy(mark = "4K")))
        assertEquals(listOf("FHD", "HD", "SD", "Hexa"), names(SAMPLE_CHANNEL))
    }

    /** A zap, a number, another channel or a screen over it close it, and do what they do. */
    @Test
    fun aZapOrAnotherScreenClosesTheBannerOpenedInFull() {
        val open = openLive(hexa).after(RemoteAction.MENU)
        assertEquals(openLive(channels[6]), open.after(NEXT_CHANNEL))
        assertEquals(openLive(channels[4]), open.after(PREVIOUS_CHANNEL))
        assertEquals("the number of the channel playing", open.copy(bannerOpen = false), open.tuneTo(hexa, ALL))
        assertEquals(openLive(channels[7]).copy(group = "other"), open.tuneTo(channels[7], "other"))
        assertEquals("a quality chosen", open.copy(bannerOpen = false, variant = "hexa-hd"), open.withQuality("hexa-hd"))
        for (action in listOf(CHANNEL_LIST, GUIDE, MINI_GUIDE, SEARCH)) {
            val step = stepLive(whole, open, action)
            assertFalse("$action", step.state.bannerOpen || step.state.bannerVisible)
        }
        assertTrue("a pause keeps it", open.after(PAUSE_LIVE).bannerOpen)
    }

    private companion object {
        const val ALL = "all"
    }
}
