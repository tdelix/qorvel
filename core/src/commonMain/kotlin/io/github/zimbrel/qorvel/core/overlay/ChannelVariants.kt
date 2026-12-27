package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.profile.PinPass

/**
 * What an [OverlayRecord.Variant] holds beside the set of its channels: [main] is the one played first, null until one is chosen, and [order] the
 * positions the others follow in.
 */
internal data class VariantContent(val main: Channel?, val order: Map<ListItem, OrderPosition>) {
    /** [members] in the order they are played, one that no position was given coming last. */
    fun ordered(members: Set<Channel>): List<Channel> =
        members.sortedWith(compareBy<Channel> { it != main }.thenBy(nullsLast()) { order[it] }.thenBy { it.encode() })

    companion object {
        /** [members] is the set of its channels: a first one that left it, its source being deleted for one, is none. */
        fun of(fields: Map<String, OverlayField>, members: Set<ListItem>) =
            VariantContent(fields[MAIN]?.mainOfVariant()?.takeIf { it in members }, positionsOf(fields))
    }
}

/** The channel played first that this field names, null for any other field. */
internal fun OverlayField.mainOfVariant(): Channel? =
    if (field == MAIN && OverlayRecord.decode(recordId) is OverlayRecord.Variant) (value as? OverlayValue.Text)?.value?.let(ListItem::decode) as? Channel else null

/** Channels of several sources that someone said are one, two at least: [channels] in the order they are played. */
data class ChannelVariant(val id: String, val channels: List<Channel>)

/** The variants of the household, by their identifier; a channel two devices put in two of them is of the first. In a transaction of the caller. */
internal fun QorvelDatabase.variants(): List<ChannelVariant> {
    val known = HashSet<Channel>()
    val items = itemsByRecord(OverlayRecord.VARIANTS_PREFIX)
    return fieldsByRecord(OverlayRecord.VARIANTS_PREFIX).entries.sortedBy { it.key.encode() }.mapNotNull { (record, fields) ->
        if (record !is OverlayRecord.Variant) return@mapNotNull null
        val members = items[record].orEmpty().filterIsInstance<Channel>().filterTo(HashSet()) { it !in known }
        if (members.size < 2) null else ChannelVariant(record.id, VariantContent.of(fields, members).ordered(members)).also { known += members }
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
private fun inOrder(one: Channel, other: Channel): Pair<Channel, Channel> = if (one.encode() <= other.encode()) one to other else other to one

/** The channel that [field], of the record of another one, says is not that one; null for any other field. */
internal fun apartFrom(field: String): Channel? = if (field.startsWith(APART)) ListItem.decode(field.removePrefix(APART)) as? Channel else null

/**
 * The gestures over the channels of several sources that stand for one another ([OverlayRecord.Variant]). They are common to the household, so null, and nothing is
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
                val members = known - replaced.toSet() + new
                val record = OverlayRecord.Variant(joined.firstOrNull()?.id ?: id)
                write(record, mapOf(MAIN to OverlayValue.Text(members.first().encode())))
                write(record, members.zip(FractionalIndex.spread(null, null, members.size)).associate { (channel, key) -> channel.encode() to OverlayValue.Text(key) })
                add(record, new)
                if (replaced.isNotEmpty()) remove(record, replaced)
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
            val others = all.firstOrNull { it.id == id }?.channels.orEmpty() - channel
            // The last one stands for nothing.
            remove(OverlayRecord.Variant(id), if (others.size < 2) others + channel else listOf(channel))
            others.forEach { writeApart(it to channel, OverlayValue.Integer(1)) }
        }
    }

    private fun OverlayEditor.Gesture.writeApart(pair: Pair<Channel, Channel>, value: OverlayValue) {
        val (one, other) = inOrder(pair.first, pair.second)
        write(OverlayRecord.ChannelMeta(one), mapOf(APART + other.encode() to value))
    }

    private fun List<Channel>.pairs(): List<Pair<Channel, Channel>> = flatMapIndexed { index, one -> drop(index + 1).map { one to it } }
}

private const val MAIN = "main"

/** What the field that tells a channel from another one starts with; the other one follows. */
private const val APART = "apart/"
