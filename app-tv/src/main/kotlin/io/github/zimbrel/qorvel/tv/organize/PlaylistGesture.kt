package io.github.zimbrel.qorvel.tv.organize

/**
 * What the user asks to change in the lists of the profile, each known by its key. Their order and that of their channels change by
 * [OrganizeGesture.MoveGroup] and [OrganizeGesture.MoveChannel], as those of the groups.
 */
sealed interface PlaylistGesture<out C : Any> : OrganizeGesture<C> {
    data class Add<C : Any>(val playlist: String, val channel: C) : PlaylistGesture<C>
    /** [channels], in the order they show, come at the end of [playlist]; those that are there already stay where they are. */
    data class AddAll<C : Any>(val playlist: String, val channels: List<C>) : PlaylistGesture<C>, OrganizeGesture.Batch<C>
    data class Remove<C : Any>(val playlist: String, val channel: C) : PlaylistGesture<C>, OrganizeGesture.Undoable<C>

    /** One with [channel] in it, or empty, once named. */
    data class Make<C : Any>(val channel: C?) : PlaylistGesture<C>, OrganizeGesture.Asking<C>

    /** One with all of [channels], in the order they show, once named. */
    data class MakeOf<C : Any>(val channels: List<C>) : PlaylistGesture<C>, OrganizeGesture.Asking<C>, OrganizeGesture.Batch<C>
    data class Rename(val playlist: String) : PlaylistGesture<Nothing>, OrganizeGesture.Asking<Nothing>

    /** Has its numbers begin at the one given. */
    data class Renumber(val playlist: String) : PlaylistGesture<Nothing>, OrganizeGesture.Asking<Nothing>

    /** To be confirmed: the screen asks before it writes it. */
    data class Delete(val playlist: String) : PlaylistGesture<Nothing>, OrganizeGesture.Undoable<Nothing>
}
