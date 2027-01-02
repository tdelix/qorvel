package io.github.zimbrel.qorvel.core.remote

// What the settings of the remote offer and say, on the TV and on the site: each screen makes something of some actions alone.

private val DEFAULTS = RemoteMapping()

/** The screens there are: the keys of the others are set for when they come. */
val CONTEXTS_WITH_A_SCREEN = setOf(
    RemoteContext.LIVE, RemoteContext.LIVE_OVERLAY, RemoteContext.LIVE_CHANNELS, RemoteContext.GUIDE, RemoteContext.BROWSE, RemoteContext.SETTINGS,
    RemoteContext.VOD_PLAYER, RemoteContext.LIVE_TIMESHIFT,
)

/** What a key may be given to do on each screen: what that screen does, and nothing else. */
private val OFFERED = mapOf(
    RemoteContext.LIVE to listOf(
        RemoteAction.NEXT_CHANNEL, RemoteAction.PREVIOUS_CHANNEL, RemoteAction.LAST_CHANNEL, RemoteAction.CHANNEL_LIST, RemoteAction.GUIDE, RemoteAction.SEARCH,
        RemoteAction.INFO_BANNER, RemoteAction.PAUSE_LIVE, RemoteAction.SWITCH_PROFILE, RemoteAction.HIDE_OVERLAY_OR_CHANNEL_LIST, RemoteAction.EXIT,
        RemoteAction.QUALITIES, RemoteAction.AUDIO_TRACK, RemoteAction.SUBTITLES, RemoteAction.MENU, RemoteAction.NUMBER_ENTRY,
    ),
    RemoteContext.LIVE_CHANNELS to listOf(
        RemoteAction.PLAY_CHANNEL, RemoteAction.MENU, RemoteAction.NEXT_GROUP, RemoteAction.PREVIOUS_GROUP, RemoteAction.COLUMN_LEFT, RemoteAction.COLUMN_RIGHT,
        RemoteAction.GUIDE, RemoteAction.SEARCH, RemoteAction.SWITCH_PROFILE, RemoteAction.GO_BACK, RemoteAction.CLOSE_CHANNEL_LIST, RemoteAction.NUMBER_ENTRY,
    ),
    RemoteContext.GUIDE to listOf(
        RemoteAction.PLAY_OR_PROGRAM_DETAILS, RemoteAction.PROGRAM_INFO, RemoteAction.REMINDER_OR_RECORD, RemoteAction.NEXT_GROUP, RemoteAction.PREVIOUS_GROUP, RemoteAction.SEARCH,
        RemoteAction.SWITCH_PROFILE, RemoteAction.GO_BACK, RemoteAction.BACK_TO_LIVE, RemoteAction.NUMBER_ENTRY,
    ),
    RemoteContext.BROWSE to listOf(RemoteAction.GO_BACK, RemoteAction.MENU),
    RemoteContext.SETTINGS to listOf(RemoteAction.GO_BACK),
    RemoteContext.VOD_PLAYER to listOf(
        RemoteAction.PLAY_PAUSE, RemoteAction.SEEK_BACK, RemoteAction.SEEK_FORWARD, RemoteAction.SHOW_PLAYBACK_BAR, RemoteAction.MENU,
        RemoteAction.AUDIO_TRACK, RemoteAction.SUBTITLES, RemoteAction.STOP, RemoteAction.SEEK_TO_PERCENT,
    ),
    RemoteContext.LIVE_TIMESHIFT to listOf(
        RemoteAction.BACK_TO_LIVE, RemoteAction.NEXT_CHANNEL, RemoteAction.PREVIOUS_CHANNEL, RemoteAction.LAST_CHANNEL, RemoteAction.CHANNEL_LIST, RemoteAction.GUIDE,
        RemoteAction.SEARCH, RemoteAction.SWITCH_PROFILE, RemoteAction.EXIT,
    ),
)

/** What a key set for the live does over a replay too, without being offered there, where another action is called for what it does. */
private val LIVE_OVER_A_REPLAY = setOf(RemoteAction.PAUSE_LIVE, RemoteAction.INFO_BANNER, RemoteAction.HIDE_OVERLAY_OR_CHANNEL_LIST)

/**
 * What [press] may be set to on [context], every screen when null. The first choice, null, takes the setting away. None at all where the
 * key keeps what it does.
 */
fun choicesFor(context: RemoteContext?, press: KeyPress): List<RemoteAction?> {
    if (context != null && NavigationGuard.isProtected(KeyBinding(context, press.keyCode, press.gesture))) return emptyList()
    if (context == null && keptEverywhere(press).isNotEmpty()) return emptyList()
    // For every screen, what one there is today does.
    return listOf(null, RemoteAction.NONE) + (if (context == null) CONTEXTS_WITH_A_SCREEN else listOf(context)).flatMap(::offeredOn).distinct()
        // A key without a digit types no number, and says no share of a movie.
        .filter { (it != RemoteAction.NUMBER_ENTRY && it != RemoteAction.SEEK_TO_PERCENT) || press.keyCode in RemoteKeys.DIGITS }
}

/** All that [press] does from one screen to another whatever is set, as a long Back goes to live or asks to leave the app; empty where a screen leaves it free. */
fun keptEverywhere(press: KeyPress): Set<RemoteAction> {
    val kept = CONTEXTS_WITH_A_SCREEN.map { KeyBinding(it, press.keyCode, press.gesture) }
    if (!kept.all(NavigationGuard::isProtected)) return emptySet()
    return kept.mapNotNullTo(mutableSetOf()) { DEFAULTS.actionFor(it.context, it.keyCode, it.gesture) }
}

private fun offeredOn(context: RemoteContext) = generateSequence(context) { it.parent }.flatMap { OFFERED[it].orEmpty() }.toList()

/** False when the screen of [context] makes nothing of [action]; what a screen that is still to come does is not known. */
fun serves(context: RemoteContext, action: RemoteAction): Boolean = when (action) {
    // The question to leave the app is the app's, over whichever screen.
    RemoteAction.NONE, RemoteAction.NAVIGATE, RemoteAction.QUIT -> true
    // The app's too, but on live itself, which it would only ask to leave.
    RemoteAction.BACK_TO_LIVE -> context != RemoteContext.LIVE && context != RemoteContext.LIVE_OVERLAY
    // The same guide.
    RemoteAction.MINI_GUIDE -> serves(context, RemoteAction.GUIDE)
    else -> context !in CONTEXTS_WITH_A_SCREEN || action in offeredOn(context) || context == RemoteContext.LIVE_TIMESHIFT && action in LIVE_OVER_A_REPLAY
}

/** What a press does on [context]; the setting for every screen is left out where it would do nothing, and the key is the screen's again. */
fun RemoteMapping.actionOn(context: RemoteContext, keyCode: Int, gesture: Gesture): RemoteAction? {
    val action = actionFor(context, keyCode, gesture) ?: return null
    if (serves(context, action) || global.isEmpty()) return action
    return RemoteMapping(overrides).actionFor(context, keyCode, gesture)
}

/** What [binding] does once its own setting is taken away. */
fun RemoteMapping.withoutOwn(binding: KeyBinding): RemoteAction? = with(binding, null).actionOn(binding.context, binding.keyCode, binding.gesture)

/** What this mapping makes of a press, as it is felt: nothing where the screen has no use for it, and the short press of a key no longer reaches the screen once another gesture is bound. */
fun RemoteMapping.felt(context: RemoteContext, keyCode: Int, gesture: Gesture): RemoteAction? {
    fun of(its: Gesture) = actionOn(context, keyCode, its)
    val action = of(gesture)
    return when {
        gesture == Gesture.SHORT && action == null && (of(Gesture.LONG).isCaptured() || of(Gesture.DOUBLE).isCaptured()) -> RemoteAction.NONE
        // The first press is the screen's own: a second one is never waited for.
        gesture == Gesture.DOUBLE && action.isCaptured() && of(Gesture.SHORT) == RemoteAction.NAVIGATE -> RemoteAction.NAVIGATE
        else -> action?.takeIf { serves(context, it) }
    }
}

/** A bound action, NONE included (it silences the key): NAVIGATE and null leave the press to the screen. */
fun RemoteAction?.isCaptured(): Boolean = this != null && this != RemoteAction.NAVIGATE

/** What the settings say that [press] does on [context], every screen when null. */
fun RemoteMapping.shown(context: RemoteContext?, press: KeyPress): RemoteAction? =
    if (context == null) keptEverywhere(press).singleOrNull() ?: global[press] else felt(context, press.keyCode, press.gesture)
