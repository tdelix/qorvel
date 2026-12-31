package io.github.zimbrel.qorvel.core.overlay

/** The group of the channels a profile watched last, made as its list is shown: nothing of it is written. */
object RecentChannels {
    /** As many as it shows at most. */
    const val SHOWN = 20

    /**
     * The channels of [latest], the last watched first, that [channels] shows: hidden ones, adult ones while they are locked and those gone
     * from the list are left out before the count, for none of them to take a place. Null when none is left.
     */
    fun group(latest: List<Channel>, channels: Map<Channel, EffectiveChannel>): EffectiveGroup? =
        latest.asSequence().filter { it in channels }.take(SHOWN).toList().takeIf { it.isNotEmpty() }?.let { EffectiveGroup(OrderContainer.Recent, null, it) }
}
