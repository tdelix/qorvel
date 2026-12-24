package io.github.zimbrel.qorvel.tv.organize

import io.github.zimbrel.qorvel.core.db.HiddenItem
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelCorrections
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.Flow
import kotlin.time.Duration

/** [gesture] once the PIN of the profile was given. */
data class Unlocked(val gesture: OrganizeGesture<Channel>, val pass: PinPass) : OrganizeGesture<Channel>

/** What became of a gesture. */
sealed interface GestureEnd {
    data object Done : GestureEnd

    /** The personal group, or the playlist, with the key [group] is there, or is about to be in the list. */
    data class GroupMade(val group: String) : GestureEnd

    /** The making of a group was taken back, but for the channels added to it since: it stays with them. */
    data object GroupKept : GestureEnd

    /** The making of a group was not taken back: another device gave it another name since, it is as it was left there. */
    data object GroupRenamed : GestureEnd

    /** The device has the wrong time: what it would write would lose to older changes, or win over later ones. */
    data object WrongTime : GestureEnd

    /** The device keeps no secret for now, and the address of a logo may hold one: it would be lost, with the one it replaces. */
    data object NotKept : GestureEnd

    /** A child's profile asks for its PIN: the gesture is to be made again, [Unlocked]. */
    data object Locked : GestureEnd
    data object Failed : GestureEnd
}

/**
 * How the list of the channels is changed.
 *
 * @param actions what [write] can carry out.
 * @param hidden what the profile hid, as it is listed, then each time it changes: at once, the list following later.
 * @param corrections what the household gave a channel in place of what the provider gives, null when it cannot be read.
 * @param pin asks for the PIN of the profile, for what is [GestureEnd.Locked].
 * @param engineOf what a line, given with its qualities, is read by on this device.
 * @param write starts writing a gesture, which goes on whatever becomes of the screen; those of a list are written in the order they are made.
 */
class ListOrganizer(
    val actions: Set<MenuAction>,
    val hidden: Flow<List<HiddenItem>>,
    val corrections: suspend (Channel) -> ChannelCorrections? = { null },
    val pin: PinSource = PinSource({ null }, { Duration.ZERO }),
    val engineOf: (line: List<Channel>) -> EngineChoice = { EngineChoice.AUTOMATIC },
    val write: (OrganizeGesture<Channel>) -> Deferred<GestureEnd>,
)
