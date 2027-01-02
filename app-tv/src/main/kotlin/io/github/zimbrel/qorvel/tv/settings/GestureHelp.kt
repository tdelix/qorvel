package io.github.zimbrel.qorvel.tv.settings

import io.github.zimbrel.qorvel.core.remote.DefaultRemoteTable
import io.github.zimbrel.qorvel.core.remote.Gesture
import io.github.zimbrel.qorvel.core.remote.KeyBinding
import io.github.zimbrel.qorvel.core.remote.KeyPress
import io.github.zimbrel.qorvel.core.remote.NavigationGuard
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.core.remote.RemoteMapping
import io.github.zimbrel.qorvel.tv.remote.DefaultMapping
import io.github.zimbrel.qorvel.tv.remote.GestureDetector

/**
 * A screen of the help, in the order they show: what the keys do on [context], and on [banner] where they may do something else once the
 * banner shows. Every screen that reads the mapping has its own; the list and the card of the movies do not read it, and what their keys do is
 * that of the default table, fixed, but a movie that plays, [RemoteContext.VOD_PLAYER], reads it.
 */
internal enum class HelpTab(val context: RemoteContext, val banner: RemoteContext? = null) {
    LIVE(RemoteContext.LIVE, banner = RemoteContext.LIVE_OVERLAY),
    REPLAY(RemoteContext.LIVE_TIMESHIFT),
    LIST(RemoteContext.LIVE_CHANNELS),
    GUIDE(RemoteContext.GUIDE),
    MOVIES(RemoteContext.VOD_BROWSE),
    SEARCH(RemoteContext.BROWSE),
    SETTINGS(RemoteContext.SETTINGS),
}

/** When a line of the help holds. */
internal enum class HelpWhen {
    ON_THE_SCREEN,

    /** Until the banner shows: the press does nothing then. */
    BANNER_HIDDEN,

    /** Once the banner shows, where the press does something else. */
    BANNER_SHOWN,

    /** Once the banner shows: the press that calls it then opens it in full. */
    BANNER_OPENS,

    /** Among the movies, until one plays. */
    MOVIES_SHOWN,

    /** While a movie plays or is paused. */
    MOVIE_PLAYS,

    /** The same, until its bar shows: the press then moves in the bar. */
    MOVIE_BAR_HIDDEN,

    /** Until the bar of the replay shows, as in a movie. */
    BAR_HIDDEN,
}

/** What a [gesture] on any of [keys] does; [isFixed] when no setting changes it. [RemoteAction.NAVIGATE] is the screen's own navigation. */
internal data class HelpLine(val keys: List<Int>, val gesture: Gesture, val action: RemoteAction, val isFixed: Boolean, val holds: HelpWhen = HelpWhen.ON_THE_SCREEN)

/** Where a [HelpPath] leads: from the live screen, or back to it from any other. */
internal enum class HelpGoal { SETTINGS, QUIT, LIVE }

/** The [presses] that lead to [goal], to be counted. */
internal data class HelpPath(val goal: HelpGoal, val presses: List<KeyPress>)

/**
 * What the help says of [tab]; [goesUp] when a short Back goes up one level there, and a long one back to live, [opensBanner] when the arrows
 * and OK are those of the banner once it is open in full, [opensSheet] when Up and Down read on the sheet of a programme once it is open,
 * [movesInTheBar] when the arrows and OK are those of the bar of a movie, or of a replay, that plays, which Back closes before it [givesLiveBack].
 */
internal data class HelpPage(val tab: HelpTab, val lines: List<HelpLine>, val goesUp: Boolean, val paths: List<HelpPath>, val opensBanner: Boolean, val opensSheet: Boolean = false, val movesInTheBar: Boolean = false, val givesLiveBack: Boolean = false)

/**
 * What every gesture does on every screen under [mapping]. It is read from [GestureDetector.felt], as the table that sets the keys is:
 * what does nothing is left out, and nothing is said that the remote does not do.
 *
 * @param hasMovies whether the profile in use is shown the movies.
 */
internal fun gestureHelp(mapping: RemoteMapping, hasMovies: Boolean): List<HelpPage> {
    val usual = openRemoteTable(mapping).keys.filter { it !in RemoteKeys.DIGITS }
    return HelpTab.entries.filter { it != HelpTab.MOVIES || hasMovies }.map { tab ->
        if (tab == HelpTab.MOVIES) return@map HelpPage(tab, mapping.linesOfTheMovies(usual), goesUp = true, paths = emptyList(), opensBanner = false, movesInTheBar = mapping.movesInTheBar(RemoteContext.VOD_PLAYER))
        val digits = if (mapping.isSameForDigits(tab)) listOf(RemoteKeys.DIGITS) else RemoteKeys.DIGITS.map(::listOf)
        val keys = if (tab == HelpTab.REPLAY) usual.withThoseOfAPlayer() else usual
        HelpPage(
            tab, (keys.map(::listOf) + digits).flatMap { mapping.lines(tab, it) }, mapping.goesUp(tab), if (tab == HelpTab.LIVE) mapping.paths() else emptyList(), mapping.leadsInTheBanner(tab), opensSheet = tab in WITH_SHEETS,
            movesInTheBar = tab == HelpTab.REPLAY && mapping.movesInTheBar(tab.context),
            givesLiveBack = tab == HelpTab.REPLAY && mapping.said(tab.context, BACK) in setOf(RemoteAction.BACK_TO_LIVE, RemoteAction.STOP),
        )
    }
}

private fun RemoteMapping.isSameForDigits(tab: HelpTab): Boolean =
    RemoteKeys.DIGITS.map { digit -> lines(tab, listOf(digit)).map { it.copy(keys = RemoteKeys.DIGITS) } }.distinct().size == 1

/** The lines of [keys], which all do the same. */
private fun RemoteMapping.lines(tab: HelpTab, keys: List<Int>): List<HelpLine> = Gesture.entries.flatMap { gesture ->
    val press = KeyPress(keys.first(), gesture)
    fun line(context: RemoteContext, action: RemoteAction, holds: HelpWhen) =
        HelpLine(keys, gesture, action, NavigationGuard.isProtected(press.on(context)), holds)

    val onScreen = said(tab.context, press)
    val onBanner = tab.banner?.let { said(it, press) }
    val underBanner = tab.banner?.let { banner ->
        when (val action = onBanner) {
            null -> null
            // The live screen makes another use of it once the banner shows.
            RemoteAction.INFO_BANNER -> line(banner, action, HelpWhen.BANNER_OPENS)
            else -> line(banner, action, HelpWhen.BANNER_SHOWN).takeIf { action != onScreen }
        }
    }
    val whenOnScreen = when {
        tab.banner != null && onBanner == null -> HelpWhen.BANNER_HIDDEN
        tab == HelpTab.REPLAY && press in IN_THE_BAR && onScreen != RemoteAction.SHOW_PLAYBACK_BAR -> HelpWhen.BAR_HIDDEN
        else -> HelpWhen.ON_THE_SCREEN
    }
    listOfNotNull(onScreen?.let { line(tab.context, it, whenOnScreen) }, underBanner)
}

/** The lines of the movies: those of [keys], then of the keys that a player has a use for, the digits last, as one where they do the same. */
private fun RemoteMapping.linesOfTheMovies(keys: List<Int>): List<HelpLine> {
    val digits = RemoteKeys.DIGITS.map { linesOfTheMovies(it) }
    val same = digits.map { lines -> lines.map { it.copy(keys = RemoteKeys.DIGITS) } }.distinct()
    return keys.withThoseOfAPlayer().flatMap(::linesOfTheMovies) + (same.singleOrNull() ?: digits.flatten())
}

private fun List<Int>.withThoseOfAPlayer(): List<Int> = this + (PLAYER_KEYS - toSet())

/** The lines of [key] on the movies: what the default table gives it on the list and the card, and what it is set to do while a movie plays. */
private fun RemoteMapping.linesOfTheMovies(key: Int): List<HelpLine> = Gesture.entries.flatMap { gesture ->
    val press = KeyPress(key, gesture)
    fun shown(does: Set<RemoteAction>, holds: HelpWhen) =
        DefaultMapping.actionFor(RemoteContext.VOD_BROWSE, key, gesture)?.takeIf { it in does && (it != RemoteAction.NAVIGATE || navigates(RemoteContext.VOD_BROWSE, press)) }
            ?.let { HelpLine(listOf(key), gesture, it, isFixed = true, holds) }

    val inAMovie = said(RemoteContext.VOD_PLAYER, press)
    listOfNotNull(
        // The app's own, over a movie too.
        shown(setOf(RemoteAction.BACK_TO_LIVE), HelpWhen.ON_THE_SCREEN),
        shown(setOf(RemoteAction.NAVIGATE, RemoteAction.GO_BACK, RemoteAction.MENU), HelpWhen.MOVIES_SHOWN),
        inAMovie?.takeIf { press != LONG_BACK }?.let { HelpLine(listOf(key), gesture, it, isFixed = false, if (press in IN_THE_BAR && it != RemoteAction.SHOW_PLAYBACK_BAR) HelpWhen.MOVIE_BAR_HIDDEN else HelpWhen.MOVIE_PLAYS) },
    )
}

/** What [press] is said to do on [context], null when there is nothing to say. */
private fun RemoteMapping.said(context: RemoteContext, press: KeyPress): RemoteAction? =
    when (val action = GestureDetector.felt(this, context, press.keyCode, press.gesture)) {
        RemoteAction.NONE -> null
        // Also what any key that keeps its role resolves to: only those the screen does navigate with are said to.
        RemoteAction.NAVIGATE -> action.takeIf { navigates(context, press) }
        else -> action
    }

private fun navigates(context: RemoteContext, press: KeyPress): Boolean =
    generateSequence(context) { it.parent }.firstNotNullOfOrNull { DefaultRemoteTable.bindings[press.on(it)] } == RemoteAction.NAVIGATE

/** The arrows are the banner's own once it is open in full, unless silenced or set to open it, which then act as OK; OK acts there as long as it opens it. */
private fun RemoteMapping.leadsInTheBanner(tab: HelpTab): Boolean {
    val banner = tab.banner ?: return false
    return said(banner, OK) == RemoteAction.INFO_BANNER && RemoteKeys.ARROWS.none { said(banner, KeyPress(it, Gesture.SHORT)) in setOf(null, RemoteAction.INFO_BANNER) }
}

private fun RemoteMapping.movesInTheBar(context: RemoteContext): Boolean =
    said(context, OK) == RemoteAction.PLAY_PAUSE && listOf(RemoteKeys.DPAD_LEFT, RemoteKeys.DPAD_RIGHT).all { said(context, KeyPress(it, Gesture.SHORT)) == RemoteAction.SHOW_PLAYBACK_BAR }

private fun RemoteMapping.goesUp(tab: HelpTab): Boolean =
    said(tab.context, BACK) == RemoteAction.GO_BACK && said(tab.context, LONG_BACK) == RemoteAction.BACK_TO_LIVE

/** None once a short Back does something else on the live screen: they would lead elsewhere. */
private fun RemoteMapping.paths(): List<HelpPath> =
    if (listOf(RemoteContext.LIVE, RemoteContext.LIVE_OVERLAY).all { said(it, BACK) == RemoteAction.HIDE_OVERLAY_OR_CHANNEL_LIST }) PATHS else emptyList()

/** Their arrows navigate whatever is set, and so do those of the sheet over them. */
private val WITH_SHEETS = setOf(HelpTab.GUIDE, HelpTab.SEARCH)

private fun KeyPress.on(context: RemoteContext) = KeyBinding(context, keyCode, gesture)

/** What some remotes have for a player, and the table of the remote only once they are set. */
private val PLAYER_KEYS = listOf(RemoteKeys.MEDIA_REWIND, RemoteKeys.MEDIA_FAST_FORWARD, RemoteKeys.MEDIA_PLAY, RemoteKeys.MEDIA_PAUSE, RemoteKeys.MEDIA_STOP)

/** What moves in the bar of a movie, or of a replay, once it shows, whatever is set. */
private val IN_THE_BAR = listOf(RemoteKeys.DPAD_UP, RemoteKeys.DPAD_DOWN).map { KeyPress(it, Gesture.SHORT) }

private val BACK = KeyPress(RemoteKeys.BACK, Gesture.SHORT)
private val LONG_BACK = KeyPress(RemoteKeys.BACK, Gesture.LONG)
private val OK = KeyPress(RemoteKeys.DPAD_CENTER, Gesture.SHORT)

private val PATHS = listOf(
    // The list, the main menu above it, then its last entry, which Up reaches from the first.
    HelpPath(HelpGoal.SETTINGS, listOf(BACK, BACK, KeyPress(RemoteKeys.DPAD_UP, Gesture.SHORT), OK)),
    // Asked by a long Back, the question opens on the answer that quits.
    HelpPath(HelpGoal.QUIT, listOf(LONG_BACK, OK)),
    HelpPath(HelpGoal.LIVE, listOf(LONG_BACK)),
)
