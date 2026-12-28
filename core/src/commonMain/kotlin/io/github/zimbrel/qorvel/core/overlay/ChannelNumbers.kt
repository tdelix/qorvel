package io.github.zimbrel.qorvel.core.overlay

/**
 * A channel number as typed on a remote, one digit after the other: [MAX_DIGITS] at most, those that follow being ignored. A leading
 * zero takes no place, and zero alone shows as such.
 */
class NumberEntry private constructor(val digits: String) {
    /** The number typed; zero leads to no channel. */
    val value: Int get() = digits.toIntOrNull() ?: 0

    /** The entry with [digit], from 0 to 9, after those typed. */
    fun type(digit: Int): NumberEntry {
        require(digit in 0..9) { "a digit" }
        return when {
            digits == "0" || digits.isEmpty() -> NumberEntry(digit.toString())
            digits.length >= MAX_DIGITS -> this
            else -> NumberEntry(digits + digit)
        }
    }

    override fun equals(other: Any?) = other is NumberEntry && other.digits == digits

    override fun hashCode() = digits.hashCode()

    override fun toString() = "NumberEntry($digits)"

    companion object {
        /** As many digits as a channel number can have. */
        const val MAX_DIGITS = 6

        /** Nothing typed yet. */
        val NONE = NumberEntry("")
    }
}

/**
 * A channel found by its number, with the key of the group the zap is to go on from. [variant] is the quality of its line the number
 * is that of, when it is not the line's own; null otherwise.
 */
data class NumberedChannel(val channel: Channel, val group: String, val variant: Channel? = null)

/** Finds a channel by the number the list shows of it. */
object ChannelNumbers {

    /**
     * The channel of [groups] whose number is [number], among those [channels] shows: a hidden one, or one for adults while they are
     * locked, is not found. Several sources number from 1, and a rank may equal a number given by a provider; the one chosen is, in
     * this order, of the source of [playing], numbered by its provider, in the group playing ([group]), the first of the list. Its group
     * is the one playing when it is there, else the first that is neither the favourites nor a personal group, else the first; never the
     * channels watched last unless they are the group playing. The number
     * of another quality of a line leads to that line.
     *
     * Where the group playing is one of [playlists], only its own numbers count: one it does not have, or whose channel is missing, leads
     * nowhere, whatever the list has under it.
     */
    fun find(number: Int, groups: List<EffectiveGroup>, channels: Map<Channel, EffectiveChannel>, playing: Channel?, group: String?, playlists: List<EffectivePlaylist> = emptyList()): NumberedChannel? {
        if (number <= 0) return null
        playlists.firstOrNull { it.key == group }?.let { playlist -> return playlist.channelAt(number)?.let { NumberedChannel(it.channel, playlist.key) } }
        // With the other quality whose number it is.
        val found = LinkedHashMap<Channel, Variant?>()
        // Each of the channels watched last is in a group of its own too: they would only win the ties of a number.
        groups.forEach { each ->
            if (each.container == OrderContainer.Recent) return@forEach
            each.channels.forEach { channel ->
                val its = channels[channel]
                when {
                    its == null || channel in found -> Unit
                    its.number == number -> found[channel] = null
                    else -> its.variants.firstOrNull { it.number == number }?.let { found[channel] = it }
                }
            }
        }
        val candidates = found.keys
        val current = group?.let { key -> groups.firstOrNull { it.key == key } }
        val chosen = candidates.withIndex().minWithOrNull(
            compareBy(
                { it.value.sourceId != playing?.sourceId },
                { (found[it.value]?.isProviderNumber ?: channels.getValue(it.value).isProviderNumber).not() },
                { current?.channels?.contains(it.value) != true },
                { it.index },
            ),
        )?.value ?: return null
        val within = current?.takeIf { chosen in it.channels }
            ?: groups.firstOrNull { chosen in it.channels && it.container !is OrderContainer.Favourites && it.container !is PersonalGroup && it.container != OrderContainer.Recent }
            ?: groups.first { chosen in it.channels && it.container != OrderContainer.Recent }
        return NumberedChannel(chosen, within.key, found[chosen]?.channel)
    }
}
