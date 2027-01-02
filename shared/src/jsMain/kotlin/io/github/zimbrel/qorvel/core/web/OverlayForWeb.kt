@file:OptIn(ExperimentalJsExport::class)
@file:JsExport

package io.github.zimbrel.qorvel.core.web

import io.github.zimbrel.qorvel.core.classify.AdultDetector
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.DeliveredChannel
import io.github.zimbrel.qorvel.core.overlay.HiddenItem
import io.github.zimbrel.qorvel.core.overlay.IndexedChannel
import io.github.zimbrel.qorvel.core.overlay.IndexedGroup
import io.github.zimbrel.qorvel.core.overlay.IndexedSource
import io.github.zimbrel.qorvel.core.overlay.InSource
import io.github.zimbrel.qorvel.core.overlay.ListGesture
import io.github.zimbrel.qorvel.core.overlay.ListGestures
import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.core.overlay.ListedChannel
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlaySetEntry
import io.github.zimbrel.qorvel.core.overlay.OverlayState
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.core.overlay.PlaylistContent
import io.github.zimbrel.qorvel.core.overlay.PlaylistGestures
import io.github.zimbrel.qorvel.core.overlay.PlaylistName
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.RECORD_RULES
import io.github.zimbrel.qorvel.core.overlay.RecordChange
import io.github.zimbrel.qorvel.core.overlay.SourceIndexContent
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.core.overlay.Title
import io.github.zimbrel.qorvel.core.overlay.TitleCategory
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.core.overlay.coveredOf
import io.github.zimbrel.qorvel.core.overlay.hiddenOf
import io.github.zimbrel.qorvel.core.overlay.listOf
import io.github.zimbrel.qorvel.core.overlay.refused
import io.github.zimbrel.qorvel.core.search.FindableName
import io.github.zimbrel.qorvel.core.search.SearchQuery
import io.github.zimbrel.qorvel.core.settings.ProfileAccents
import io.github.zimbrel.qorvel.core.settings.ProfileBackground
import io.github.zimbrel.qorvel.core.settings.ProfileLanguages
import io.github.zimbrel.qorvel.core.settings.ProfileSettings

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
class SourceGroup(val key: String, val name: String, val order: Double, val adult: Boolean)

/**
 * A channel as the index of its source tells it.
 *
 * [order] is the number the device that read the source gave the channel, gaps included: the default places come from it, so that one the user
 * moved is at the same place everywhere. [country], [theme], [shown], [line], [rank] and [quality] are what that device found: the channels of one
 * line are its qualities, the lowest rank first, unless their [tvgId]s differ.
 */
class SourceChannel(
    val key: String,
    val order: Double,
    val name: String,
    val shown: String?,
    val group: String?,
    val number: Double?,
    val country: String?,
    val theme: String?,
    val adult: Boolean,
    val tvgId: String?,
    val line: String?,
    val rank: Double,
    val quality: String?,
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
 * @property name the name the user or the provider gave it, null for what the site names itself.
 */
class ShownGroup(val grouping: String?, val id: String, val name: String?, val channels: Array<ShownChannel>)

/**
 * A line of the list, that of the channel [key] of the source [source].
 *
 * @property id its identifier in the overlay.
 * @property qualities the identifiers of the channels it stands for, in the order they are played, itself first; empty for one alone.
 * @property quality the mark of the first of [qualities]; null for a channel alone.
 * @property mark the mark that alone tells it from another line of the same name in its group.
 * @property logo the address the user gave its logo, if any.
 */
class ShownChannel(
    val id: String,
    val source: String,
    val key: String,
    val name: String,
    val number: Int,
    val country: String?,
    val theme: String?,
    val qualities: Array<String>,
    val quality: String?,
    val mark: String?,
    val logo: String?,
)

/** A list the profile made, its first number being [firstNumber] whether or not a channel shows there. */
class ShownPlaylist(val id: String, val name: String, val firstNumber: Int, val channels: Array<ShownPlaylistChannel>)

/** The line [channel] of a playlist; one that is [missing], which its provider no longer delivers, has no name. */
class ShownPlaylistChannel(val channel: String, val number: Int, val name: String?, val missing: Boolean)

/** A setting by its key in [settingsRegistry]; [value] as that of a [FieldWrite], null until the profile chose. */
class SettingValue(val key: String, val value: Any?)

/** What a profile sees: the groups of every grouping, one grouping after the other, and the lists it made. */
class ShownList(val groups: Array<ShownGroup>, val playlists: Array<ShownPlaylist>)

/**
 * What a profile hid.
 *
 * @property id its identifier in the overlay, by which [Gestures.show] shows it again.
 * @property kind `channel`, `group`, `country`, `theme`, `country_theme`, `movies` or `series`, the last two for a category of theirs.
 * @property country the code of a country, null for the one that is unknown, and for other kinds; so does [theme].
 * @property name null for what the site names itself, and for what nobody knows the name of.
 * @property qualities how many qualities of one channel it stands for.
 * @property gone a channel that its source no longer delivers.
 */
class HiddenLine(val id: String, val kind: String, val country: String?, val theme: String?, val name: String?, val qualities: Int, val gone: Boolean)

/** A channel that shows nowhere, though it was not hidden: [by] are the identifiers of what hides it, each of them that of a [HiddenLine]. */
class CoveredLine(val id: String, val name: String, val by: Array<String>)

/** A name that can be looked for, made once for all that is typed. */
class Findable(name: String) {
    internal val name = FindableName(name)
}

/** What the user looks for. */
class Query internal constructor(private val query: SearchQuery) {
    /** Whether [name] is found, as in the app: null when it is not, true when it begins with the first word, which has it come before the others. */
    fun isFirst(name: Findable): Boolean? = query.isFirst(name.name)
}

/** What [text] asks for, null when it holds no letter and no digit. */
fun queryOf(text: String): Query? = SearchQuery.of(text)?.let(::Query)

/** What tells an adult channel by its name: whole [words] or runs of them, and [stems], the beginnings of words; the [exceptions] are taken out of the name first. */
class AdultWords(val words: Array<String>, val stems: Array<String>, val exceptions: Array<String>)

/** A source the household keeps; [index] is null until a device published what it delivers. */
class KnownSource(val id: String, val name: String, val createdAt: Double, val index: IndexPlace?)

/** Where the index of a source is, and what it is to be. [key] deciphers it, once unwrapped: a secret. The bytes are in base64url. */
class IndexPlace(val attachment: String, val key: String, val sha256: String, val size: Double, val rawSize: Double, val digest: String, val madeAt: Double)

class KnownProfile(val id: String, val name: String)

/** A field to write, [value] as that of a [FieldWrite]. */
class FieldChange(val record: String, val field: String, val value: Any?)

/** An [element] that is in the set [record] from now on, or no longer. */
class ElementChange(val record: String, val element: String, val isIn: Boolean)

/** What a gesture writes, then what takes it back: each a [FieldChange] or an [ElementChange]. */
class Gesture(val changes: Array<Any>, val undo: Array<Any>)

/**
 * The gestures of a profile over its list, as the app writes them. The items are given by their identifiers in the overlay, a line by that of the channel that
 * leads it. Each gives null when something it is about is no longer there. It holds until the overlay or the sources change.
 */
class Gestures internal constructor(private val gestures: ListGestures, private val playlists: PlaylistGestures, private val settings: ProfileSettings) {
    /** Channels, groups of a provider, countries and themes; no group of the user, which is deleted instead. */
    fun hide(items: Array<String>): Gesture? = gestures.hide(items.map(::itemOf))?.told()

    /** What was hidden, the categories of the movies and of the series included. */
    fun show(items: Array<String>): Gesture = gestures.show(items.map(::itemOf)).told()

    fun addFavourites(channels: Array<String>): Gesture? = gestures.addFavourites(channels.map(::channelOf))?.told()

    fun removeFavourites(channels: Array<String>): Gesture = gestures.removeFavourites(channels.map(::channelOf)).told()

    fun addToGroup(group: String, channels: Array<String>): Gesture? = gestures.addToGroup(ownGroupOf(group), channels.map(::channelOf))?.told()

    fun removeFromGroup(group: String, channels: Array<String>): Gesture? = gestures.removeFromGroup(ownGroupOf(group), channels.map(::channelOf))?.told()

    /** [id] is a new one, that no group ever had: the identifier of the group comes from it. It throws for a blank [name]. */
    fun createGroup(id: String, name: String, channels: Array<String>): Gesture? = gestures.createGroup(PersonalGroup(id), name, channels.map(::channelOf))?.told()

    /** A group of the user, which needs a name, or of a provider, which has its own back when [name] is null, blank or that one. */
    fun renameGroup(group: String, name: String?): Gesture? = when (val its = containerOf(group)) {
        is PersonalGroup -> gestures.renameGroup(its, name.orEmpty())
        is ProviderGroup -> gestures.renameProviderGroup(its, name)
        else -> throw IllegalArgumentException("A group that has no name of its own")
    }?.told()

    fun deleteGroup(group: String): Gesture? = gestures.deleteGroup(ownGroupOf(group))?.told()

    /** For the whole household, as the name of a group of a provider; null, blank or the name delivered gives that one back. */
    fun renameChannel(channel: String, name: String?): Gesture? = gestures.renameChannel(channelOf(channel), name)?.told()

    /** Has [channels] follow one another between [after] and [before] in [group], null at its ends. */
    fun moveChannels(group: String, channels: Array<String>, after: String?, before: String?): Gesture? =
        gestures.moveChannels(containerOf(group), channels.map(::channelOf), after?.let(::channelOf), before?.let(::channelOf))?.told()

    /** The same for [groups], all of the user or all of one grouping. It throws for others: the favourites do not move, nor do groups of two groupings together. */
    fun moveGroups(groups: Array<String>, after: String?, before: String?): Gesture? =
        gestures.moveGroups(groups.map(::containerOf), after?.let(::containerOf), before?.let(::containerOf))?.told()

    /** [id] is a new one, that no playlist ever had. It throws for a blank [name]. */
    fun createPlaylist(id: String, name: String, channels: Array<String>): Gesture? = playlists.create(id, name, channels.map(::channelOf))?.told()

    fun renamePlaylist(id: String, name: String): Gesture? = playlists.rename(id, name)?.told()

    /** Has its numbers begin at [first], from 1 to [lastFirstNumber]. */
    fun numberPlaylist(id: String, first: Int): Gesture? = playlists.setFirstNumber(id, first)?.told()

    fun deletePlaylist(id: String): Gesture? = playlists.delete(id)?.told()

    fun movePlaylist(id: String, after: String?, before: String?): Gesture? = playlists.move(id, after, before)?.told()

    fun addToPlaylist(id: String, channels: Array<String>): Gesture? = playlists.add(id, channels.map(::channelOf))?.told()

    fun removeFromPlaylist(id: String, channels: Array<String>): Gesture? = playlists.remove(id, channels.map(::channelOf))?.told()

    fun moveInPlaylist(id: String, channels: Array<String>, after: String?, before: String?): Gesture? =
        playlists.moveChannels(id, channels.map(::channelOf), after?.let(::channelOf), before?.let(::channelOf))?.told()

    /** Has the profile choose these [values], all at once. It throws for what is no setting of a profile, and for a value that is not of its type. */
    fun choose(values: Array<SettingValue>): Gesture? = settings.set(values.associate { it.key to valueOf(it.value) })?.told()
}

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

    /** Those of [records] that hold what no device can keep: the app leaves them out of what it receives. */
    fun refused(records: Array<String>): Array<String> = state.refused(records.asList()).toTypedArray()

    fun layoutOf(profile: String): Layout =
        state.layoutOf(profile).let { Layout(it.ranking?.code, it.groupMode?.code, it.groupsVariants, it.simplifiesNames, it.showsNumbers) }

    /** What [profile] chose, for all its devices but those that keep a value of their own: every setting it may choose, in the order of the registry. */
    fun settingsOf(profile: String): Array<SettingValue> = ProfileSettings(state, profile).chosen.map { (key, value) -> SettingValue(key, value.toJs()) }.toTypedArray()

    /** In the order they were added. */
    val sources: Array<KnownSource>
        get() = state.sources().map { (id, source) -> KnownSource(id, source.name, source.createdAt.toDouble(), state.indexOf(id)?.place()) }.toTypedArray()

    /** In the order they were made. */
    val profiles: Array<KnownProfile> get() = state.profiles().map { (id, profile) -> KnownProfile(id, profile.name) }.toTypedArray()

    /** What [profile] sees of [sources], as the app shows it until the PIN is given: without the adult channels. With [source], the list of that one alone. */
    fun list(profile: String, sources: Array<Source>, source: String? = null): ShownList {
        val list = state.listOf(profile, sources.map { it.indexed() }, source)
        val shown = HashMap<ListedChannel, ShownChannel>()
        return ShownList(
            list.groups.map { group ->
                ShownGroup(group.grouping?.code, group.container.encode(), group.name, group.channels.map { channel -> shown.getOrPut(channel) { channel.shown() } }.toTypedArray())
            }.toTypedArray(),
            list.playlists.map { playlist ->
                val channels = playlist.channels.map { ShownPlaylistChannel(it.channel.encode(), it.number, it.name, it.isMissing) }
                ShownPlaylist(playlist.id, playlist.name, playlist.firstNumber, channels.toTypedArray())
            }.toTypedArray(),
        )
    }

    /** What [profile] hid of [sources], in the order of the app: without what is adult, which [adults] tells of what the sources no longer deliver. */
    fun hidden(profile: String, sources: Array<Source>, adults: AdultWords): Array<HiddenLine> =
        state.hiddenOf(profile, sources.map { it.indexed() }, AdultDetector(adults.words.asList(), adults.stems.asList(), adults.exceptions.asList())).map { it.line() }.toTypedArray()

    /** The channels of [sources] that [profile] sees nowhere because of a group, a country or a theme it hid. The adult ones are left out. */
    fun covered(profile: String, sources: Array<Source>): Array<CoveredLine> =
        state.coveredOf(profile, sources.map { it.indexed() }).map { line -> CoveredLine(line.channel.encode(), line.name, line.by.map { it.encode() }.toTypedArray()) }.toTypedArray()

    /** What [profile] may do to that list, that of [source] alone or that of all the [sources]. */
    fun gestures(profile: String, sources: Array<Source>, source: String? = null): Gestures =
        sources.map { it.indexed() }.let { Gestures(ListGestures(state, profile, it, source), PlaylistGestures(state, profile, it), ProfileSettings(state, profile, source)) }
}

/** The version of the rules of [Overlay.refused]: what was refused by former ones may be taken now. */
val recordRules: Int = RECORD_RULES

/** The identifier in the overlay of the group of the user that [Gestures.createGroup] makes of [id]. */
fun ownGroup(id: String): String = PersonalGroup(id).encode()

/** The highest number a playlist may begin at. */
val lastFirstNumber: Int = PlaylistContent.LAST_FIRST_NUMBER

/** The most letters in the name of a playlist. */
val longestPlaylistName: Int = PlaylistName.MAX_LENGTH

/** The name of a playlist as it is kept, from what was [typed]. */
fun playlistName(typed: String): String = PlaylistName.of(typed)

/** Why a playlist cannot be called [name], as [playlistName] gives it, beside the [others]: `empty`, `too_long` or `taken`; null when it can. */
fun refusedPlaylistName(name: String, others: Array<String>): String? = PlaylistName.refusal(name, others.asList())?.name?.lowercase()

/** A background of the app, [code] being what is kept of it and [colour] what it looks like, as `#rrggbb`. */
class Background(val code: String, val colour: String)

/** The backgrounds a profile may choose, the original one first: that one is kept as null. */
val backgrounds: Array<Background> = ProfileBackground.entries.map { Background(it.code, "#" + it.rgb.toString(16).padStart(6, '0')) }.toTypedArray()

/** The accents a profile may choose, as `#rrggbb`, beside the free ones of [accentOfHue]; the original one is the first, and is kept as null. */
val accents: Array<String> = ProfileAccents.ALL.toTypedArray()

/** The accent of a hue, in degrees. */
fun accentOfHue(hue: Int): String = ProfileAccents.ofHue(hue)

/** The hues the app offers are this far apart, [firstHue] being one of them. */
val hueStep: Int = ProfileAccents.HUE_STEP
val firstHue: Int = ProfileAccents.FIRST_HUE

/** The languages the app speaks, as a profile keeps them. */
val interfaceLanguages: Array<String> = ProfileLanguages.INTERFACE.toTypedArray()

/** Those the app offers for the tracks, past the ones it speaks. */
val otherTrackLanguages: Array<String> = ProfileLanguages.OTHER_TRACKS.toTypedArray()

/** What a browser starts from. */
fun emptyOverlay(): Overlay = Overlay(OverlayState())

private fun Source.indexed() = IndexedSource(
    id,
    createdAt.toWhole(),
    groups.map { IndexedGroup(it.key, it.name, it.order.toWhole(), it.adult) },
    channels.map {
        val delivered = DeliveredChannel(it.key, it.group, it.order.toWhole(), it.country, it.theme, it.tvgId, it.line, it.rank.toWholeInt())
        IndexedChannel(delivered, it.name, it.shown, it.number?.toWhole(), it.adult, it.quality)
    },
)

private fun ListedChannel.shown() = ShownChannel(
    channel.encode(), channel.sourceId, channel.key, name, number, place.country, place.theme, qualities.map { it.encode() }.toTypedArray(), quality, mark, logoUrl,
)

private fun HiddenItem.line(): HiddenLine {
    val both = item as? CountryTheme
    val kind = when (val its = item) {
        is Channel -> "channel"
        is ProviderGroup -> "group"
        is Country -> "country"
        is Theme -> "theme"
        is CountryTheme -> "country_theme"
        is TitleCategory -> if (its.kind == TitleKind.MOVIES) "movies" else "series"
        is Title, is InSource -> error("Never among what is hidden")
    }
    return HiddenLine(item.encode(), kind, both?.country ?: (item as? Country)?.code, both?.theme ?: (item as? Theme)?.code, name, qualities, isGone)
}

private fun ListGesture.told() = Gesture(changes.written(), undo.written())

private fun List<RecordChange>.written(): Array<Any> = map {
    when (it) {
        is RecordChange.Field -> FieldChange(it.recordId, it.field, it.value.toJs())
        is RecordChange.Element -> ElementChange(it.recordId, it.element, it.isIn)
    }
}.toTypedArray()

private fun itemOf(id: String): ListItem = requireNotNull(ListItem.decode(id)) { "Not an item of the list" }

private fun channelOf(id: String): Channel = requireNotNull(itemOf(id) as? Channel) { "Not a channel" }

private fun containerOf(id: String): OrderContainer = requireNotNull(OrderContainer.decode(id)) { "Not a group" }

private fun ownGroupOf(id: String): PersonalGroup = requireNotNull(containerOf(id) as? PersonalGroup) { "Not a group of the user" }

private fun SourceIndexContent.place() =
    IndexPlace(attachment.id, attachment.key, attachment.sha256, attachment.size.toDouble(), attachment.rawSize.toDouble(), digest, madeAt.toDouble())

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
