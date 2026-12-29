package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.profile.PinPass

/** [members] in the order they are played, one that no position was given coming last. */
internal fun VariantContent.ordered(members: Set<Channel>): List<Channel> =
    members.sortedWith(compareBy<Channel> { it != main }.thenBy(nullsLast()) { order[it] }.thenBy { it.encode() })

/**
 * Channels of several sources that someone said are one, two at least: [channels] in the order they are played. Two sources that were merged may have left it two channels of the one that
 * stays: the first is of it, and the others are [leftOut] until the variant changes.
 */
data class ChannelVariant(val id: String, val channels: List<Channel>, internal val leftOut: List<Channel> = emptyList())

/**
 * The variants of the household, by their identifier; a channel two devices put in two of them is of the first. It is told as they are read, alike on every device: whatever was merged where,
 * nothing is written for it. In a transaction of the caller.
 */
internal fun QorvelDatabase.variants(): List<ChannelVariant> {
    val known = HashSet<Channel>()
    val items = itemsByRecord(SharedRecord.Variant.PREFIX)
    return fieldsByRecord(SharedRecord.Variant.PREFIX).entries.sortedBy { it.key.encode() }.mapNotNull { (record, fields) ->
        if (record !is SharedRecord.Variant) return@mapNotNull null
        val members = items[record].orEmpty().filterIsInstance<Channel>().filterTo(HashSet()) { it !in known }
        val (channels, leftOut) = VariantContent.of(fields, members).ordered(members).let { all -> all.distinctBy { it.sourceId }.let { it to all - it.toSet() } }
        if (channels.size < 2) null else ChannelVariant(record.id, channels, leftOut).also { known += channels }
    }
}

/** Two channels someone said are not one, whichever comes first. */
internal data class ApartPairs(private val pairs: Set<Pair<Channel, Channel>>) {
    fun holds(one: Channel, other: Channel): Boolean = inOrder(one, other) in pairs
}

/** The pairs that are not to be proposed again. In a transaction of the caller. */
internal fun QorvelDatabase.apartPairs(): ApartPairs = ApartPairs(buildSet {
    fieldsByRecord(OverlayRecord.CHANNELS_PREFIX).forEach { (record, fields) ->
        if (record is OverlayRecord.ChannelMeta) fields.values.forEach { field -> if (field.value == OverlayValue.Integer(1)) apartFrom(field.field)?.let { add(record.channel to it) } }
    }
})

/** The pair as it is written: in the record of the first one. */
internal fun inOrder(one: Channel, other: Channel): Pair<Channel, Channel> = if (one.encode() <= other.encode()) one to other else other to one

/**
 * The gestures over the channels of several sources that stand for one another ([SharedRecord.Variant]). They are common to the household, so null, and nothing is
 * written, for the profile of a child without the pass of its PIN, as in [ProfileOverlay.correctChannel]. The qualities a channel has in its own source are no part
 * of it: its line has them already.
 */
class ChannelVariants internal constructor(private val profileId: String, private val editor: OverlayEditor, private val newId: () -> String) {

    /** Those there are, whether their channels are still delivered or not. */
    suspend fun all(): List<ChannelVariant> = editor.reading { variants() }

    /**
     * Has [channels], of as many sources, stand for one another in their order. Where some already do, the others join them after theirs, and take the place of the
     * one their source had there. What was [refused][refuse] of them no longer is.
     *
     * @throws IllegalArgumentException if two are of one source, or of two variants.
     */
    suspend fun accept(channels: List<Delivered<Channel>>, pass: PinPass? = null): HlcResult? {
        val items = channels.map { it.item }
        require(items.size > 1 && items.distinctBy { it.sourceId }.size == items.size) { "Not channels of several sources" }
        return editor.unlocked(profileId, pass) {
            val id = newId()
            editor.gestureOver({ variants() to apartPairs() }) { (all, apart) ->
                val joined = all.filter { variant -> variant.channels.any { it in items } }
                require(joined.size < 2) { "Channels of two variants" }
                val known = joined.firstOrNull()?.channels.orEmpty()
                val new = items - known.toSet()
                val replaced = known.filter { former -> new.any { it.sourceId == former.sourceId } }
                val leaving = replaced + joined.flatMap { it.leftOut }.filter { it !in new }
                val members = known - replaced.toSet() + new
                val record = SharedRecord.Variant(joined.firstOrNull()?.id ?: id)
                write(record, VariantContent.mainField(members.first()))
                write(record, members.zip(FractionalIndex.spread(null, null, members.size)).associate { (channel, key) -> channel.encode() to OverlayValue.Text(key) })
                add(record, new)
                if (leaving.isNotEmpty()) remove(record, leaving)
                describe(channels)
                members.pairs().filter { (one, other) -> apart.holds(one, other) }.forEach { writeApart(it, OverlayValue.Cleared) }
            }
        }
    }

    /** Keeps that [channels] are not one, whichever two of them, but for those that already stand for one another: they are not proposed together again. */
    suspend fun refuse(channels: List<Channel>, pass: PinPass? = null): HlcResult? {
        require(channels.distinct().size > 1) { "Nothing to tell apart" }
        return editor.unlocked(profileId, pass) {
            editor.gestureOver({ variants() }) { all ->
                val pairs = channels.distinct().pairs().filterNot { (one, other) -> all.any { one in it.channels && other in it.channels } }
                pairs.forEach { writeApart(it, OverlayValue.Integer(1)) }
            }
        }
    }

    /** Takes [channel] out of the variant [id], where it is not proposed again. */
    suspend fun separate(id: String, channel: Channel, pass: PinPass? = null): HlcResult? = editor.unlocked(profileId, pass) {
        editor.gestureOver({ variants() }) { all ->
            val variant = all.firstOrNull { it.id == id }
            val others = variant?.channels.orEmpty() - channel
            // The last one stands for nothing.
            remove(SharedRecord.Variant(id), (if (others.size < 2) others + channel else listOf(channel)) + variant?.leftOut.orEmpty())
            others.forEach { writeApart(it to channel, OverlayValue.Integer(1)) }
        }
    }

    private fun OverlayEditor.Gesture.writeApart(pair: Pair<Channel, Channel>, value: OverlayValue) {
        val (one, other) = inOrder(pair.first, pair.second)
        write(OverlayRecord.ChannelMeta(one), mapOf(APART_PREFIX + other.encode() to value))
    }

    private fun List<Channel>.pairs(): List<Pair<Channel, Channel>> = flatMapIndexed { index, one -> drop(index + 1).map { one to it } }
}
