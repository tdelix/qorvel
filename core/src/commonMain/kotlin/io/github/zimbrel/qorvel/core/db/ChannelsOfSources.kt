package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel

/**
 * The channels of several sources, each in the map of its own, [bySource], as one map: nothing of them is copied, for there are many and one list or another is often made again. Two are equal
 * where they hold the very same maps.
 */
class ChannelsOfSources private constructor(private val bySource: Map<String, Map<Channel, EffectiveChannel>>) : AbstractMap<Channel, EffectiveChannel>() {
    override val size: Int get() = bySource.values.sumOf { it.size }

    override fun isEmpty(): Boolean = bySource.values.all { it.isEmpty() }

    override fun containsKey(key: Channel): Boolean = bySource[key.sourceId]?.containsKey(key) == true

    override fun get(key: Channel): EffectiveChannel? = bySource[key.sourceId]?.get(key)

    override val entries: Set<Map.Entry<Channel, EffectiveChannel>> = object : AbstractSet<Map.Entry<Channel, EffectiveChannel>>() {
        override val size: Int get() = this@ChannelsOfSources.size

        override fun iterator(): Iterator<Map.Entry<Channel, EffectiveChannel>> = bySource.values.asSequence().flatMap { it.entries }.iterator()
    }

    override fun equals(other: Any?): Boolean =
        this === other || (other is ChannelsOfSources && bySource.size == other.bySource.size && bySource.all { (source, channels) -> other.bySource[source] === channels })

    override fun hashCode(): Int = bySource.keys.hashCode()

    companion object {
        /** Those of a single one are given as they are. */
        fun of(bySource: Map<String, Map<Channel, EffectiveChannel>>): Map<Channel, EffectiveChannel> = bySource.values.singleOrNull() ?: ChannelsOfSources(bySource)
    }
}
