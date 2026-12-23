package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.profile.PinPass

/**
 * A list a profile made of channels of any source, as its record holds it ([OverlayRecord.Playlist], whose set is its channels). [firstNumber] is the
 * number of the first one, the others following in their [order]. [position], among the lists of the profile, is `null` only if it cannot be read.
 */
data class PlaylistContent(val name: String, val firstNumber: Int, val position: OrderPosition?, val order: Map<ListItem, OrderPosition>) {
    companion object {
        /** The highest number a list may begin at: what can be typed has [NumberEntry.MAX_DIGITS] digits. */
        const val LAST_FIRST_NUMBER = 999_999

        /** `null` when the list was deleted: it is there as long as it has a name. */
        fun of(fields: Map<String, OverlayField>): PlaylistContent? = (fields[NAME]?.value as? OverlayValue.Text)?.value?.let { name ->
            // What no list begins at, a later version may have written.
            val first = (fields[FIRST_NUMBER]?.value as? OverlayValue.Integer)?.value?.takeIf { it in 1..LAST_FIRST_NUMBER } ?: 1
            PlaylistContent(name, first.toInt(), fields[POSITION]?.position(), positionsOf(fields))
        }
    }

    /** The channels [added], each with the time it was, in the order of the list: one that no position was given comes after them all. */
    internal fun ordered(added: Map<Channel, Hlc?>): List<Channel> =
        added.entries.sortedWith(compareBy<Map.Entry<Channel, Hlc?>, OrderPosition?>(nullsLast()) { order[it.key] }.thenBy(nullsLast()) { it.value }.thenBy { it.key.encode() })
            .map { it.key }
}

/** The lists of profile [profileId] by their identifier, in their order. In a transaction of the caller. */
internal fun QorvelDatabase.playlistsOf(profileId: String): Map<String, PlaylistContent> = buildList {
    fieldsByRecord(OverlayRecord.playlistsPrefix(profileId)).forEach { (record, fields) ->
        if (record is OverlayRecord.Playlist) PlaylistContent.of(fields)?.let { add(record.id to it) }
    }
}.sortedWith(compareBy<Pair<String, PlaylistContent>, OrderPosition?>(nullsLast()) { it.second.position }.thenBy { it.first }).toMap()

/** The channels of the list [record], [content] being what it holds, in their order. In a transaction of the caller. */
internal fun QorvelDatabase.membersOf(record: OverlayRecord.Playlist, content: PlaylistContent): List<Channel> =
    content.ordered(buildMap { additionsOf(record).forEach { (item, at) -> if (item is Channel) put(item, at) } })

/** A list made by [ProfilePlaylists.create]; there is none unless [result] is [HlcResult.Issued]. */
data class CreatedPlaylist(val id: String, val result: HlcResult)

/**
 * The lists that profile [profileId] makes of channels of any source, each with its own order and its own numbers. No list of a provider changes with
 * them, nor any group of the profile. A gesture is as those of [ProfileOverlay].
 *
 * What is kept from a child's profile is left out as a list is read. Whether it may change them by itself is told by [isLocked], to be asked before.
 */
class ProfilePlaylists internal constructor(val profileId: String, private val editor: OverlayEditor, private val newId: () -> String) {

    /** Whether a change waits for the PIN of the profile: a child's, without [pass], that of its PIN. To read and to play its lists is always free. */
    suspend fun isLocked(pass: PinPass?): Boolean = CHILD_NEEDS_PIN_TO_CHANGE && pass?.profileId != profileId && editor.isChild(profileId)

    /** The lists by their identifier, in their order. */
    suspend fun all(): Map<String, PlaylistContent> = editor.playlists(profileId)

    /** The channels of [id] in their order, whether they are still delivered or not; none for a list that is not there. */
    suspend fun members(id: String): List<Channel> = editor.playlistMembers(record(id)).orEmpty()

    /** Makes a list called [name] of [channels], in their order, after the other ones. */
    suspend fun create(name: String, channels: List<Delivered<Channel>> = emptyList(), firstNumber: Int = 1): CreatedPlaylist {
        requireName(name)
        requireNumber(firstNumber)
        val members = channels.distinctBy { it.item }
        val places = keys(after = all().entries.toList(), added = listOf(null)) { it?.value?.position?.key }
        val id = newId()
        return CreatedPlaylist(id, editor.gesture {
            places.forEach { (list, key) -> write(record(list?.key ?: id), mapOf(POSITION to OverlayValue.Text(key))) }
            write(record(id), mapOf(NAME to OverlayValue.Text(name), FIRST_NUMBER to OverlayValue.Integer(firstNumber.toLong())))
            if (members.isNotEmpty()) {
                write(record(id), members.map { it.item }.zip(FractionalIndex.spread(null, null, members.size)).toMap().encoded())
                add(record(id), members.map { it.item })
                describe(members)
            }
        })
    }

    /** Renames [id]; a deleted one is there again, with its channels: that is how its deletion is undone. */
    suspend fun rename(id: String, name: String): HlcResult {
        requireName(name)
        return editor.gesture { write(record(id), mapOf(NAME to OverlayValue.Text(name))) }
    }

    /** Has the numbers of [id] begin at [number]. */
    suspend fun setFirstNumber(id: String, number: Int): HlcResult {
        requireNumber(number)
        return editor.gesture { write(record(id), mapOf(FIRST_NUMBER to OverlayValue.Integer(number.toLong()))) }
    }

    /** Deletes [id] by its name alone, all the rest staying for [rename] to find. */
    suspend fun delete(id: String): HlcResult = editor.gesture { write(record(id), mapOf(NAME to OverlayValue.Cleared)) }

    /** Puts the list [id] between [after] and [before], null at the ends; null, and nothing is written, when one of the three is not there, or the two are the other way round. */
    suspend fun move(id: String, after: String?, before: String?): HlcResult? {
        val lists = all()
        if (id !in lists) return null
        val places = places(lists.keys.toList(), listOf(id), after, before) { lists[it]?.position?.key } ?: return null
        return editor.gesture { places.forEach { (list, key) -> write(record(list), mapOf(POSITION to OverlayValue.Text(key))) } }
    }

    /** Adds [channels] at the end of [id], in their order; one that is there already keeps its place. Null, and nothing is written, for a list that is not there. */
    suspend fun add(id: String, channels: List<Delivered<Channel>>): HlcResult? {
        require(channels.isNotEmpty()) { "Nothing to add" }
        val content = all()[id] ?: return null
        val members = members(id)
        val all = channels.distinctBy { it.item }
        val new = all.map { it.item } - members.toSet()
        val places = if (new.isEmpty()) emptyMap() else keys(members, new, last = content.order.values.maxOfOrNull { it.key }) { content.order[it]?.key }
        return editor.gesture {
            add(record(id), all.map { it.item })
            describe(all)
            write(record(id), places.encoded())
        }
    }

    /** Takes [channels] out of [id]. Their places are kept, for [putBack]. */
    suspend fun remove(id: String, channels: Collection<Channel>): HlcResult {
        require(channels.isNotEmpty()) { "Nothing to remove" }
        return editor.gesture { remove(record(id), channels) }
    }

    /** Puts [channels], just removed from [id], back where they were. */
    suspend fun putBack(id: String, channels: Collection<Channel>): HlcResult {
        require(channels.isNotEmpty()) { "Nothing to put back" }
        return editor.gesture { add(record(id), channels) }
    }

    /**
     * Puts [channels] of [id], one after the other in their order, right after [after], or before [before] at the head, where it is null; both null for the
     * end. They are channels of the list ([PlaylistChannel.members]). Null, and nothing is written, when one of them is not there, or [after] and [before] are the other way round.
     */
    suspend fun moveChannels(id: String, channels: List<Channel>, after: Channel?, before: Channel?): HlcResult? {
        require(channels.isNotEmpty()) { "Nothing to move" }
        val order = all()[id]?.order ?: return null
        val places = places(members(id), channels.distinct(), after, before) { order[it]?.key } ?: return null
        return editor.gesture { write(record(id), places.encoded()) }
    }

    /** What to write for [moved], of [all], to come after [after]; null when it cannot be. */
    private fun <T : Any> places(all: List<T>, moved: List<T>, after: T?, before: T?, keyOf: (T) -> String?): Map<T, String>? {
        val rest = all - moved.toSet()
        if (!all.containsAll(moved) || listOfNotNull(after, before).any { it !in rest }) return null
        val low = after?.let(rest::indexOf)
        val high = before?.let(rest::indexOf)
        if (low != null && high != null && low >= high) return null
        val at = low?.plus(1) ?: high ?: rest.size
        return keys(rest.take(at), moved, rest.drop(at), last = null, keyOf)
    }

    /**
     * The keys to write for [added] to come after [after] and before [before]: theirs, and those of the next ones where there is no room. Every one of
     * them has another key when one has none, which would come last whatever is added. [last] is a key that those at the end are to come after as well.
     */
    private fun <T> keys(after: List<T>, added: List<T>, before: List<T> = emptyList(), last: String? = null, keyOf: (T) -> String?): Map<T, String> {
        val following = added + before
        if ((after + before).all { keyOf(it) != null }) {
            val low = listOfNotNull(after.lastOrNull()?.let(keyOf), last).maxOrNull()
            FractionalIndex.placesAfter(low, added.size) { rank -> before.getOrNull(rank)?.let(keyOf) }?.let { return following.zip(it).toMap() }
        }
        val whole = after + following
        return whole.zip(FractionalIndex.spread(null, null, whole.size)).toMap()
    }

    private fun record(id: String) = OverlayRecord.Playlist(profileId, id)

    private fun Map<Channel, String>.encoded(): Map<String, OverlayValue> = entries.associate { (channel, key) -> channel.encode() to OverlayValue.Text(key) }

    private fun requireName(name: String) = require(name.isNotBlank()) { "An empty name" }

    private fun requireNumber(number: Int) = require(number in 1..PlaylistContent.LAST_FIRST_NUMBER) { "Not a number of channel" }

    private companion object {
        /** The whole rule: `false` leaves its lists to a child as its groups are. */
        const val CHILD_NEEDS_PIN_TO_CHANGE = true
    }
}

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

internal const val FIRST_NUMBER = "first_number"

private const val PLAYLIST_KEY = "playlist"
