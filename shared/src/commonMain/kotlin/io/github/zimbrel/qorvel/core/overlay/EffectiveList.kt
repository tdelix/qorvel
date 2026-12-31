package io.github.zimbrel.qorvel.core.overlay

import kotlin.time.ComparableTimeMark

/**
 * A group of the list: [container] is a [OrderContainer.Favourites], a [PersonalGroup], a [ProviderGroup] or a
 * [DetectedGroup]. [name] is null for what the app names itself, and for a group the provider did not name.
 */
data class EffectiveGroup(val container: OrderContainer, val name: String?, val channels: List<Channel>) {
    /** What tells the group from the others of the list, and finds its element of the overlay again ([OrderContainer.decode]). */
    val key: String = container.encode()
}

/** What the list shows of a channel; [place] is its country and its theme, corrections included. The replay is as delivered. */
data class EffectiveChannel(
    val name: String,
    /** As delivered, or its rank in the delivery: two sources may share one. */
    val number: Int,
    val place: CountryTheme,
    val hasReplay: Boolean,
    val replayDays: Int?,
    /** Whether [number] is the provider's rather than a rank. */
    val isProviderNumber: Boolean = false,
    /** The qualities the line stands for, in the order they are played, its own first; empty for a channel alone. */
    val variants: List<Variant> = emptyList(),
    /** The quality whose guide the line shows, its own having none; null for its own. */
    val guideFrom: Channel? = null,
    /** Whether the user took the channel out of the line of its other qualities. */
    val isAlone: Boolean = false,
    /** The name its provider delivers, when [name] is another one; null when it is that one. */
    val deliveredName: String? = null,
    /**
     * The mark of its quality, when it alone tells it from a line of the same name in its group of the provider (`FHD` and `HD` of one
     * channel its guide parts); null otherwise.
     */
    val mark: String? = null,
) {
    /** The mark of the quality the line plays first, null without one. */
    val quality: String? get() = variants.firstOrNull()?.quality
}

/**
 * One quality of a line: [channel], its name, its [number] as [EffectiveChannel.number] and the mark its name gives, null without one;
 * [deliveredName] as [EffectiveChannel.deliveredName].
 */
data class Variant(
    val channel: Channel,
    val name: String,
    val number: Int,
    val isProviderNumber: Boolean,
    val quality: String?,
    val deliveredName: String? = null,
)

/**
 * The channels as a profile organises them, in one grouping: its favourites, its personal groups, empty ones included, then
 * the groups of the grouping. A channel is known by its identity alone, which a new name leaves as it is; [channels] tells the rest.
 *
 * @property isCurrent whether nothing the list is made from changed since. One that is not may miss new channels or show
 *   what was just hidden: it is to be made again.
 * @property readAt what was written before that moment is in it, as long as [isCurrent].
 * @property showsNumbers whether the profile wants the numbers of the channels shown; they have theirs in [channels] either way, for the one typed.
 * @property playlists the lists the profile made of channels of any source, in their order, apart from the [groups]: a channel of theirs that is in
 *   [channels] may be in no group, its own being hidden.
 */
class EffectiveList(
    val groups: List<EffectiveGroup>,
    val channels: Map<Channel, EffectiveChannel>,
    val isCurrent: Boolean,
    val readAt: ComparableTimeMark,
    val showsNumbers: Boolean,
    val playlists: List<EffectivePlaylist> = emptyList(),
)
