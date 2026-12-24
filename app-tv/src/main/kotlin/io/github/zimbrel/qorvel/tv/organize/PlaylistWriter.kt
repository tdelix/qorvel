package io.github.zimbrel.qorvel.tv.organize

import io.github.zimbrel.qorvel.core.db.EffectiveListStore
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectivePlaylist
import io.github.zimbrel.qorvel.core.overlay.HlcResult
import io.github.zimbrel.qorvel.core.overlay.ProfilePlaylists
import io.github.zimbrel.qorvel.core.profile.PinPass

/**
 * Writes the gestures on [playlists]. A channel is there by any of the qualities of its line, all of which it stands for; it enters by the one that
 * leads it. Nothing is written on a playlist that is gone.
 */
internal class PlaylistWriter(private val playlists: ProfilePlaylists, private val lists: EffectiveListStore) {
    /** What takes back the last removal or deletion, which keep it nowhere else. */
    private var inverse: Inverse? = null

    /** The one the gesture being written makes. */
    private var made: String? = null

    private class Inverse(val gesture: OrganizeGesture.Undoable<Channel>, val write: suspend () -> HlcResult)

    /** Null for a gesture that is on none of them. */
    suspend fun write(gesture: OrganizeGesture<Channel>, pass: PinPass?): GestureEnd? {
        val write: suspend () -> HlcResult? = when (gesture) {
            is PlaylistGesture.Add -> {
                // As it is already, there is nothing to ask for either.
                if (membersOf(gesture.playlist, gesture.channel).isNotEmpty()) return GestureEnd.Done
                { lists.delivered(gesture.channel)?.let { playlists.add(idOf(gesture.playlist), listOf(it)) } }
            }
            is PlaylistGesture.Remove -> { { remove(gesture) } }
            is PlaylistGesture.Delete -> { { delete(gesture) } }
            is Given<*> -> when (val asked = gesture.gesture) {
                is PlaylistGesture.Make -> { { make(checkNotNull(gesture.text), asked.channel as Channel?) } }
                is PlaylistGesture.Rename -> { { there(asked.playlist)?.let { playlists.rename(it, checkNotNull(gesture.text)) } } }
                is PlaylistGesture.Renumber -> { { there(asked.playlist)?.let { playlists.setFirstNumber(it, checkNotNull(gesture.text).toInt()) } } }
                else -> return null
            }
            is OrganizeGesture.Undo -> if (gesture.gesture is PlaylistGesture<*>) { { takeBack(gesture.gesture) } } else return null
            is OrganizeGesture.MoveChannel -> EffectivePlaylist.idOf(gesture.group)?.let { id -> suspend { move(id, gesture) } } ?: return null
            is OrganizeGesture.MoveGroup -> EffectivePlaylist.idOf(gesture.group)?.let { id -> suspend { playlists.move(id, gesture.after?.let(::idOf), gesture.before?.let(::idOf)) } } ?: return null
            else -> return null
        }
        if (playlists.isLocked(pass)) return GestureEnd.Locked
        made = null
        return when (write()) {
            null -> GestureEnd.Failed
            is HlcResult.Issued -> made?.let { GestureEnd.GroupMade(EffectivePlaylist.keyOf(it)) } ?: GestureEnd.Done
            else -> GestureEnd.WrongTime
        }
    }

    /** Without its channel, gone meanwhile, the playlist would not be the one asked for. */
    private suspend fun make(name: String, channel: Channel?): HlcResult? =
        playlists.create(name, channel?.let { listOf(lists.delivered(it) ?: return null) }.orEmpty()).also { made = it.id }.result

    private suspend fun remove(gesture: PlaylistGesture.Remove<Channel>): HlcResult? {
        val id = idOf(gesture.playlist)
        val members = membersOf(gesture.playlist, gesture.channel).ifEmpty { return null }
        return playlists.remove(id, members).also { inverse = Inverse(gesture) { playlists.putBack(id, members) } }
    }

    private suspend fun delete(gesture: PlaylistGesture.Delete): HlcResult? {
        val id = idOf(gesture.playlist)
        val name = playlists.all()[id]?.name ?: return null
        return playlists.delete(id).also { inverse = Inverse(gesture) { playlists.rename(id, name) } }
    }

    private suspend fun takeBack(gesture: OrganizeGesture.Undoable<Channel>): HlcResult? =
        inverse?.takeIf { it.gesture == gesture }?.write?.invoke()?.also { if (it is HlcResult.Issued) inverse = null }

    /** Beside the first quality of its neighbours, which is what gives them their place. */
    private suspend fun move(id: String, gesture: OrganizeGesture.MoveChannel<Channel>): HlcResult? {
        val members = membersOf(gesture.group, gesture.channel).ifEmpty { return null }
        val (after, before) = listOf(gesture.after, gesture.before).map { beside -> beside?.let { membersOf(gesture.group, it).firstOrNull() ?: return null } }
        return playlists.moveChannels(id, members, after, before)
    }

    /** Those of the qualities of [channel] that the playlist has, in its order: one that is gone may be all that is left of the line there. */
    private suspend fun membersOf(playlist: String, channel: Channel): List<Channel> = lists.membersOf(playlists.profileId, idOf(playlist), channel)

    /** The id of [playlist], null when it is gone. */
    private suspend fun there(playlist: String): String? = idOf(playlist).takeIf { it in playlists.all() }

    private fun idOf(key: String): String = checkNotNull(EffectivePlaylist.idOf(key)) { "Not a playlist" }
}
