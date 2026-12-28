package io.github.zimbrel.qorvel.tv.remote

import androidx.compose.runtime.staticCompositionLocalOf
import io.github.zimbrel.qorvel.core.remote.Gesture
import io.github.zimbrel.qorvel.core.remote.KeyBinding
import io.github.zimbrel.qorvel.core.remote.KeyPress
import io.github.zimbrel.qorvel.core.remote.MappingImport
import io.github.zimbrel.qorvel.core.remote.NavigationGuard
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.core.remote.RemoteMapping
import io.github.zimbrel.qorvel.core.remote.RemoteStore

/** The remote of this device: what its keys do, and how long its gestures last. */
data class RemoteControls(val mapping: RemoteMapping = DefaultMapping, val timing: GestureTiming = GestureTiming())

/** The remote in use, for every screen that declares its context; the defaults without one. */
val LocalRemoteControls = staticCompositionLocalOf { RemoteControls() }

internal fun RemoteStore.controls() = RemoteControls(
    when (val stored = mapping()) {
        is MappingImport.Accepted -> stored.mapping
        is MappingImport.Refused, null -> DefaultMapping
    },
    GestureTiming(doubleTapMillis = doublePressMillis()),
)

/** Only what [changed] from [former]: a mapping that could not be read stays stored until there is another one. */
internal fun RemoteStore.save(changed: RemoteControls, former: RemoteControls) {
    if (changed.mapping !== former.mapping) save(changed.mapping)
    if (changed.timing != former.timing) saveDoublePress(changed.timing.doubleTapMillis)
}

/** The screens there are: the keys of the others are set for when they come. */
internal val CONTEXTS_WITH_A_SCREEN = setOf(
    RemoteContext.LIVE, RemoteContext.LIVE_OVERLAY, RemoteContext.LIVE_CHANNELS, RemoteContext.GUIDE, RemoteContext.BROWSE, RemoteContext.SETTINGS,
    RemoteContext.VOD_PLAYER,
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
    RemoteContext.LIVE_TIMESHIFT to listOf(RemoteAction.BACK_TO_LIVE),
)

/**
 * What [press] may be set to on [context], every screen when null. The first choice, null, takes the setting away. None at all where the
 * key keeps what it does.
 */
internal fun choicesFor(context: RemoteContext?, press: KeyPress): List<RemoteAction?> {
    if (context != null && NavigationGuard.isProtected(KeyBinding(context, press.keyCode, press.gesture))) return emptyList()
    if (context == null && keptEverywhere(press).isNotEmpty()) return emptyList()
    // For every screen, what one there is today does.
    return listOf(null, RemoteAction.NONE) + (if (context == null) CONTEXTS_WITH_A_SCREEN else listOf(context)).flatMap(::offeredOn).distinct()
        // A key without a digit types no number, and says no share of a movie.
        .filter { (it != RemoteAction.NUMBER_ENTRY && it != RemoteAction.SEEK_TO_PERCENT) || press.keyCode in RemoteKeys.DIGITS }
}

/** All that [press] does from one screen to another whatever is set, as a long Back goes to live or asks to leave the app; empty where a screen leaves it free. */
internal fun keptEverywhere(press: KeyPress): Set<RemoteAction> {
    val kept = CONTEXTS_WITH_A_SCREEN.map { KeyBinding(it, press.keyCode, press.gesture) }
    if (!kept.all(NavigationGuard::isProtected)) return emptySet()
    return kept.mapNotNullTo(mutableSetOf()) { DefaultMapping.actionFor(it.context, it.keyCode, it.gesture) }
}

private fun offeredOn(context: RemoteContext) = generateSequence(context) { it.parent }.flatMap { OFFERED[it].orEmpty() }.toList()

/** False when the screen of [context] makes nothing of [action]; what a screen that is still to come does is not known. */
internal fun serves(context: RemoteContext, action: RemoteAction): Boolean = when (action) {
    // The question to leave the app is the app's, over whichever screen.
    RemoteAction.NONE, RemoteAction.NAVIGATE, RemoteAction.QUIT -> true
    // The app's too, but on live itself, which it would only ask to leave.
    RemoteAction.BACK_TO_LIVE -> context != RemoteContext.LIVE && context != RemoteContext.LIVE_OVERLAY
    // The same guide.
    RemoteAction.MINI_GUIDE -> serves(context, RemoteAction.GUIDE)
    else -> context !in CONTEXTS_WITH_A_SCREEN || action in offeredOn(context)
}

/** What a press does on [context]; the setting for every screen is left out where it would do nothing, and the key is the screen's again. */
internal fun RemoteMapping.actionOn(context: RemoteContext, keyCode: Int, gesture: Gesture): RemoteAction? {
    val action = actionFor(context, keyCode, gesture) ?: return null
    if (serves(context, action) || global.isEmpty()) return action
    return RemoteMapping(overrides).actionFor(context, keyCode, gesture)
}

/** What [binding] does once its own setting is taken away. */
internal fun RemoteMapping.withoutOwn(binding: KeyBinding): RemoteAction? = with(binding, null).actionOn(binding.context, binding.keyCode, binding.gesture)
