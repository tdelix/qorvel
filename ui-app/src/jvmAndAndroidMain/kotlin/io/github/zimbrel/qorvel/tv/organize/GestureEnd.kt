package io.github.zimbrel.qorvel.tv.organize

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
