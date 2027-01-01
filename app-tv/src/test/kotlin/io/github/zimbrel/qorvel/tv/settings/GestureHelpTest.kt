package io.github.zimbrel.qorvel.tv.settings

import io.github.zimbrel.qorvel.core.remote.CONTEXTS_WITH_A_SCREEN
import io.github.zimbrel.qorvel.core.remote.Gesture
import io.github.zimbrel.qorvel.core.remote.KeyBinding
import io.github.zimbrel.qorvel.core.remote.KeyPress
import io.github.zimbrel.qorvel.core.remote.NavigationGuard
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.core.remote.RemoteMapping
import io.github.zimbrel.qorvel.tv.channels.ChannelGroup
import io.github.zimbrel.qorvel.tv.live.openLive
import io.github.zimbrel.qorvel.tv.live.stepLive
import io.github.zimbrel.qorvel.tv.remote.GestureDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The help says what the remote does under the mapping in use, all of it and nothing else. */
class GestureHelpTest {

    private val red = RemoteKeys.COLOURS.first()

    /** Keys set on one screen, on the banner alone, on every screen, silenced, learned, and a digit of its own. */
    private val remapped = RemoteMapping(
        overrides = mapOf(
            KeyBinding(RemoteContext.LIVE, RemoteKeys.DPAD_UP, Gesture.SHORT) to RemoteAction.NEXT_CHANNEL,
            KeyBinding(RemoteContext.LIVE, RemoteKeys.DPAD_RIGHT, Gesture.SHORT) to RemoteAction.NONE,
            KeyBinding(RemoteContext.LIVE, RemoteKeys.GUIDE, Gesture.LONG) to RemoteAction.INFO_BANNER,
            KeyBinding(RemoteContext.LIVE_OVERLAY, RemoteKeys.DPAD_LEFT, Gesture.SHORT) to RemoteAction.AUDIO_TRACK,
            KeyBinding(RemoteContext.LIVE_CHANNELS, RemoteKeys.DPAD_UP, Gesture.DOUBLE) to RemoteAction.GUIDE,
            KeyBinding(RemoteContext.GUIDE, RemoteKeys.DIGITS[3], Gesture.SHORT) to RemoteAction.SEARCH,
        ),
        global = mapOf(KeyPress(red, Gesture.SHORT) to RemoteAction.LAST_CHANNEL, KeyPress(LEARNED, Gesture.LONG) to RemoteAction.MENU),
    )

    private val mappings = mapOf("default" to RemoteMapping(), "remapped" to remapped)

    /** The screens that read the mapping whole: the movies do once one plays. */
    private val mapped = HelpTab.entries - HelpTab.MOVIES

    private fun said(mapping: RemoteMapping) = gestureHelp(mapping, hasMovies = true).filter { it.tab != HelpTab.MOVIES }

    private fun RemoteMapping.page(tab: HelpTab) = said(this).single { it.tab == tab }

    private fun RemoteMapping.lines(tab: HelpTab, key: Int) = page(tab).lines.filter { key in it.keys }

    private fun RemoteMapping.felt(context: RemoteContext, press: KeyPress) = GestureDetector.felt(this, context, press.keyCode, press.gesture)

    /** A replay has a use for those of a player too. */
    private fun presses(mapping: RemoteMapping, tab: HelpTab? = null) =
        (openRemoteTable(mapping).keys + OF_A_PLAYER.filter { tab == HelpTab.REPLAY } + RemoteKeys.DIGITS).distinct().flatMap { key -> Gesture.entries.map { KeyPress(key, it) } }

    /** A screen that comes to read the mapping is to have its place in the help. */
    @Test
    fun everyScreenThatReadsTheMappingIsInOneTab() {
        assertEquals(CONTEXTS_WITH_A_SCREEN.toList().sorted(), (mapped.flatMap { listOfNotNull(it.context, it.banner) } + RemoteContext.VOD_PLAYER).sorted())
        assertEquals(mapped, said(RemoteMapping()).map { it.tab })
    }

    @Test
    fun theLinesOfAScreenAreWhatIsFeltThereAndNothingElse() = mappings.forEach { (name, mapping) ->
        for (tab in mapped) {
            val said = mapping.page(tab).lines.filter { it.holds in OF_THE_SCREEN && it.action != RemoteAction.NAVIGATE }
                .flatMap { line -> line.keys.map { KeyPress(it, line.gesture) to line.action } }
            val felt = presses(mapping, tab).mapNotNull { press -> mapping.felt(tab.context, press)?.takeIf { it !in UNSAID }?.let { press to it } }
            assertEquals("$name $tab, each once", said.size, said.toSet().size)
            assertEquals("$name $tab", felt.toSet(), said.toSet())
            assertTrue("$name $tab", mapping.page(tab).lines.none { it.action == RemoteAction.NONE })
        }
    }

    /** A key without a role there resolves to it too, and navigates nowhere. */
    @Test
    fun navigationIsSaidOfTheKeysThatNavigateAlone() = mappings.forEach { (name, mapping) ->
        fun navigating(tab: HelpTab) = mapping.page(tab).lines.filter { it.action == RemoteAction.NAVIGATE }.onEach { line ->
            assertEquals("$name $tab", Gesture.SHORT, line.gesture)
            line.keys.forEach { assertEquals("$name $tab", RemoteAction.NAVIGATE, mapping.felt(tab.context, KeyPress(it, line.gesture))) }
        }.flatMap { it.keys }
        for (tab in listOf(HelpTab.LIVE, HelpTab.REPLAY)) assertEquals("$name $tab", emptyList<Int>(), navigating(tab))
        assertEquals(name, listOf(RemoteKeys.DPAD_UP, RemoteKeys.DPAD_DOWN), navigating(HelpTab.LIST))
        assertEquals(name, RemoteKeys.ARROWS, navigating(HelpTab.GUIDE))
        for (tab in listOf(HelpTab.SEARCH, HelpTab.SETTINGS)) assertEquals("$name $tab", RemoteKeys.ARROWS + RemoteKeys.DPAD_CENTER, navigating(tab))
    }

    @Test
    fun theLinesGoByKeyThenByGestureTheDigitsLast() = mappings.forEach { (name, mapping) ->
        for (page in said(mapping)) {
            val order = presses(mapping, page.tab).map { it.keyCode }.distinct().let { keys -> keys.filter { it !in RemoteKeys.DIGITS } + RemoteKeys.DIGITS }
            assertEquals("$name ${page.tab}", page.lines.sortedWith(compareBy({ order.indexOf(it.keys.first()) }, { it.gesture }, { it.holds })), page.lines)
        }
    }

    @Test
    fun whatNoSettingChangesIsSaidToBeFixed() = mappings.forEach { (name, mapping) ->
        for (page in said(mapping)) for (line in page.lines) for (key in line.keys) {
            val context = if (line.holds in OF_THE_SCREEN) page.tab.context else page.tab.banner!!
            assertEquals("$name ${page.tab} $line", NavigationGuard.isProtected(KeyBinding(context, key, line.gesture)), line.isFixed)
        }
        assertEquals(
            name, listOf(HelpLine(listOf(RemoteKeys.BACK), Gesture.LONG, RemoteAction.QUIT, isFixed = true), HelpLine(listOf(RemoteKeys.BACK), Gesture.DOUBLE, RemoteAction.EXIT, isFixed = false)),
            mapping.lines(HelpTab.LIVE, RemoteKeys.BACK).filter { it.gesture != Gesture.SHORT },
        )
    }

    /** What the banner changes has a line of its own; what is the same with it has none. */
    @Test
    fun aPressTheBannerChangesIsSaidApart() {
        val opens = HelpLine(listOf(RemoteKeys.DPAD_CENTER), Gesture.SHORT, RemoteAction.INFO_BANNER, isFixed = false, holds = HelpWhen.BANNER_OPENS)
        assertEquals(listOf(opens), RemoteMapping().page(HelpTab.LIVE).lines.filter { it.holds != HelpWhen.ON_THE_SCREEN })
        val left = HelpLine(listOf(RemoteKeys.DPAD_LEFT), Gesture.SHORT, RemoteAction.AUDIO_TRACK, isFixed = false, holds = HelpWhen.BANNER_SHOWN)
        val held = opens.copy(keys = listOf(RemoteKeys.GUIDE), gesture = Gesture.LONG)
        assertEquals(setOf(opens, left, held), remapped.page(HelpTab.LIVE).lines.filter { it.holds != HelpWhen.ON_THE_SCREEN }.toSet())
        for (mapping in mappings.values) for (tab in mapped - HelpTab.LIVE) assertTrue(mapping.page(tab).lines.all { it.holds == HelpWhen.ON_THE_SCREEN })
    }

    /** Silent once the banner shows, a key still acts until then: its line says so. */
    @Test
    fun aPressTheBannerSilencesIsSaidToHoldWithoutItAlone() {
        val silenced = RemoteMapping(mapOf(KeyBinding(RemoteContext.LIVE_OVERLAY, RemoteKeys.DPAD_UP, Gesture.SHORT) to RemoteAction.NONE))
        val usual = RemoteMapping().lines(HelpTab.LIVE, RemoteKeys.DPAD_UP).single { it.gesture == Gesture.SHORT }
        assertEquals(HelpWhen.ON_THE_SCREEN, usual.holds)
        assertEquals(listOf(usual.copy(holds = HelpWhen.BANNER_HIDDEN)), silenced.lines(HelpTab.LIVE, RemoteKeys.DPAD_UP).filter { it.gesture == Gesture.SHORT })
        for (tab in mapped - HelpTab.LIVE) assertTrue(silenced.page(tab).lines.none { it.holds == HelpWhen.BANNER_HIDDEN })
    }

    @Test
    fun theOpenBannerIsSaidWhileTheArrowsAndOkAreItsOwn() {
        assertEquals(listOf(HelpTab.LIVE), said(RemoteMapping()).filter { it.opensBanner }.map { it.tab })
        for ((key, action) in listOf(
            RemoteKeys.DPAD_LEFT to RemoteAction.NONE, RemoteKeys.DPAD_UP to RemoteAction.INFO_BANNER, RemoteKeys.DPAD_CENTER to RemoteAction.GUIDE,
        )) {
            assertFalse(RemoteMapping(mapOf(KeyBinding(RemoteContext.LIVE_OVERLAY, key, Gesture.SHORT) to action)).page(HelpTab.LIVE).opensBanner)
        }
    }

    /** The press that shows the banner opens it in full once it shows, on the live screen itself. */
    @Test
    fun theLineOfTheBannerIsWhatTheLiveScreenDoes() {
        val groups = listOf(ChannelGroup("g", listOf("a")))
        val hidden = openLive("a").copy(bannerVisible = false)
        val shown = stepLive(groups, hidden, RemoteAction.INFO_BANNER).state
        assertTrue(shown.bannerVisible)
        assertFalse(shown.bannerOpen)
        assertTrue(stepLive(groups, shown, RemoteAction.INFO_BANNER).state.bannerOpen)
    }

    @Test
    fun theDigitsAreOneLineUntilOneDoesSomethingElse() {
        for (tab in listOf(HelpTab.LIVE, HelpTab.LIST, HelpTab.GUIDE)) {
            assertEquals("$tab", listOf(HelpLine(RemoteKeys.DIGITS, Gesture.SHORT, RemoteAction.NUMBER_ENTRY, isFixed = false)), RemoteMapping().lines(tab, RemoteKeys.DIGITS.first()))
        }
        val ofGuide = remapped.page(HelpTab.GUIDE).lines.filter { it.keys.first() in RemoteKeys.DIGITS }
        assertEquals(RemoteKeys.DIGITS.map(::listOf), ofGuide.map { it.keys })
        assertEquals(listOf(RemoteAction.SEARCH), ofGuide.filter { it.action != RemoteAction.NUMBER_ENTRY }.map { it.action })
        assertEquals("on its screen alone", 1, remapped.page(HelpTab.LIST).lines.count { it.keys.first() in RemoteKeys.DIGITS })
    }

    @Test
    fun aKeyThatIsSetIsSaidAndOneThatIsSilencedIsNot() {
        assertEquals(listOf(RemoteAction.QUALITIES), RemoteMapping().lines(HelpTab.LIVE, RemoteKeys.DPAD_CENTER).filter { it.gesture == Gesture.LONG }.map { it.action })
        assertEquals(emptyList<HelpLine>(), remapped.lines(HelpTab.LIVE, RemoteKeys.DPAD_RIGHT))
        assertEquals(emptyList<HelpLine>(), RemoteMapping().lines(HelpTab.LIVE, red))
        assertEquals(listOf(RemoteAction.LAST_CHANNEL), remapped.lines(HelpTab.LIVE, red).map { it.action })
        assertEquals("the guide does nothing of it", emptyList<HelpLine>(), remapped.lines(HelpTab.GUIDE, red))
        assertEquals(listOf(RemoteAction.MENU), remapped.lines(HelpTab.LIST, LEARNED).map { it.action })
    }

    /** Whatever is set, Back goes up everywhere but on the live screen, and over a replay, which has its place. */
    @Test
    fun backGoesUpOnEveryScreenButTheLiveOne() = mappings.forEach { (name, mapping) ->
        for (page in said(mapping)) {
            assertEquals("$name ${page.tab}", page.tab !in listOf(HelpTab.LIVE, HelpTab.REPLAY), page.goesUp)
            if (!page.goesUp) continue
            assertEquals("$name ${page.tab}", RemoteAction.GO_BACK, mapping.felt(page.tab.context, KeyPress(RemoteKeys.BACK, Gesture.SHORT)))
            assertEquals("$name ${page.tab}", RemoteAction.BACK_TO_LIVE, mapping.felt(page.tab.context, KeyPress(RemoteKeys.BACK, Gesture.LONG)))
        }
    }

    @Test
    fun thePathsAreCountedOnTheLiveScreenUntilBackDoesSomethingElseThere() {
        assertEquals(mapOf(HelpGoal.SETTINGS to 4, HelpGoal.QUIT to 2, HelpGoal.LIVE to 1), RemoteMapping().page(HelpTab.LIVE).paths.associate { it.goal to it.presses.size })
        assertEquals("other keys lead to none of them", 3, remapped.page(HelpTab.LIVE).paths.size)
        for (tab in mapped - HelpTab.LIVE) assertEquals("$tab", emptyList<HelpPath>(), RemoteMapping().page(tab).paths)
        for (context in listOf(RemoteContext.LIVE, RemoteContext.LIVE_OVERLAY)) {
            val moved = RemoteMapping(mapOf(KeyBinding(context, RemoteKeys.BACK, Gesture.SHORT) to RemoteAction.GUIDE))
            assertEquals("$context", emptyList<HelpPath>(), moved.page(HelpTab.LIVE).paths)
        }
    }

    /** The sheets are those of the guide and of the search: Up and Down navigate there whatever is set. */
    @Test
    fun theSheetOfAProgrammeIsSaidWhereThereIsOne() = mappings.forEach { (name, mapping) ->
        val pages = gestureHelp(mapping, hasMovies = true).filter { it.opensSheet }
        assertEquals(name, listOf(HelpTab.GUIDE, HelpTab.SEARCH), pages.map { it.tab })
        for (page in pages) for (key in listOf(RemoteKeys.DPAD_UP, RemoteKeys.DPAD_DOWN)) {
            assertEquals("$name ${page.tab}", RemoteAction.NAVIGATE, mapping.felt(page.tab.context, KeyPress(key, Gesture.SHORT)))
        }
    }

    /** The list and the card read no mapping: whatever is set, their keys do the same. A movie that plays reads it. */
    @Test
    fun theMoviesSayWhatTheirKeysDoAndWhatIsSetForAMovie() {
        fun line(key: Int, action: RemoteAction, holds: HelpWhen, gesture: Gesture = Gesture.SHORT) = HelpLine(listOf(key), gesture, action, isFixed = holds != HelpWhen.MOVIE_PLAYS, holds)
        fun RemoteMapping.lines() = gestureHelp(this, hasMovies = true).single { it.tab == HelpTab.MOVIES }.also { assertTrue(it.goesUp) }.lines
        val shown = (RemoteKeys.ARROWS + RemoteKeys.DPAD_CENTER).map { line(it, RemoteAction.NAVIGATE, HelpWhen.MOVIES_SHOWN) } + listOf(
            line(RemoteKeys.DPAD_CENTER, RemoteAction.MENU, HelpWhen.MOVIES_SHOWN, Gesture.LONG),
            line(RemoteKeys.BACK, RemoteAction.GO_BACK, HelpWhen.MOVIES_SHOWN),
            line(RemoteKeys.BACK, RemoteAction.BACK_TO_LIVE, HelpWhen.ON_THE_SCREEN, Gesture.LONG),
        )
        val inAMovie = listOf(
            line(RemoteKeys.DPAD_UP, RemoteAction.SHOW_PLAYBACK_BAR, HelpWhen.MOVIE_PLAYS),
            line(RemoteKeys.DPAD_DOWN, RemoteAction.SHOW_PLAYBACK_BAR, HelpWhen.MOVIE_PLAYS),
            line(RemoteKeys.DPAD_LEFT, RemoteAction.SHOW_PLAYBACK_BAR, HelpWhen.MOVIE_PLAYS),
            line(RemoteKeys.DPAD_RIGHT, RemoteAction.SHOW_PLAYBACK_BAR, HelpWhen.MOVIE_PLAYS),
            line(RemoteKeys.DPAD_CENTER, RemoteAction.PLAY_PAUSE, HelpWhen.MOVIE_PLAYS),
            line(RemoteKeys.DPAD_CENTER, RemoteAction.MENU, HelpWhen.MOVIE_PLAYS, Gesture.LONG),
            line(RemoteKeys.BACK, RemoteAction.STOP, HelpWhen.MOVIE_PLAYS),
            line(RemoteKeys.MEDIA_PLAY_PAUSE, RemoteAction.PLAY_PAUSE, HelpWhen.MOVIE_PLAYS),
            line(RemoteKeys.MEDIA_REWIND, RemoteAction.SEEK_BACK, HelpWhen.MOVIE_PLAYS),
            line(RemoteKeys.MEDIA_FAST_FORWARD, RemoteAction.SEEK_FORWARD, HelpWhen.MOVIE_PLAYS),
            line(RemoteKeys.MEDIA_PLAY, RemoteAction.PLAY_PAUSE, HelpWhen.MOVIE_PLAYS),
            line(RemoteKeys.MEDIA_PAUSE, RemoteAction.PLAY_PAUSE, HelpWhen.MOVIE_PLAYS),
            line(RemoteKeys.MEDIA_STOP, RemoteAction.STOP, HelpWhen.MOVIE_PLAYS),
            HelpLine(RemoteKeys.DIGITS, Gesture.SHORT, RemoteAction.SEEK_TO_PERCENT, isFixed = false, HelpWhen.MOVIE_PLAYS),
        )
        for ((name, mapping) in mappings) {
            assertEquals(name, shown, mapping.lines().filter { it.holds != HelpWhen.MOVIE_PLAYS })
            // On every screen, one given to another key is the movie's too.
            assertEquals(name, inAMovie, mapping.lines().filter { it.holds == HelpWhen.MOVIE_PLAYS && it.keys != listOf(LEARNED) })
        }
        val silenced = RemoteMapping(mapOf(KeyBinding(RemoteContext.VOD_PLAYER, RemoteKeys.DPAD_CENTER, Gesture.SHORT) to RemoteAction.NONE)).lines()
        assertEquals(shown, silenced.filter { it.holds != HelpWhen.MOVIE_PLAYS })
        assertEquals(inAMovie - line(RemoteKeys.DPAD_CENTER, RemoteAction.PLAY_PAUSE, HelpWhen.MOVIE_PLAYS), silenced.filter { it.holds == HelpWhen.MOVIE_PLAYS })
    }

    @Test
    fun theBarOfAMovieIsSaidWhileTheArrowsAndOkAreItsOwn() {
        fun saidOn(context: RemoteContext, vararg set: Pair<Int, RemoteAction>) =
            gestureHelp(RemoteMapping(set.associate { (key, action) -> KeyBinding(context, key, Gesture.SHORT) to action }), hasMovies = true).filter { it.movesInTheBar }.map { it.tab }
        fun saidWith(vararg set: Pair<Int, RemoteAction>) = saidOn(RemoteContext.VOD_PLAYER, *set)
        val both = listOf(HelpTab.REPLAY, HelpTab.MOVIES)
        assertEquals(both, saidWith())
        assertEquals("the replay follows the movie, unless it has its own", listOf(HelpTab.MOVIES), saidOn(RemoteContext.LIVE_TIMESHIFT, RemoteKeys.DPAD_LEFT to RemoteAction.SEEK_BACK))
        assertEquals("a key that is no arrow", both, saidWith(RemoteKeys.CHANNEL_UP to RemoteAction.SEEK_FORWARD))
        assertEquals("set to what the arrows did before", emptyList<HelpTab>(), saidWith(RemoteKeys.DPAD_LEFT to RemoteAction.SEEK_BACK))
        assertEquals(emptyList<HelpTab>(), saidWith(RemoteKeys.DPAD_CENTER to RemoteAction.NONE))
        assertEquals("Up and Down move in it whatever is set", both, saidWith(RemoteKeys.DPAD_UP to RemoteAction.AUDIO_TRACK, RemoteKeys.DPAD_DOWN to RemoteAction.NONE))
    }

    /** Back closes the bar of a replay before it gives the live back: said as long as it does. */
    @Test
    fun theTabOfAReplaySaysWhatItsKeysDo() {
        val page = RemoteMapping().page(HelpTab.REPLAY)
        assertTrue(page.givesLiveBack && !page.goesUp && page.paths.isEmpty())
        fun actions(key: Int, gesture: Gesture = Gesture.SHORT) = page.lines.filter { key in it.keys && it.gesture == gesture }.map { it.action }
        assertEquals(listOf(RemoteAction.BACK_TO_LIVE), actions(RemoteKeys.BACK))
        assertEquals(listOf(RemoteAction.QUIT), actions(RemoteKeys.BACK, Gesture.LONG))
        assertEquals(listOf(RemoteAction.SHOW_PLAYBACK_BAR), actions(RemoteKeys.DPAD_UP))
        assertEquals(listOf(RemoteAction.SEEK_BACK), actions(RemoteKeys.MEDIA_REWIND))
        assertEquals(listOf(RemoteAction.SEEK_TO_PERCENT), actions(RemoteKeys.DIGITS.first()))
        assertEquals("as over the live", listOf(RemoteAction.NEXT_CHANNEL, RemoteAction.GUIDE, RemoteAction.SEARCH), listOf(RemoteKeys.CHANNEL_UP, RemoteKeys.GUIDE, RemoteKeys.SEARCH).flatMap { actions(it) })

        fun set(key: Int, to: RemoteAction) = RemoteMapping(mapOf(KeyBinding(RemoteContext.LIVE_TIMESHIFT, key, Gesture.SHORT) to to)).page(HelpTab.REPLAY)
        assertFalse(set(RemoteKeys.BACK, RemoteAction.PLAY_PAUSE).givesLiveBack)
        val up = set(RemoteKeys.DPAD_UP, RemoteAction.AUDIO_TRACK).lines.single { it.keys == listOf(RemoteKeys.DPAD_UP) }
        assertEquals("until the bar shows", HelpWhen.BAR_HIDDEN, up.holds)
    }

    @Test
    fun whatUpAndDownAreSetToDoInAMovieIsSaidToHoldUntilItsBarShows() {
        fun KeyBinding.holdsWith(action: RemoteAction) = gestureHelp(RemoteMapping(mapOf(this to action)), hasMovies = true).single { it.tab == HelpTab.MOVIES }
            .lines.single { it.keys == listOf(keyCode) && it.gesture == gesture && it.holds != HelpWhen.MOVIES_SHOWN }.holds
        for (key in listOf(RemoteKeys.DPAD_UP, RemoteKeys.DPAD_DOWN)) {
            assertEquals(HelpWhen.MOVIE_BAR_HIDDEN, KeyBinding(RemoteContext.VOD_PLAYER, key, Gesture.SHORT).holdsWith(RemoteAction.AUDIO_TRACK))
            assertEquals(HelpWhen.MOVIE_PLAYS, KeyBinding(RemoteContext.VOD_PLAYER, key, Gesture.SHORT).holdsWith(RemoteAction.SHOW_PLAYBACK_BAR))
            assertEquals(HelpWhen.MOVIE_PLAYS, KeyBinding(RemoteContext.VOD_PLAYER, key, Gesture.LONG).holdsWith(RemoteAction.AUDIO_TRACK))
        }
        assertEquals(HelpWhen.MOVIE_PLAYS, KeyBinding(RemoteContext.VOD_PLAYER, RemoteKeys.DPAD_LEFT, Gesture.SHORT).holdsWith(RemoteAction.AUDIO_TRACK))
    }

    @Test
    fun theMoviesAreBetweenTheGuideAndTheSearchForWhoIsShownThem() {
        assertEquals(HelpTab.entries, gestureHelp(RemoteMapping(), hasMovies = true).map { it.tab })
        assertEquals(mapped, gestureHelp(RemoteMapping(), hasMovies = false).map { it.tab })
        assertEquals(listOf(HelpTab.GUIDE, HelpTab.MOVIES, HelpTab.SEARCH), HelpTab.entries.subList(3, 6))
        assertEquals("after the live, whose place it takes", listOf(HelpTab.LIVE, HelpTab.REPLAY), HelpTab.entries.take(2))
    }

    private companion object {
        /** A key no remote has by default. */
        const val LEARNED = 1234

        val OF_A_PLAYER = listOf(RemoteKeys.MEDIA_REWIND, RemoteKeys.MEDIA_FAST_FORWARD, RemoteKeys.MEDIA_PLAY, RemoteKeys.MEDIA_PAUSE, RemoteKeys.MEDIA_STOP)

        val OF_THE_SCREEN = setOf(HelpWhen.ON_THE_SCREEN, HelpWhen.BANNER_HIDDEN)
        val UNSAID = setOf(RemoteAction.NONE, RemoteAction.NAVIGATE)
    }
}
