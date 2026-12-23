package io.github.zimbrel.qorvel.core.overlay

/*
 * Where a line is in a container, whichever of its qualities the user put there: read alike to show the list and to find a place next to
 * the line. The qualities come in the order they are played, the one that leads the line included or not; none for a channel alone.
 */

/** The position given to [item], else to the first of its [qualities] that has one. */
internal fun Map<ListItem, OrderPosition>.ofLine(item: ListItem, qualities: List<Channel>): OrderPosition? =
    get(item) ?: qualities.firstNotNullOfOrNull { get(it) }

/**
 * Its place by default among these, added by the user with the time of each addition: that of the first of [channel] and its [qualities] to be
 * added, [channel] being delivered at [delivery]. Null when none of them was.
 */
internal fun Map<Channel, Hlc?>.placeOfLine(channel: Channel, qualities: List<Channel>, delivery: String): String? =
    (qualities + channel).filter { it in this }.minOfOrNull { DefaultPosition.added(get(it), delivery) }
