package io.github.zimbrel.qorvel.core.overlay

/**
 * The gestures of profile [profileId] over the lists it makes, as [ListGestures] has those over its list: what the app writes, for whoever has the published
 * indexes alone. A line is known by the channel that leads it, enters a playlist by that one, and is moved and taken out with every quality of it that is there.
 *
 * A gesture is null when a playlist, a channel or a neighbour it is about is no longer there. Whether a child may make one is to be asked before.
 */
class PlaylistGestures(private val state: OverlayState, private val profileId: String, sources: List<IndexedSource>) {
    private val sources = sources.asAdded()
    private val lists = state.playlistsOf(profileId)

    private val names: Map<Channel, String> = buildMap { sources.forEach { source -> source.channels.forEach { put(Channel(source.id, it.delivered.key), it.name) } } }

    /** The channel that leads the line of each quality. */
    private val leaders: Map<Channel, Channel> by lazy {
        val overlay = state.listOverlay(profileId)
        buildMap { ListArrangement(this@PlaylistGestures.sources.map { it.delivered() }, overlay).arrange(overlay).channels.forEach { line -> line.qualities.forEach { put(it, line.channel) } } }
    }

    /** Makes the playlist [id], a new identifier, called [name], after the other ones and with the lines of [channels]. */
    fun create(id: String, name: String, channels: List<Channel>): ListGesture? {
        requireName(name)
        val members = described(channels.distinct()) ?: return null
        val places = PlaylistOrder.keys(after = lists.keys.toList(), added = listOf(id)) { lists[it]?.position?.key }
        val made = PlaylistContent.nameField(name) + PlaylistContent.firstNumberField(1)
        return ListGesture(
            positioned(places) + fields(id, made) + having(id, members.map { it.item }) + placed(id, members.map { it.item }.zip(FractionalIndex.spread(null, null, members.size)).toMap()) + summaries(members),
            fields(id, PlaylistContent.nameField(null)),
        )
    }

    /** One that was deleted meanwhile stays so: a name would bring it back. */
    fun rename(id: String, name: String): ListGesture? {
        requireName(name)
        return lists[id]?.let { ListGesture(fields(id, PlaylistContent.nameField(name)), fields(id, PlaylistContent.nameField(it.name))) }
    }

    /** Has the numbers of [id] begin at [number]. */
    fun setFirstNumber(id: String, number: Int): ListGesture? {
        require(number in 1..PlaylistContent.LAST_FIRST_NUMBER) { "Not a number of channel" }
        return lists[id]?.let { ListGesture(fields(id, PlaylistContent.firstNumberField(number)), fields(id, PlaylistContent.firstNumberField(it.firstNumber))) }
    }

    /** Its channels stay, for its name alone to bring it back with them. */
    fun delete(id: String): ListGesture? = lists[id]?.let { ListGesture(fields(id, PlaylistContent.nameField(null)), fields(id, PlaylistContent.nameField(it.name))) }

    /** Has the playlist [id] come between [after] and [before], null at the ends. */
    fun move(id: String, after: String?, before: String?): ListGesture? {
        val places = PlaylistOrder.between(lists.keys.toList(), listOf(id), after, before) { lists[it]?.position?.key } ?: return null
        return ListGesture(positioned(places), positioned(places.mapValues { (list, _) -> lists[list]?.position?.key }))
    }

    /** Adds to [id], after all it ever had, the lines of [channels] that are not there yet by any of their qualities. */
    fun add(id: String, channels: List<Channel>): ListGesture? {
        val content = lists[id] ?: return null
        val present = members(id, content)
        val lines = present.mapTo(HashSet(), ::lineOf)
        val added = described(channels.distinct().filter { lineOf(it) !in lines }) ?: return null
        if (added.isEmpty()) return ListGesture(emptyList(), emptyList())
        val items = added.map { it.item }
        val places = PlaylistOrder.keys(present, items, last = content.order.values.maxOfOrNull { it.key }) { content.order[it]?.key }
        return ListGesture(having(id, items) + summaries(added) + placed(id, places), lacking(id, items) + placed(id, former(content, places.keys)))
    }

    /** Takes the lines of [channels] out of [id]. Their positions stay, for them to come back to. */
    fun remove(id: String, channels: Collection<Channel>): ListGesture? {
        val members = linesOf(id, lists[id] ?: return null, channels) ?: return null
        return ListGesture(lacking(id, members), having(id, members))
    }

    /** Has the lines of [channels], one after the other, come between those of [after] and [before] in [id], null at the ends. A missing one moves as the others. */
    fun moveChannels(id: String, channels: List<Channel>, after: Channel?, before: Channel?): ListGesture? {
        val content = lists[id] ?: return null
        val moved = linesOf(id, content, channels) ?: return null
        // Beside the first quality of a neighbour, which is what gives it its place.
        val (low, high) = listOf(after, before).map { beside -> beside?.let { linesOf(id, content, listOf(it))?.first() ?: return null } }
        val places = PlaylistOrder.between(members(id, content), moved, low, high) { content.order[it]?.key } ?: return null
        return ListGesture(placed(id, places), placed(id, former(content, places.keys)))
    }

    private fun members(id: String, content: PlaylistContent): List<Channel> = state.membersOf(profileId, id, content)

    private fun lineOf(channel: Channel): Channel = leaders[channel] ?: channel

    /** Those of [id] that the lines of [channels] stand for; null when it has none of one of them. */
    private fun linesOf(id: String, content: PlaylistContent, channels: Collection<Channel>): List<Channel>? {
        val byLine = members(id, content).groupBy(::lineOf)
        return channels.map(::lineOf).distinct().flatMap { byLine[it] ?: return null }.ifEmpty { null }
    }

    /** Without their logos, as [ListGestures] has it. */
    private fun described(channels: List<Channel>): List<Delivered<Channel>>? = channels.map { Delivered(it, names[it] ?: return null, isLogoKnown = false) }

    private fun former(content: PlaylistContent, channels: Collection<Channel>): Map<Channel, String?> = channels.associateWith { content.order[it]?.key }

    private fun recordOf(id: String): String = SharedRecord.Playlist(profileId, id).encode()

    private fun fields(id: String, values: Map<String, OverlayValue>): List<RecordChange> = recordOf(id).let { record -> values.map { (field, value) -> RecordChange.Field(record, field, value) } }

    private fun positioned(places: Map<String, String?>): List<RecordChange> = places.flatMap { (id, key) -> fields(id, mapOf(POSITION to key.orCleared())) }

    private fun placed(id: String, places: Map<Channel, String?>): List<RecordChange> = fields(id, places.entries.associate { (channel, key) -> channel.encode() to key.orCleared() })

    private fun having(id: String, channels: Collection<Channel>): List<RecordChange> = recordOf(id).let { record -> channels.map { RecordChange.Element(record, it.encode(), isIn = true) } }

    private fun lacking(id: String, channels: Collection<Channel>): List<RecordChange> = recordOf(id).let { record -> channels.map { RecordChange.Element(record, it.encode(), isIn = false) } }

    private fun summaries(items: Collection<Delivered<*>>): List<RecordChange> =
        items.flatMap { delivered -> delivered.summary().let { (record, values) -> values.map { (field, value) -> RecordChange.Field(record.encode(), field, value) } } }

    private fun requireName(name: String) = require(name.isNotBlank()) { "An empty name" }
}
