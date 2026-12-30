package io.github.zimbrel.qorvel.core.overlay

/**
 * A channel as a list the profile made shows it: [channel] is its line in [EffectiveList.channels], unless it [isMissing]. [members] are those of the
 * list that this line stands for, itself or other qualities of it: the ones to move or to remove.
 *
 * @property isMissing whether its provider does not deliver it now: it is kept, with its number, to be there again as soon as it is delivered.
 * @property name null for one that is missing and was never named, or that may have been an adult one, while they are locked.
 */
data class PlaylistChannel(val channel: Channel, val number: Int, val name: String?, val members: List<Channel>, val isMissing: Boolean = false)

/**
 * A list the profile made, as it may read it now. One that it hid, or that is for adults while they are locked, is left out: the others keep their numbers,
 * the same whatever shows. [firstNumber] is where they begin, whether or not a channel shows there.
 */
data class EffectivePlaylist(val id: String, val name: String, val channels: List<PlaylistChannel>, val firstNumber: Int = 1) {
    /** The channel to play for the number typed, null when none that can be played has it. */
    fun channelAt(number: Int): PlaylistChannel? = channels.firstOrNull { it.number == number && !it.isMissing }

    /** The number of a channel here, null when it is not one of its own. */
    fun numberOf(channel: Channel): Int? = channels.firstOrNull { it.channel == channel }?.number

    /** What tells it from the groups of the list, and from the other playlists: the group of what plays from it. */
    val key: String = keyOf(id)

    /** Whether its channels come from several sources. */
    val isMixed: Boolean = channels.any { it.channel.sourceId != channels.first().channel.sourceId }

    /** What the zap goes round, in the order of the numbers: one that is missing is passed over, as is what the profile may not see. */
    val playable: List<Channel> = channels.filterNot { it.isMissing }.map { it.channel }

    companion object {
        /** The [key] of the one with that [id]. */
        fun keyOf(id: String): String = OverlayPath.encode(PLAYLIST_KEY, id)

        /** The [id] of the one with that [key], null when it is that of something else. */
        fun idOf(key: String): String? = OverlayPath.decode(key).takeIf { it.size == 2 && it[0] == PLAYLIST_KEY }?.get(1)
    }
}

private const val PLAYLIST_KEY = "playlist"
