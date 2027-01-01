package io.github.zimbrel.qorvel.ui

import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.EffectiveList

/** The line [channel] is in, by the quality that leads it: another one may since the channel plays. Null when the list does not have it. */
fun EffectiveList.lineOf(channel: Channel?): Channel? = channels.lineOf(channel)

internal fun Map<Channel, EffectiveChannel>.lineOf(channel: Channel?): Channel? = when (channel) {
    null -> null
    in this -> channel
    else -> entries.firstOrNull { (_, its) -> its.variants.any { it.channel == channel } }?.key
}

/** What tells a line from the others whichever of its [qualities] leads it: the list stays where it is as another one does. */
internal fun lineKey(lead: Channel, qualities: Collection<Channel>): String =
    (qualities.minWithOrNull(compareBy({ it.sourceId }, { it.key })) ?: lead).let { "${it.sourceId}/${it.key}" }
