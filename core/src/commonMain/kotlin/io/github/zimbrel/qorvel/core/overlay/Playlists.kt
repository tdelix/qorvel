package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.profile.PinPass

/** The lists of profile [profileId] by their identifier, in their order. In a transaction of the caller. */
internal fun QorvelDatabase.playlistsOf(profileId: String): Map<String, PlaylistContent> = buildList {
    fieldsByRecord(SharedRecord.Playlist.prefixOf(profileId)).forEach { (record, fields) ->
        if (record is SharedRecord.Playlist) PlaylistContent.of(fields)?.let { add(record.id to it) }
    }
}.sortedWith(compareBy<Pair<String, PlaylistContent>, OrderPosition?>(nullsLast()) { it.second.position }.thenBy { it.first }).toMap()

/** The channels of the list [record], [content] being what it holds, in their order. In a transaction of the caller. */
internal fun QorvelDatabase.membersOf(record: SharedRecord.Playlist, content: PlaylistContent): List<Channel> =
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

    private fun record(id: String) = SharedRecord.Playlist(profileId, id)

    private fun Map<Channel, String>.encoded(): Map<String, OverlayValue> = entries.associate { (channel, key) -> channel.encode() to OverlayValue.Text(key) }

    private fun requireName(name: String) = require(name.isNotBlank()) { "An empty name" }

    private fun requireNumber(number: Int) = require(number in 1..PlaylistContent.LAST_FIRST_NUMBER) { "Not a number of channel" }

    private companion object {
        /** The whole rule: `false` leaves its lists to a child as its groups are. */
        const val CHILD_NEEDS_PIN_TO_CHANGE = true
    }
}
