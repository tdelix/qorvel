package io.github.zimbrel.qorvel.tv.organize

import io.github.zimbrel.qorvel.core.db.ALL_SOURCES
import io.github.zimbrel.qorvel.core.db.EffectiveListStore
import io.github.zimbrel.qorvel.core.device.RecentRemovals
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelCorrection
import io.github.zimbrel.qorvel.core.overlay.CreatedGroup
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.DetectedGroup
import io.github.zimbrel.qorvel.core.overlay.GroupCorrection
import io.github.zimbrel.qorvel.core.overlay.HlcResult
import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.OrderPosition
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.core.overlay.ProfileOverlay
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.SourceListOverlay
import io.github.zimbrel.qorvel.core.overlay.SourceWrite
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.tv.logo.Logo

/** Null is what a child's profile answers without its PIN. */
fun HlcResult?.unlocked(): GestureEnd = this?.end() ?: GestureEnd.Locked

fun HlcResult.end(): GestureEnd = if (this is HlcResult.Issued) GestureEnd.Done else GestureEnd.WrongTime

/** Writes what takes a gesture back. */
private typealias Back = suspend (PinPass?) -> GestureEnd

private fun back(write: Back): Back = write

/**
 * Writes the gestures of the list as changes of [profile], or of the household for what a channel is, each whole or not at all, one after the other.
 * A channel that stands for several qualities is hidden, taken out of the favourites and of a group, and corrected, with them all.
 * What is taken out of the channels watched last is kept by [recent]: the history, and what it starts the app on, do not change.
 *
 * @param keepsSecrets whether what the vault encrypts can still be read once the app starts again.
 * @param source the one whose list the gestures are made on, null for the list of them all: what is of every source is then said of that one alone.
 */
class GestureWriter(
    private val profile: ProfileOverlay, private val lists: EffectiveListStore, private val recent: RecentRemovals, private val keepsSecrets: Boolean, val source: String? = null,
) {
    private val here: SourceListOverlay? = source?.let(profile::inListOf)
    private val listOf = source ?: ALL_SOURCES

    /** The names of the groups deleted by this, which keep them nowhere else, for a deletion to be taken back. */
    private val deleted = mutableMapOf<PersonalGroup, String>()

    /** What takes back the last gesture on what was ticked, or the last line hidden: what it really changed, read before it was written. */
    private var inverse: Inverse? = null

    private val playlists = PlaylistWriter(profile.playlists, lists)

    val profileId: String get() = profile.profileId

    /** @throws Exception any error of the database. */
    suspend fun write(gesture: OrganizeGesture<Channel>): GestureEnd = if (gesture is Unlocked) write(gesture.gesture, gesture.pass) else write(gesture, pass = null)

    private suspend fun write(gesture: OrganizeGesture<Channel>, pass: PinPass?): GestureEnd = playlists.write(gesture, pass) ?: writeOnTheList(gesture, pass)

    private suspend fun writeOnTheList(gesture: OrganizeGesture<Channel>, pass: PinPass?): GestureEnd = when (gesture) {
        is PlaylistGesture<*> -> error("Of the playlists")
        is OrganizeGesture.NewGroupOf -> error("Without its name")
        is OrganizeGesture.Batch -> batch(gesture)
        is OrganizeGesture.AddFavourite -> addFavourite(gesture.channel)
        is OrganizeGesture.RemoveFavourite -> profile.removeFavourites(line(gesture.channel)).end()
        is OrganizeGesture.AddToGroup -> {
            // The group may be the one the last gesture made: it is not to be taken back under this channel.
            inverse = null
            addToGroup(personal(gesture.group), gesture.channel)
        }
        is OrganizeGesture.RemoveFromGroup -> personal(gesture.group).let { group ->
            if (here == null) profile.removeMembers(group, line(gesture.channel)).end() else here.removeMembers(group, line(gesture.channel)).end()
        }
        is OrganizeGesture.HideChannel -> hide(gesture)
        is OrganizeGesture.SetAlone -> lists.delivered(gesture.channel)?.let { profile.setAlone(it, gesture.isAlone, pass).unlocked() } ?: GestureEnd.Failed
        is OrganizeGesture.HideGroup, is OrganizeGesture.HideCountry, is OrganizeGesture.HideTheme -> {
            val group = gesture.hidden() as DetectedGroup
            if (here == null) profile.hide(group).end() else here.hide(emptyList(), listOf(group)).keptFor(gesture)
        }
        is OrganizeGesture.MoveChannel -> place(checkNotNull(OrderContainer.decode(gesture.group)), gesture.channel, gesture.after, gesture.before)
        is OrganizeGesture.MoveGroup -> {
            val (group, after, before) = listOf(gesture.group, gesture.after, gesture.before).map { key -> key?.let(OrderContainer::decode) }
            if (group is PersonalGroup) {
                if (here != null) here.moveGroups(listOf(group), after as PersonalGroup?, before as PersonalGroup?).end() else profile.moveGroup(group, after as PersonalGroup?, before as PersonalGroup?)?.end() ?: GestureEnd.Failed
            } else {
                place(OrderContainer.Groups, group as ListItem, after as ListItem?, before as ListItem?)
            }
        }
        is OrganizeGesture.DeleteGroup -> personal(gesture.group).let { group ->
            if (here == null) delete(group) else here.deleteGroup(group, lists.positionsOf(profileId, group, profile.members(group))).keptFor(gesture)
        }
        is Given -> when (val asked = gesture.gesture) {
            is OrganizeGesture.NewGroup -> create(checkNotNull(gesture.text), asked.channel)
            is PlaylistGesture<*> -> error("Of the playlists")
            is OrganizeGesture.NewGroupOf -> createWith(checkNotNull(gesture.text), asked)
            is OrganizeGesture.RenameGroup -> when (val group = OrderContainer.decode(asked.group)) {
                is ProviderGroup -> correct(group, pass) { its -> GroupCorrection.Name(gesture.text?.takeIf { it != its.name }) }
                else -> rename(group as PersonalGroup, checkNotNull(gesture.text))
            }
            is OrganizeGesture.RenameChannel -> correct(asked.channel, pass) { its -> GroupCorrection.Name(gesture.text?.takeIf { it != its.name }) }
            is OrganizeGesture.ChangeLogo -> if (gesture.text != null && !keepsSecrets) {
                GestureEnd.NotKept
            } else {
                correct(asked.channel, pass) { its -> ChannelCorrection.Logo(gesture.text?.takeIf { it != Logo.of(its.logoUrl)?.address }) }
            }
        }
        is OrganizeGesture.ChooseEngine -> error("A setting of the device")
        is OrganizeGesture.ChooseGuide -> correct(gesture.channel, pass) { ChannelCorrection.Guide(gesture.guide) }
        is OrganizeGesture.PlaceChannel -> correct(gesture.channel, pass) { gesture.place }
        is OrganizeGesture.PlaceGroup -> correct(gesture.group, pass) { gesture.place }
        is OrganizeGesture.TakeRenamed -> when (val new = gesture.new) {
            is Channel -> lists.delivered(new)
            is ProviderGroup -> lists.delivered(new)
        }?.let { profile.rename(gesture.gone, it, pass).unlocked() } ?: GestureEnd.Failed
        is OrganizeGesture.RefuseRenamed -> profile.refuseRename(gesture.gone, gesture.new, pass).unlocked()
        is SameGesture -> same(gesture, pass)
        is OrganizeGesture.Show -> show(listOf(gesture.item), pass)
        is OrganizeGesture.ShowAll -> show(gesture.items, pass)
        is OrganizeGesture.Undo -> when (val undone = gesture.gesture) {
            is OrganizeGesture.Batch -> takeBack(undone, pass) ?: GestureEnd.Failed
            is OrganizeGesture.DeleteGroup -> if (here != null) takeBack(undone, pass) ?: GestureEnd.Failed else personal(undone.group).let { group -> deleted[group]?.let { profile.renameGroup(group, it).end() } ?: GestureEnd.Failed }
            else -> takeBack(undone, pass) ?: show(listOf(undone.hidden()), pass)
        }
        is Unlocked -> error("Unlocked twice")
        is FromList -> error("Its list is looked at before")
        is OrganizeGesture.Asking -> error("Without its text")
    }

    /** One that hid nothing any more hides nothing now. */
    private suspend fun show(items: Collection<ListItem>, pass: PinPass?): GestureEnd =
        lists.hiddenWith(profileId, items).let { all -> if (here == null) profile.show(all, pass) else here.show(all, pass)?.result }.unlocked()

    /** Null for a group that is gone. */
    private fun SourceWrite?.end(): GestureEnd = this?.result?.end() ?: GestureEnd.Failed

    /** [end], this being what takes [gesture] back once it is written. */
    private fun SourceWrite?.keptFor(gesture: OrganizeGesture.Undoable<Channel>): GestureEnd = end().also { if (it == GestureEnd.Done) inverse = Inverse(gesture, checkNotNull(this).takingBack()) }

    private fun SourceWrite.takingBack(): Back = back { pass -> undo(pass).unlocked() }

    /** What a batch gives. */
    private fun SourceWrite.ended(): Pair<GestureEnd, Back> = result.end() to takingBack()

    /** One that is gone meanwhile stands for nothing. */
    private suspend fun same(gesture: SameGesture<Channel>, pass: PinPass?): GestureEnd = when (gesture) {
        is SameGesture.Ask -> error("Of the screen")
        is SameGesture.Take -> lists.delivered(gesture.channels).let { its -> gesture.channels.mapNotNull(its::get) }.takeIf { it.size == gesture.channels.size }
            ?.let { profile.variants.accept(it, pass).unlocked() } ?: GestureEnd.Failed
        is SameGesture.Refuse -> profile.variants.refuse(gesture.channels, pass).unlocked()
        is SameGesture.Separate -> profile.variants.separate(gesture.variant, gesture.channel, pass).unlocked()
    }

    /** Takes back [gesture] by what was kept of it; null, nothing being written, when another one came since. */
    private suspend fun takeBack(gesture: OrganizeGesture.Undoable<Channel>, pass: PinPass?): GestureEnd? =
        inverse?.takeIf { it.gesture == gesture }?.let { its -> its.write(pass).also { if (it in TAKEN_BACK) inverse = null } }

    /** The qualities a line shows were not hidden: they are those to show again, and no other that was hidden before. */
    private suspend fun hide(gesture: OrganizeGesture.HideChannel<Channel>): GestureEnd {
        val qualities = delivered(gesture.channel) ?: return GestureEnd.Failed
        val end = profile.hide(qualities).end()
        if (end == GestureEnd.Done) inverse = Inverse(gesture, back { pass -> profile.show(qualities.map { it.item }, pass).unlocked() })
        return end
    }

    /** Writes [gesture], each channel with the other qualities of its line, and keeps what takes it back. */
    private suspend fun batch(gesture: OrganizeGesture.Batch<Channel>): GestureEnd {
        inverse = null
        val (end, back) = when (gesture) {
            is OrganizeGesture.HideAll -> hideAll(gesture)
            is OrganizeGesture.AddFavourites -> addFavourites(gesture)
            is OrganizeGesture.RemoveFavourites -> {
                val favourites = profile.favourites()
                val removed = lines(gesture.channels).filter { it in favourites }
                if (removed.isEmpty()) return GestureEnd.Done.also { inverse = Inverse(gesture, back { GestureEnd.Done }) }
                val places = lists.positionsOf(profileId, OrderContainer.Favourites, removed)
                profile.removeFavourites(removed).end() to back { profile.putBackFavourites(removed, places).end() }
            }
            is OrganizeGesture.RemoveFromRecent -> {
                val removed = lines(gesture.channels)
                recent.add(profileId, removed)
                GestureEnd.Done to back { recent.remove(profileId, removed); GestureEnd.Done }
            }
            is OrganizeGesture.AddAllToGroup -> addAllToGroup(gesture)
            is OrganizeGesture.RemoveAllFromGroup -> {
                val group = personal(gesture.group)
                val members = profile.members(group)
                val removed = lines(gesture.channels).filter { it in members }
                if (removed.isEmpty()) return GestureEnd.Done.also { inverse = Inverse(gesture, back { GestureEnd.Done }) }
                val places = lists.positionsOf(profileId, group, removed)
                if (here != null) here.removeMembers(group, removed, places)?.ended() else profile.removeMembers(group, removed).end() to back { profile.putBackMembers(group, removed, places).end() }
            }
            is OrganizeGesture.MoveChannels -> moveChannels(gesture)
            is OrganizeGesture.MoveGroups -> moveGroups(gesture)
            is OrganizeGesture.NewGroupOf -> error("Without its name")
            is PlaylistGesture<*> -> error("Of the playlists")
        } ?: return GestureEnd.Failed
        if (end is GestureEnd.Done) inverse = Inverse(gesture, back)
        return end
    }

    private suspend fun hideAll(gesture: OrganizeGesture.HideAll<Channel>): Pair<GestureEnd, Back>? {
        val channels = deliveredLines(gesture.channels) ?: return null
        val groups = gesture.groups.map { OrderContainer.decode(it) }
        val delivered = groups.filterIsInstance<ProviderGroup>().map { lists.delivered(it) ?: return null }
        val detected = groups.filterIsInstance<DetectedGroup>()
        if (channels.isEmpty() && delivered.isEmpty() && detected.isEmpty()) return null
        if (here != null) return here.hide(channels + delivered, detected)?.ended()
        val before = profile.hidden()
        val hidden = (channels.map { it.item } + delivered.map { it.item } + detected).filter { it !in before }
        return profile.hide(channels + delivered, detected).end() to back { pass -> if (hidden.isEmpty()) GestureEnd.Done else profile.show(hidden, pass).unlocked() }
    }

    /** Those of [channels] that are not there yet, what to write for them to come last, and what gives back the positions there were. */
    private class Added(val channels: List<Delivered<Channel>>, val places: Map<ListItem, String?>, val former: Map<ListItem, String?>) {
        val items get() = channels.map { it.item }
    }

    /**
     * [channels] last in [container], one after the other, [present] being those there. Without a position, one would come before those that were
     * given one, or take back the one it had there before; so would its line, led by another of its qualities. Null when one is gone.
     */
    private suspend fun last(container: OrderContainer, channels: Collection<Channel>, present: Set<Channel>): Added? {
        val added = absent(channels, present) ?: return null
        if (added.isEmpty()) return Added(added, emptyMap(), emptyMap())
        val items = added.map { it.item }
        val given = profile.positions(container)
        val places = lists.placesAtTheEnd(profileId, container, items) + clearedOf(items, given)
        return Added(added, places, places.keys.associateWith { given[it]?.key })
    }

    /** What takes back the positions [given] to the other qualities of the lines among [items]: a device that has one of them lead a line would leave it there. */
    private suspend fun clearedOf(items: Collection<ListItem>, given: Map<ListItem, OrderPosition>): Map<ListItem, String?> =
        (lines(items.filterIsInstance<Channel>()) - items.toSet()).filter { it in given }.associateWith { null }

    /** What to write for [items] to come between [after] and [before] in [container]; null next to one that is gone meanwhile, where there is no place to take. */
    private suspend fun moved(container: OrderContainer, items: List<ListItem>, after: ListItem?, before: ListItem?): Map<ListItem, String?>? =
        lists.placesBetween(profileId, container, items, after, before, listOf)?.let { places -> places + clearedOf(places.keys, profile.positions(container)) }

    private suspend fun addFavourite(channel: Channel): GestureEnd {
        val added = last(OrderContainer.Favourites, listOf(channel), profile.favourites()) ?: return GestureEnd.Failed
        return if (added.channels.isEmpty()) GestureEnd.Done else profile.addFavourites(added.channels, added.places).end()
    }

    /** In the order they were asked for. */
    private suspend fun addFavourites(gesture: OrganizeGesture.AddFavourites<Channel>): Pair<GestureEnd, Back>? {
        val added = last(OrderContainer.Favourites, gesture.channels, profile.favourites()) ?: return null
        if (added.channels.isEmpty()) return GestureEnd.Done to back { GestureEnd.Done }
        return profile.addFavourites(added.channels, added.places).end() to back { profile.removeFavourites(added.items, added.former).end() }
    }

    private suspend fun addToGroup(group: PersonalGroup, channel: Channel): GestureEnd {
        if (group !in profile.groups()) return GestureEnd.Failed
        val added = last(group, listOf(channel), profile.members(group)) ?: return GestureEnd.Failed
        return if (added.channels.isEmpty()) GestureEnd.Done else profile.addMembers(group, added.channels, added.places).end()
    }

    /** In the order they are delivered. */
    private suspend fun addAllToGroup(gesture: OrganizeGesture.AddAllToGroup<Channel>): Pair<GestureEnd, Back>? {
        val group = personal(gesture.group)
        if (group !in profile.groups()) return null
        val channels = lists.asDelivered(gesture.channels).takeIf { it.size == gesture.channels.size } ?: return null
        val added = last(group, channels, profile.members(group)) ?: return null
        if (added.channels.isEmpty()) return GestureEnd.Done to back { GestureEnd.Done }
        return profile.addMembers(group, added.channels, added.places).end() to back { profile.removeMembers(group, added.items, added.former).end() }
    }

    /** Without one of its channels, gone meanwhile, the group would not be the one asked for. */
    private suspend fun createWith(name: String, asked: OrganizeGesture.NewGroupOf<Channel>): GestureEnd {
        inverse = null
        val members = absent(asked.channels, emptySet()) ?: return GestureEnd.Failed
        val made = createGroup(name, members)
        if (made.result !is HlcResult.Issued) return GestureEnd.WrongTime
        inverse = Inverse(asked, back { undo(made) })
        return GestureEnd.GroupMade(made.group.encode())
    }

    private suspend fun createGroup(name: String, members: Collection<Delivered<Channel>>): CreatedGroup =
        if (here == null) profile.createGroup(name, position = null, members) else here.createGroup(name, members)

    /** One renamed meanwhile, from another device, is no longer to be taken back. */
    private suspend fun undo(made: CreatedGroup): GestureEnd {
        val undone = profile.undoGroup(made) ?: return GestureEnd.GroupRenamed
        val end = undone.result?.end() ?: GestureEnd.Done
        return if (end == GestureEnd.Done && undone.isKept) GestureEnd.GroupKept else end
    }

    private suspend fun moveChannels(gesture: OrganizeGesture.MoveChannels<Channel>): Pair<GestureEnd, Back>? {
        val container = checkNotNull(OrderContainer.decode(gesture.group))
        val places = moved(container, gesture.channels, gesture.after, gesture.before) ?: return null
        val given = profile.positions(container)
        val former = places.keys.associateWith { given[it]?.key }
        return profile.place(container, places).end() to back { profile.place(container, former).end() }
    }

    private suspend fun moveGroups(gesture: OrganizeGesture.MoveGroups): Pair<GestureEnd, Back>? {
        val (after, before) = listOf(gesture.after, gesture.before).map { key -> key?.let(OrderContainer::decode) }
        val groups = gesture.groups.map { checkNotNull(OrderContainer.decode(it)) }
        if (here != null) {
            return if (groups.first() is PersonalGroup) {
                here.moveGroups(groups.map { it as PersonalGroup }, after as PersonalGroup?, before as PersonalGroup?)?.ended()
            } else {
                lists.placesBetween(profileId, OrderContainer.Groups, groups.map { it as ListItem }, after as ListItem?, before as ListItem?, listOf)?.let { here.place(it) }?.ended()
            }
        }
        if (groups.first() is PersonalGroup) {
            val places = profile.groupPlaces(groups.map { it as PersonalGroup }, after as PersonalGroup?, before as PersonalGroup?) ?: return null
            val given = profile.groups()
            val former = places.keys.mapNotNull { group -> given[group]?.position?.key?.let { group to it } }.toMap()
            return profile.placeGroups(places).end() to back { profile.placeGroups(former).end() }
        }
        val places = lists.placesBetween(profileId, OrderContainer.Groups, groups.map { it as ListItem }, after as ListItem?, before as ListItem?) ?: return null
        val given = profile.positions(OrderContainer.Groups)
        val former = places.keys.associateWith { given[it]?.key }
        return profile.place(OrderContainer.Groups, places).end() to back { profile.place(OrderContainer.Groups, former).end() }
    }

    /** [channels] and the other qualities of their lines, each once, read at once. */
    private suspend fun lines(channels: Collection<Channel>): List<Channel> {
        val lines = lists.variantsOf(profileId, channels)
        return channels.flatMapTo(LinkedHashSet()) { lines[it] ?: listOf(it) }.toList()
    }

    /** Those of their [lines] their providers still deliver; null when one of [channels] itself is gone. */
    private suspend fun deliveredLines(channels: Collection<Channel>): List<Delivered<Channel>>? {
        val all = lines(channels)
        val delivered = lists.delivered(all)
        if (channels.any { it !in delivered }) return null
        return all.mapNotNull(delivered::get)
    }

    /**
     * Those of [channels] whose line has no quality in [present], as the list shows them: a line enters a set by the channel that leads it, as a
     * gesture on it alone does. Null when one of them is gone.
     */
    private suspend fun absent(channels: Collection<Channel>, present: Set<Channel>): List<Delivered<Channel>>? {
        val lines = if (present.isEmpty()) emptyMap() else lists.variantsOf(profileId, channels)
        val delivered = lists.delivered(channels)
        if (channels.any { it !in delivered }) return null
        return channels.filter { channel -> (lines[channel] ?: listOf(channel)).none { it in present } }.map(delivered::getValue)
    }

    /** What takes [gesture] back, with the PIN of a child's profile when it shows something again. */
    private class Inverse(val gesture: OrganizeGesture.Undoable<Channel>, val write: Back)

    /** What the provider gives, typed again, is no correction: it changes with the provider. Read from the channel of the line, written on each quality. */
    private suspend fun correct(channel: Channel, pass: PinPass?, correction: (Delivered<Channel>) -> ChannelCorrection): GestureEnd {
        val qualities = delivered(channel) ?: return GestureEnd.Failed
        return profile.correctChannels(qualities, correction(qualities.first()), pass = pass).unlocked()
    }

    /** [channel] and the other qualities of its line. */
    private suspend fun line(channel: Channel): List<Channel> = lines(listOf(channel))

    /** Those of [line] its provider still delivers, [channel] first; null when it no longer does. */
    private suspend fun delivered(channel: Channel): List<Delivered<Channel>>? =
        deliveredLines(listOf(channel))?.sortedByDescending { it.item == channel }

    /** One that its provider no longer delivers has no channel left to change. */
    private suspend fun correct(group: ProviderGroup, pass: PinPass?, correction: (Delivered<ProviderGroup>) -> GroupCorrection): GestureEnd =
        lists.delivered(group)?.let { profile.correctGroup(it, correction(it), pass = pass).unlocked() } ?: GestureEnd.Failed

    /** Without its channel, gone meanwhile, the group would not be the one asked for. */
    private suspend fun create(name: String, channel: Channel?): GestureEnd {
        val members = channel?.let { listOf(lists.delivered(it) ?: return GestureEnd.Failed) }.orEmpty()
        val made = createGroup(name, members)
        return if (made.result is HlcResult.Issued) GestureEnd.GroupMade(made.group.encode()) else GestureEnd.WrongTime
    }

    /** One deleted meanwhile, from another device, stays so: a name would bring it back. */
    private suspend fun rename(group: PersonalGroup, name: String): GestureEnd =
        if (here != null) here.renameGroup(group, name).end() else if (group in profile.groups()) profile.renameGroup(group, name).end() else GestureEnd.Failed

    private suspend fun delete(group: PersonalGroup): GestureEnd {
        deleted[group] = profile.groups()[group]?.name ?: return GestureEnd.Failed
        return profile.deleteGroup(group).end()
    }

    private suspend fun place(container: OrderContainer, item: ListItem, after: ListItem?, before: ListItem?): GestureEnd =
        if (here != null && container == OrderContainer.Groups) lists.placesBetween(profileId, container, item, after, before, listOf)?.let { here.place(it) }.end() else moved(container, listOf(item), after, before)?.let { profile.place(container, it).end() } ?: GestureEnd.Failed

    private fun personal(key: String) = OrderContainer.decode(key) as PersonalGroup

    companion object {
        /** The ends after which there is nothing more to take back. */
        private val TAKEN_BACK = setOf(GestureEnd.Done, GestureEnd.GroupKept, GestureEnd.GroupRenamed)
    }
}

/** Writes the gestures one after the other, each in the list it was asked for over. It keeps the last writer alone, which can take back what it wrote. */
class GestureWriters(private val isListPerSource: Boolean) {
    private var last: GestureWriter? = null

    /**
     * Writes [gesture] for the profile [profileId], which is shown the list of [shown] by then, null without one. Nothing is written of what was asked for over another list, nor for every source
     * once none is shown; what is taken back is so where it was done.
     */
    suspend fun write(gesture: OrganizeGesture<Channel>, profileId: String, shown: String?, make: suspend () -> GestureWriter): GestureEnd {
        val from = (gesture as? FromList)?.sourceId
        val isUndo = gesture.asked is OrganizeGesture.Undo
        val isOverTheOneShown = !isListPerSource || (shown != null && from == shown)
        if (!isUndo && !isOverTheOneShown) return GestureEnd.Failed
        val its = last?.takeIf { it.profileId == profileId && it.source == if (isUndo) from ?: it.source else shown } ?: if (isOverTheOneShown) make() else return GestureEnd.Failed
        last = its
        return its.write(if (gesture is FromList) gesture.gesture else gesture)
    }
}
