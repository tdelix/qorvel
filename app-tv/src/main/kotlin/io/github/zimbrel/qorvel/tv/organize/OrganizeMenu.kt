package io.github.zimbrel.qorvel.tv.organize

import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.tv.channels.ChannelGroup
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus
import io.github.zimbrel.qorvel.tv.channels.ChannelListPosition

/** A line of a menu; the screen names it from what the menu is of. */
sealed interface MenuEntry

enum class MenuAction : MenuEntry {
    ADD_FAVOURITE, REMOVE_FAVOURITE, RENAME, CHANGE_LOGO, MOVE, HIDE_CHANNEL, HIDE_COUNTRY, HIDE_THEME,
    RENAME_GROUP, DELETE_GROUP,

    /** From the group of the channels watched last, which the channel is selected in. */
    REMOVE_FROM_RECENT,

    /** From the personal group the channel is selected in. */
    REMOVE_FROM_GROUP,

    /** Of a channel: lists the playlists it may go to, whatever their channels are of. */
    ADD_TO_PLAYLIST,

    /** From the playlist the channel is selected in. */
    REMOVE_FROM_PLAYLIST,

    /** Empty from the menu of a group, with the channel from the choice of its playlist. */
    NEW_PLAYLIST, RENAME_PLAYLIST, DELETE_PLAYLIST,

    /** Of a playlist: where its numbers begin. */
    FIRST_NUMBER,

    /** Of the group the menu is of, or the channel is in. */
    HIDE_GROUP,

    /** Empty from the menu of a group, with the channel from that of a channel. */
    NEW_GROUP, HIDDEN_ITEMS,

    /** Of a channel that stands for several qualities: lists them, for one to have its own line. */
    SEPARATE_VARIANT,

    /** Of a channel given its own line: puts it back in that of its other qualities. */
    REGROUP_VARIANTS,

    /** Of a channel: lists what may read it on this device. */
    CHOOSE_ENGINE,

    /** Of a channel: lists what may be hidden from it, itself first. Offered as soon as one of these is, whatever [OrganizedList.actions] says. */
    HIDE,

    /** Ticks what the menu is of, for more to be ticked and acted on at once. */
    SELECT_MANY,
}

/** Adds the channel to the personal group [group], which does not have it. */
data class AddToGroup(val group: String) : MenuEntry

/** Adds the channel to the playlist with the key [playlist], which may have it already. */
data class AddToPlaylist(val playlist: String) : MenuEntry

/** Gives [channel], a quality of the line the menu is of, a line of its own. */
data class SeparateVariant(val channel: Any) : MenuEntry {
    /** As the channels of the list the menu was made from, which it is one of. */
    @Suppress("UNCHECKED_CAST")
    internal fun <C : Any> channelAs(): C = channel as C
}

/** Asks whether the channel is the one of the other [sources], by their names, or to separate it from them. */
data class AlsoAt(val sources: String) : MenuEntry

/** Has [engine] read the channel the menu is of. */
data class UseEngine(val engine: EngineChoice) : MenuEntry

/** An open menu: of [channel] in [group], or, when [channel] is null, of the whole of [country] when it was opened on it folded, else of the group itself. [isOfPlaylists]: it lists the playlists the channel may go to; [isOfHiding]: what may be hidden from it. */
data class OrganizeMenu<C : Any>(
    val group: ChannelGroup<C>,
    val channel: C?,
    val entries: List<MenuEntry>,
    val selected: MenuEntry,
    val isOfPlaylists: Boolean = false,
    val isOfHiding: Boolean = false,
    val country: Country? = null,
)

/**
 * The open menu; null without one, or once what it was opened on is gone, or the selected entry: OK would do something
 * else than what was chosen. The next key then closes it. The favourite alone gives way to its contrary: it changes a moment after
 * it was asked for, under a menu opened again meanwhile.
 */
fun <C : Any> OrganizeState<C>.menuIn(content: OrganizedList<C>): OrganizeMenu<C>? {
    val menu = mode as? OrganizeMode.Menu ?: return null
    val position = targetIn(content.groups) ?: return null
    val group = content.groups[position.group]
    val country = group.country.takeIf { list.focus == ChannelListFocus.COUNTRIES }
    if (list.focus == ChannelListFocus.COUNTRIES && country == null) return null
    val entries = content.entriesAt(position, list.focus, list.ranking, menu)
    val selected = entries.firstOrNull { it.isStill(menu.selected) } ?: menu.selected.contrary()?.takeIf { it in entries } ?: return null
    return OrganizeMenu(group, list.channel.takeUnless { list.focus.isOnAGroup }, entries, selected, menu.isOfPlaylists, menu.isOfHiding, country)
}

/** Whether this entry is [other] in a menu made again: the sources a channel is of may be told otherwise meanwhile. */
private fun MenuEntry.isStill(other: MenuEntry): Boolean = this == other || (this is AlsoAt && other is AlsoAt)

/** What takes back a favourite added, or removed; null for any other entry. */
private fun MenuEntry.contrary(): MenuEntry? = when (this) {
    MenuAction.ADD_FAVOURITE -> MenuAction.REMOVE_FAVOURITE
    MenuAction.REMOVE_FAVOURITE -> MenuAction.ADD_FAVOURITE
    else -> null
}

/** The menu is then of a group, or of a country folded, and not of the channel selected in it. */
internal val ChannelListFocus.isOnAGroup get() = this == ChannelListFocus.GROUPS || this == ChannelListFocus.COUNTRIES

internal fun OrganizeMenu<*>.neighbour(offset: Int): MenuEntry = entries[(entries.indexOf(selected) + offset).coerceIn(entries.indices)]

internal fun <C : Any> OrganizedList<C>.entriesAt(
    position: ChannelListPosition,
    focus: ChannelListFocus,
    ranking: ChannelRanking,
    menu: OrganizeMode.Menu? = null,
): List<MenuEntry> {
    val group = groups[position.group]
    val channel = position.channel?.let { group.channels[it] }
    val entries = when {
        focus == ChannelListFocus.COUNTRIES -> COUNTRY_ENTRIES
        focus == ChannelListFocus.GROUPS -> group.entries()
        menu?.isOfPlaylists == true -> playlists.map { AddToPlaylist(it.key) } + MenuAction.NEW_PLAYLIST
        menu?.isOfVariants == true -> variantsOf(checkNotNull(channel)).map(::SeparateVariant)
        // They may be offered no more since the menu was opened.
        menu?.isOfEngines == true -> if (MenuAction.CHOOSE_ENGINE in actions) EngineChoice.entries.map(::UseEngine) else emptyList()
        else -> channelEntries(group, checkNotNull(channel), ranking)
    }
    // Without a channel left, there is nothing to tick but the groups of the user, and nothing to do to them together.
    val isEmpty = groups.all { it.channels.isEmpty() }
    val offered = entries.filter { it !is MenuAction || (it in actions && !(it == MenuAction.SELECT_MANY && isEmpty)) }
    return when {
        focus.isOnAGroup -> offered
        menu?.isOfHiding == true -> offered.filter { it in HIDINGS }
        else -> offered.withHidingsAsOne()
    }
}

/** What may be hidden from a channel takes one line, where the first of it would be. */
private fun List<MenuEntry>.withHidingsAsOne(): List<MenuEntry> {
    val first = indexOfFirst { it in HIDINGS }
    return if (first < 0) this else take(first) + MenuAction.HIDE + drop(first).filter { it !in HIDINGS }
}

internal val HIDINGS = setOf(MenuAction.HIDE_CHANNEL, MenuAction.HIDE_GROUP, MenuAction.HIDE_COUNTRY, MenuAction.HIDE_THEME)

/** Those of a group, but for the move: a country goes nowhere by itself, its themes are what is ordered. */
private val COUNTRY_ENTRIES = listOf(MenuAction.HIDE_COUNTRY, MenuAction.NEW_GROUP, MenuAction.NEW_PLAYLIST, MenuAction.SELECT_MANY, MenuAction.HIDDEN_ITEMS)

private fun ChannelGroup<*>.entries(): List<MenuEntry> = if (playlist) PLAYLIST_ENTRIES else buildList {
    // A country or a theme has no name of its own to change.
    if (personal) add(MenuAction.RENAME_GROUP)
    if (!isComposed) {
        add(MenuAction.MOVE)
        add(if (personal) MenuAction.DELETE_GROUP else MenuAction.HIDE_GROUP)
    }
    add(MenuAction.NEW_GROUP)
    add(MenuAction.NEW_PLAYLIST)
    // Nothing is ticked among the favourites, nor the channels watched last.
    if (!isComposed) add(MenuAction.SELECT_MANY)
    add(MenuAction.HIDDEN_ITEMS)
}

private val PLAYLIST_ENTRIES = listOf(MenuAction.RENAME_PLAYLIST, MenuAction.FIRST_NUMBER, MenuAction.MOVE, MenuAction.DELETE_PLAYLIST, MenuAction.NEW_PLAYLIST, MenuAction.HIDDEN_ITEMS)

private fun <C : Any> OrganizedList<C>.channelEntries(
    group: ChannelGroup<C>,
    channel: C,
    ranking: ChannelRanking,
): List<MenuEntry> = buildList {
    val isFavourite = groups.any { it.favourites && channel in it.channels }
    if (group.recent) add(MenuAction.REMOVE_FROM_RECENT)
    // What changes the channel itself is offered where it is in the list.
    if (group.playlist) {
        add(MenuAction.REMOVE_FROM_PLAYLIST)
        add(MenuAction.MOVE)
        if (channel in group.missing) return@buildList
    }
    add(if (isFavourite) MenuAction.REMOVE_FAVOURITE else MenuAction.ADD_FAVOURITE)
    add(MenuAction.ADD_TO_PLAYLIST)
    if (group.playlist) return@buildList
    groups.forEach { if (it.personal && channel !in it.channels) add(AddToGroup(it.key)) }
    if (group.personal) add(MenuAction.REMOVE_FROM_GROUP)
    add(MenuAction.NEW_GROUP)
    add(MenuAction.RENAME)
    add(MenuAction.CHANGE_LOGO)
    // Those watched last are in the order of the time.
    if (!group.recent) add(MenuAction.MOVE)
    if (variantsOf(channel).size > 1) add(MenuAction.SEPARATE_VARIANT)
    if (isAlone(channel)) add(MenuAction.REGROUP_VARIANTS)
    add(MenuAction.HIDE_CHANNEL)
    if (!group.personal && !group.isComposed) add(MenuAction.HIDE_GROUP)
    // The group is the country, or the theme, in the ranking by it. One hidden already still has its channels in the groups of the user.
    val (country, theme) = placeOf(channel)
    if (ranking != ChannelRanking.COUNTRY && Country(country) !in hidden) add(MenuAction.HIDE_COUNTRY)
    if (ranking != ChannelRanking.THEME && Theme(theme) !in hidden) add(MenuAction.HIDE_THEME)
    add(MenuAction.CHOOSE_ENGINE)
    add(MenuAction.SELECT_MANY)
    add(MenuAction.HIDDEN_ITEMS)
    // Known a moment after the menu opens: the last, it moves none of the others under the remote.
    alsoAt(channel)?.let { add(AlsoAt(it)) }
}

/** What the selected entry changes; null for nothing, or for an entry that leads elsewhere. */
internal fun <C : Any> OrganizeMenu<C>.gesture(content: OrganizedList<C>): OrganizeGesture<C>? =
    if (channel == null) groupGesture() else channelGesture(channel, content)

private fun <C : Any> OrganizeMenu<C>.groupGesture(): OrganizeGesture<C>? = when (selected) {
    MenuAction.RENAME_GROUP -> OrganizeGesture.RenameGroup(group.key)
    MenuAction.HIDE_GROUP -> OrganizeGesture.HideGroup(group.key)
    MenuAction.HIDE_COUNTRY -> country?.let { OrganizeGesture.HideCountry(it.code) }
    MenuAction.DELETE_GROUP -> OrganizeGesture.DeleteGroup(group.key)
    MenuAction.NEW_GROUP -> OrganizeGesture.NewGroup(null)
    MenuAction.NEW_PLAYLIST -> PlaylistGesture.Make(null)
    MenuAction.RENAME_PLAYLIST -> PlaylistGesture.Rename(group.key)
    MenuAction.FIRST_NUMBER -> PlaylistGesture.Renumber(group.key)
    MenuAction.DELETE_PLAYLIST -> PlaylistGesture.Delete(group.key)
    else -> null
}

private fun <C : Any> OrganizeMenu<C>.channelGesture(
    channel: C,
    content: OrganizedList<C>,
): OrganizeGesture<C>? = when (val entry = selected) {
    is AddToGroup -> OrganizeGesture.AddToGroup(entry.group, channel)
    is AddToPlaylist -> PlaylistGesture.Add(entry.playlist, channel)
    MenuAction.NEW_PLAYLIST -> PlaylistGesture.Make(channel)
    MenuAction.REMOVE_FROM_PLAYLIST -> PlaylistGesture.Remove(group.key, channel)
    // Of the qualities of this very channel.
    is SeparateVariant -> OrganizeGesture.SetAlone(entry.channelAs(), isAlone = true)
    is AlsoAt -> SameGesture.Ask(channel)
    is UseEngine -> OrganizeGesture.ChooseEngine((listOf(channel) + content.variantsOf(channel)).distinct(), entry.engine)
    MenuAction.REGROUP_VARIANTS -> OrganizeGesture.SetAlone(channel, isAlone = false)
    MenuAction.ADD_FAVOURITE -> OrganizeGesture.AddFavourite(channel)
    MenuAction.REMOVE_FAVOURITE -> OrganizeGesture.RemoveFavourite(channel)
    MenuAction.REMOVE_FROM_RECENT -> OrganizeGesture.RemoveFromRecent(setOf(channel))
    MenuAction.REMOVE_FROM_GROUP -> OrganizeGesture.RemoveFromGroup(group.key, channel)
    MenuAction.NEW_GROUP -> OrganizeGesture.NewGroup(channel)
    MenuAction.RENAME -> OrganizeGesture.RenameChannel(channel)
    MenuAction.CHANGE_LOGO -> OrganizeGesture.ChangeLogo(channel)
    MenuAction.HIDE_CHANNEL -> OrganizeGesture.HideChannel(channel)
    MenuAction.HIDE_GROUP -> OrganizeGesture.HideGroup(group.key)
    MenuAction.HIDE_COUNTRY -> OrganizeGesture.HideCountry(content.placeOf(channel).country)
    MenuAction.HIDE_THEME -> OrganizeGesture.HideTheme(content.placeOf(channel).theme)
    else -> null
}
