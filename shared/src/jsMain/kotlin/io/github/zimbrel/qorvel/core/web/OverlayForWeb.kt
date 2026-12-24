@file:OptIn(ExperimentalJsExport::class)
@file:JsExport

package io.github.zimbrel.qorvel.core.web

import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.ArrangedChannel
import io.github.zimbrel.qorvel.core.overlay.ArrangedGroup
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.DeliveredChannel
import io.github.zimbrel.qorvel.core.overlay.DeliveredSource
import io.github.zimbrel.qorvel.core.overlay.ListArrangement
import io.github.zimbrel.qorvel.core.overlay.ListOverlay
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlaySetEntry
import io.github.zimbrel.qorvel.core.overlay.OverlayState
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.Theme

// What the web sees of this module: classes of plain values, and the overlay itself. Clocks and identifiers are the texts the devices
// exchange, times and integers are JavaScript numbers. No message of an error tells what the user watches.

/**
 * One field of a record, as written at [clock].
 *
 * @property value a string, an integer, or null for a field that is cleared.
 */
class FieldWrite(val record: String, val field: String, val value: Any?, val clock: String)

/** One addition of [element] to the set [record], and the time of its removal if it was removed. */
class SetAddition(val record: String, val element: String, val tag: String, val removedAt: Double?)

/**
 * What a source delivers.
 *
 * @property createdAt when the user added the source: it gives their order, their identifiers parting equals.
 */
class Source(val id: String, val createdAt: Double, val groups: Array<SourceGroup>, val channels: Array<SourceChannel>)

/** [order] as that of a [SourceChannel]. */
class SourceGroup(val key: String, val order: Double)

/**
 * [order] is the number the device that read the source gave the channel, gaps included: the default places come from it, so that one the user
 * moved is at the same place everywhere. [country], [theme], [line] and [rank] are what that device found: the channels of one line are its qualities, the lowest rank
 * first.
 */
class SourceChannel(
    val key: String,
    val order: Double,
    val group: String?,
    val country: String?,
    val theme: String?,
    val guide: String?,
    val line: String?,
    val rank: Double,
)

/** How a profile groups its lists; [ranking] and [groupMode] are null until it chose. */
class Layout(
    val ranking: String?,
    val groupMode: String?,
    val groupsVariants: Boolean,
    val simplifiesNames: Boolean,
    val showsNumbers: Boolean,
)

/**
 * A group that shows.
 *
 * @property grouping `provider`, `country`, `theme` or `country_theme`; null for the favourites and the groups of the user, which every grouping has first.
 * @property id its identifier in the overlay.
 * @property name the name the user gave it, if any.
 */
class ShownGroup(val grouping: String?, val id: String, val name: String?, val channels: Array<ShownChannel>)

/**
 * A line of the list, that of the channel [key] of the source [source].
 *
 * @property id its identifier in the overlay.
 * @property qualities the identifiers of the channels it stands for, in the order they are played, itself first; empty for one alone.
 * @property name the name the user gave it, if any; [logo] likewise.
 */
class ShownChannel(
    val id: String,
    val source: String,
    val key: String,
    val country: String?,
    val theme: String?,
    val qualities: Array<String>,
    val name: String?,
    val logo: String?,
)

/** Everything the user did, as this browser knows it. Unchanging: a merge gives another one. */
class Overlay internal constructor(private val state: OverlayState) {
    /** Every field ever written, the cleared ones included. */
    val writes: Array<FieldWrite> get() = state.fields.map { FieldWrite(it.recordId, it.field, it.value.toJs(), it.hlc.encode()) }.toTypedArray()

    /** Every addition, removed ones included. */
    val additions: Array<SetAddition>
        get() = state.entries.map { SetAddition(it.recordId, it.element, it.tag.encode(), it.removedAtMillis?.toDouble()) }.toTypedArray()

    /** The elements present in the set [record]. */
    fun elementsOf(record: String): Array<String> = state.elementsOf(record).toTypedArray()

    /**
     * With what other devices wrote, in any order and however often. It throws, and merges nothing, if one of them is malformed:
     * [readClock] and the type of the values tell.
     */
    fun mergedWith(writes: Array<FieldWrite>, additions: Array<SetAddition>): Overlay = Overlay(
        state.mergedWith(
            writes.map { OverlayField(it.record, it.field, valueOf(it.value), clockOf(it.clock)) },
            additions.map { OverlaySetEntry(it.record, it.element, clockOf(it.tag), it.removedAt?.toWhole()) },
        ),
    )

    fun layoutOf(profile: String): Layout =
        state.layoutOf(profile).let { Layout(it.ranking?.code, it.groupMode?.code, it.groupsVariants, it.simplifiesNames, it.showsNumbers) }

    /** The groups of [profile] that show, in their order, those of every grouping one after the other. */
    fun list(profile: String, sources: Array<Source>): Array<ShownGroup> {
        val overlay = state.listOverlay(profile)
        val shown = HashMap<ArrangedChannel, ShownChannel>()
        return ListArrangement(sources.sortedWith(compareBy({ it.createdAt }, { it.id })).map { it.delivered() }, overlay).arrange(overlay).groups
            .filter { it.channels.isNotEmpty() || it.container is PersonalGroup }
            .map { group ->
                val channels = group.channels.map { channel -> shown.getOrPut(channel) { channel.shown(overlay) } }
                ShownGroup(group.grouping?.code, group.container.encode(), group.nameIn(overlay), channels.toTypedArray())
            }
            .toTypedArray()
    }
}

/** What a browser starts from. */
fun emptyOverlay(): Overlay = Overlay(OverlayState())

private fun Source.delivered() = DeliveredSource(
    id,
    createdAt.toWhole(),
    groups.associate { it.key to it.order.toWhole() },
    channels.sortedBy { it.order }.map { DeliveredChannel(it.key, it.group, it.order.toWhole(), it.country, it.theme, it.guide, it.line, it.rank.toWholeInt()) },
)

private fun ArrangedChannel.shown(overlay: ListOverlay): ShownChannel {
    val corrections = overlay.channelCorrections[channel]
    return ShownChannel(
        channel.encode(), channel.sourceId, channel.key,
        (place.country.container as Country).code, (place.theme.container as Theme).code,
        qualities.map { it.encode() }.toTypedArray(),
        corrections?.name, corrections?.logoUrl,
    )
}

private fun ArrangedGroup.nameIn(overlay: ListOverlay): String? = when (val container = container) {
    is PersonalGroup -> overlay.personalGroups.firstOrNull { it.group == container }?.state?.name
    is ProviderGroup -> overlay.groupCorrections[container]?.name
    else -> null
}

private val ListGrouping.code: String
    get() = when (this) {
        ListGrouping.PROVIDER -> "provider"
        ListGrouping.COUNTRY -> "country"
        ListGrouping.THEME -> "theme"
        ListGrouping.COUNTRY_THEME -> "country_theme"
    }

private fun valueOf(value: Any?): OverlayValue = when (value) {
    null -> OverlayValue.Cleared
    is String -> OverlayValue.Text(value)
    is Number -> OverlayValue.Integer(value.toDouble().toWhole())
    else -> throw IllegalArgumentException("The value of a field is a string, an integer or null")
}

private fun OverlayValue.toJs(): Any? = when (this) {
    is OverlayValue.Text -> value
    is OverlayValue.Integer -> value.toDouble()
    OverlayValue.Cleared -> null
    is OverlayValue.Sealed -> error("Nothing here is sealed")
}
