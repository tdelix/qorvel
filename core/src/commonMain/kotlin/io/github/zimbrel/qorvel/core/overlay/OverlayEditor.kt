package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.classify.AdultDetector
import io.github.zimbrel.qorvel.core.classify.AdultDictionary
import io.github.zimbrel.qorvel.core.classify.ClassifyDictionaries
import io.github.zimbrel.qorvel.core.db.TitleNames
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.newRecordId
import io.github.zimbrel.qorvel.core.db.proposedFor
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.model.GroupMode
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.secret.SecretVault
import io.github.zimbrel.qorvel.core.settings.SettingTarget
import io.github.zimbrel.qorvel.core.settings.isOwn
import io.github.zimbrel.qorvel.core.settings.layoutHere
import io.github.zimbrel.qorvel.core.settings.ownValue
import io.github.zimbrel.qorvel.core.settings.replaceOwn
import io.github.zimbrel.qorvel.core.settings.settingTarget
import io.github.zimbrel.qorvel.core.sync.Outbox
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/**
 * The gestures of the user over the lists of the providers: corrections, common to the [household], and
 * organisation, of one [profile] each. A gesture is whole: one clock value and one transaction, whatever it changes. Unless
 * the clock [issued][HlcResult.Issued] that value, nothing was written and the caller is to say so. [clock] is the one of
 * [OverlayStore].
 *
 * A gesture about a source deleted meanwhile does nothing.
 */
class OverlayEditor(
    private val database: QorvelDatabase,
    vault: SecretVault,
    private val clock: HybridLogicalClock,
    private val ioContext: CoroutineContext,
    private val newId: () -> String = ::newRecordId,
    adultWords: () -> AdultDictionary = { ClassifyDictionaries.bundled.adult },
) {
    private val adults by lazy { AdultDetector(adultWords()) }
    private val rows = OverlayRows(database)
    private val secrets = OverlaySecrets(database, vault, ioContext)

    val household: HouseholdOverlay = HouseholdOverlay(this)

    fun profile(id: String): ProfileOverlay = ProfileOverlay(id, this, newId)

    /**
     * @param alongside runs first in the transaction of the gesture, given the time of its clock value; nothing is written if it throws.
     * @throws IllegalStateException if the last clock value cannot be read; any error of the database.
     */
    internal suspend fun gesture(alongside: (atMillis: Long) -> Unit = {}, block: Gesture.() -> Unit): HlcResult = clock.now().alsoIssued { hlc ->
        val gesture = Gesture(hlc).apply(block)
        // The clock is not to issue again what a tag took after its value.
        gesture.additions.maxOfOrNull { it.tag }?.takeIf { it > hlc }?.let { clock.receive(it) }
        // Encrypting cannot be done in a transaction.
        val writes = secrets.seal(gesture.writes)
        withContext(ioContext) {
            database.transaction {
                alongside(hlc.physicalMillis)
                rows.keepFields(writes, isOwn = true)
                rows.keepEntries(gesture.additions, isOwn = true)
                gesture.removals.forEach { (recordId, elements) -> rows.remove(recordId, elements, hlc.physicalMillis) }
            }
        }
    }

    /**
     * A [gesture] that [block] makes of what [read] finds, which is still so in the transaction that writes it: read again otherwise.
     *
     * @throws IllegalStateException, nothing being written, when it never stays so.
     */
    internal suspend fun <T> gestureOver(read: QorvelDatabase.() -> T, block: Gesture.(T) -> Unit): HlcResult {
        suspend fun once(): HlcResult {
            val found = reading(read)
            return gesture(alongside = { if (database.read() != found) throw MovedMeanwhile() }) { block(found) }
        }
        repeat(MOST_TRIES - 1) {
            try {
                return once()
            } catch (_: MovedMeanwhile) {
                // Written between the reading and the gesture.
            }
        }
        return once()
    }

    /**
     * Gives [new] all that the household and every profile gave [gone], which its provider renamed, with what they watched of it.
     *
     * @throws IllegalStateException, nothing being written, when that is not proposed any more: the one is back, or the other is gone.
     */
    internal suspend fun rename(gone: ProviderItem, new: Delivered<*>): HlcResult = readAgain { renameOnce(gone, new) }

    private suspend fun <T> readAgain(gesture: suspend () -> T): T {
        repeat(MOST_TRIES - 1) {
            try {
                return gesture()
            } catch (_: MovedMeanwhile) {
                // Written between the reading and the gesture: read again, rather than lose it.
            }
        }
        return gesture()
    }

    private suspend fun renameOnce(gone: ProviderItem, new: Delivered<*>): HlcResult {
        val item = new.item
        val read = { database.fieldsToMove(gone, item) to database.setsOf(gone) }
        // The writes are made, and their secrets sealed, out of a transaction: what they move is checked again in that of the gesture.
        val (fields, sets) = withContext(ioContext) { database.transactionWithResult { read() } }
        return gesture(alongside = { atMillis ->
            check(database.proposedFor(gone) == item) { "No longer proposed" }
            if (read() != fields to sets) throw MovedMeanwhile()
            database.renameProposalQueries.deleteOne(gone.sourceId, gone.encode())
            if (gone is Channel) moveHistory(gone, item.key, atMillis)
        }) {
            describe(listOf(new))
            fields.forEach {
                write(it.from, mapOf(it.field to OverlayValue.Cleared))
                write(it.to, mapOf(it.newField to it.value))
            }
            sets.forEach {
                add(it, listOf(item))
                remove(it, listOf(gone))
            }
        }
    }

    /** See [ProfileOverlay.undoGroup]. */
    internal suspend fun undoGroup(record: OverlayRecord.PersonalGroupMeta, made: CreatedGroup): UndoneGroup? = readAgain { undoGroupOnce(record, made) }

    private suspend fun undoGroupOnce(record: OverlayRecord.PersonalGroupMeta, made: CreatedGroup): UndoneGroup? {
        val id = record.encode()
        val read = {
            val names = database.overlayFieldQueries.selectByRecord(id).executeAsList().map { it.toField() }.filter { it.field == NAME || SourceField.of(record, it.field)?.name == NAME }
            names to database.overlaySetQueries.selectAdditions(id).executeAsList().groupBy({ it.element }, { it.tag }).mapValues { (_, tags) -> tags.toSet() }
        }
        val before = withContext(ioContext) { database.transactionWithResult { read() } }
        val (names, standing) = before
        val name = names.firstOrNull { it.field == NAME }
        if (name == null || name.value is OverlayValue.Cleared) return UndoneGroup(result = null, isKept = false)
        // In the list of one source as well: it has none of its own as it is made.
        if (name.hlc != (made.result as? HlcResult.Issued)?.hlc || names.any { it.field != NAME && it.value != OverlayValue.Cleared }) return null
        // Taken out then put back, or added twice, a channel is of who added it last.
        val (ours, others) = standing.entries.partition { (_, tags) -> made.tags.containsAll(tags) }
        val isKept = others.isNotEmpty()
        if (isKept && ours.isEmpty()) return UndoneGroup(result = null, isKept = true)
        val result = gesture(alongside = { if (read() != before) throw MovedMeanwhile() }) {
            if (isKept) remove(record, ours.mapNotNull { ListItem.decode(it.key) }) else write(record, mapOf(NAME to OverlayValue.Cleared))
        }
        return UndoneGroup(result, isKept)
    }

    /** Gives [gone]'s place in what the profiles watched to the channel [newKey] of its source, at [atMillis]. In a transaction. */
    internal fun moveHistory(gone: Channel, newKey: String, atMillis: Long) = database.historyQueries.run {
        val records = selectProfilesOf(gone.sourceId, gone.key).executeAsList()
            .flatMap { listOf(SharedRecord.History(it, gone), SharedRecord.History(it, Channel(gone.sourceId, newKey))) }
        Outbox(database).noting(*records.toTypedArray(), atMillis = atMillis) {
            addWatchedOf(old_key = gone.key, source_id = gone.sourceId, new_key = newKey)
            moveToChannel(new_key = newKey, source_id = gone.sourceId, old_key = gone.key)
            deleteByChannel(gone.sourceId, gone.key)
        }
    }

    /** Keeps that [gone] did not become [new], for good: it is not proposed again, on any device. */
    internal suspend fun refuse(gone: ProviderItem, new: ProviderItem): HlcResult =
        gesture(alongside = { if (database.proposedFor(gone) == new) database.renameProposalQueries.deleteOne(gone.sourceId, gone.encode()) }) {
            write(metaOf(gone), mapOf(refusalOf(new) to OverlayValue.Integer(1)))
        }

    /** What [write] gives, null and nothing written for the profile of a child without [pass], that of its PIN. */
    internal suspend fun unlocked(profileId: String, pass: PinPass?, write: suspend () -> HlcResult): HlcResult? =
        if (pass?.profileId != profileId && isChild(profileId)) null else write()

    /** Whether [title], that is called [name], is for adults. */
    internal suspend fun isAdult(title: Title, name: String): Boolean = reading { TitleNames(this, adults).isAdult(title, name) }

    /** What [read] finds, in one transaction. */
    internal suspend fun <T> reading(read: QorvelDatabase.() -> T): T = withContext(ioContext) { database.transactionWithResult { database.read() } }

    internal suspend fun isChild(profileId: String): Boolean = withContext(ioContext) { database.profileQueries.selectIsChild(profileId).executeAsOneOrNull() == true }

    /** Gives [target] the value [value]: on every device, or on this one alone where it keeps its own. */
    internal suspend fun set(target: SettingTarget, value: OverlayValue): HlcResult = clock.now().alsoIssued { hlc ->
        val writes = secrets.seal(listOf(OverlayField(target.record.encode(), target.field, value, hlc)))
        withContext(ioContext) {
            database.transaction {
                // Asked here: the user, or another device, may have just changed it.
                if (database.isOwn(target)) database.replaceOwn(target, value, hlc.physicalMillis) else rows.keepFields(writes, isOwn = true)
            }
        }
    }

    /**
     * Gives [field] of the layout the value [code] in the list of source [sourceId], or in every one on a device that keeps its own: nothing is then written that another one would hear
     * of.
     */
    internal suspend fun choose(profileId: String, sourceId: String, field: String, code: String): SourceWrite {
        val target = settingTarget(field, profileId)
        var undo = emptyList<RecordChange>()
        var former: OverlayValue? = null
        val result = clock.now().alsoIssued { hlc ->
            withContext(ioContext) {
                database.transaction {
                    former = database.ownValue(target)
                    if (former != null) {
                        database.replaceOwn(target, OverlayValue.Text(code), hlc.physicalMillis)
                    } else if (database.sourceQueries.selectById(sourceId).executeAsOneOrNull() != null) {
                        val gesture = SourceGestures(profileId, database.partsOf(profileId, sourceId), isChild = false).choose(field, OverlayValue.Text(code), database.fieldsOf(OverlayRecord.Layout(profileId)))
                        rows.keepFields(Gesture(hlc).apply { write(gesture.changes) }.writes, isOwn = true)
                        undo = gesture.undo
                    }
                }
            }
        }
        if (result !is HlcResult.Issued) return SourceWrite(result) { result }
        former?.let { own -> return SourceWrite(result, isOfTheDevice = true) { putBackOwn(target, own) } }
        val shared = undo
        return SourceWrite(result) { gesture { write(shared) } }
    }

    /** Nothing is written when the device follows the others since: they were told nothing. */
    private suspend fun putBackOwn(target: SettingTarget, value: OverlayValue): HlcResult = clock.now().alsoIssued { hlc ->
        withContext(ioContext) { database.transaction { if (database.isOwn(target)) database.replaceOwn(target, value, hlc.physicalMillis) } }
    }

    internal suspend fun layoutOf(profileId: String): ListLayout = withContext(ioContext) { ListLayout.of(database.layoutHere(profileId)) }

    internal suspend fun layoutOf(profileId: String, sourceId: String): ListLayout =
        reading { ListLayout.of(layoutHere(profileId, partsOf(profileId, sourceId))) }

    internal suspend fun fields(record: OverlayRecord): Map<String, OverlayField> = withContext(ioContext) {
        secrets.open(database.overlayFieldQueries.selectByRecord(record.encode()).executeAsList().associate { it.field_ to it.toField() })
    }

    internal suspend fun items(record: OverlayRecord): Set<ListItem> = withContext(ioContext) {
        database.overlaySetQueries.selectElements(record.encode()).executeAsList().mapNotNull(ListItem::decode).toSet()
    }

    /** The fields of each personal group of profile [profileId], the deleted ones included. */
    internal suspend fun personalGroups(profileId: String): Map<PersonalGroup, Map<String, OverlayField>> = withContext(ioContext) {
        buildMap {
            database.fieldsByRecord(OverlayRecord.groupsPrefix(profileId)).forEach { (record, fields) ->
                if (record is OverlayRecord.PersonalGroupMeta) put(record.group, fields)
            }
        }
    }

    internal suspend fun playlists(profileId: String): Map<String, PlaylistContent> =
        withContext(ioContext) { database.transactionWithResult { database.playlistsOf(profileId) } }

    /** Null for a list that is not there. */
    internal suspend fun playlistMembers(record: SharedRecord.Playlist): List<Channel>? = withContext(ioContext) {
        database.transactionWithResult { database.playlistsOf(record.profileId)[record.id]?.let { database.membersOf(record, it) } }
    }

    internal suspend fun titlePlaylists(profileId: String): List<TitlePlaylist> =
        withContext(ioContext) { database.transactionWithResult { database.titlePlaylistsOf(profileId) } }

    /** What one gesture changes, at its [hlc]: gathered, then written at once. */
    internal class Gesture(private val hlc: Hlc) {
        val writes = mutableListOf<OverlayField>()
        val additions = mutableListOf<OverlaySetEntry>()

        /** The elements each set loses, by record. */
        val removals = mutableListOf<Pair<String, List<String>>>()
        private val ranks = mutableMapOf<String, Int>()

        fun write(record: OverlayRecord, values: Map<String, OverlayValue>) {
            values.mapTo(writes) { (field, value) -> OverlayField(record.encode(), field, value, hlc) }
        }

        /** Keeps what the provider calls the items of a set: their record is the only one to tell, once they are gone. */
        fun describe(items: Collection<Delivered<*>>) = items.forEach { delivered ->
            val (record, values) = delivered.summary()
            write(record, values)
        }

        fun write(changes: List<RecordChange>) = changes.forEach { change ->
            when (change) {
                is RecordChange.Field -> writes += OverlayField(change.recordId, change.field, change.value, hlc)
                is RecordChange.Element -> if (change.isIn) add(change.recordId, change.element, ListItem.decode(change.element)) else removals += change.recordId to listOf(change.element)
            }
        }

        /** Of two sources that become one, the same channel is two additions: each source has a tag of its own, for one to be taken out without the other. */
        fun add(record: OverlayRecord, items: Collection<ListItem>) = record.encode().let { recordId -> items.forEach { add(recordId, it.encode(), it) } }

        /** What is hidden in the list of one source, or shown there in spite of all, is so at the very clock value of what hides it in the others. */
        private fun add(recordId: String, element: String, item: ListItem?) {
            val source = if (item is InSource) null else sourcesOf(recordId, element).firstOrNull()
            val rank = source?.let { ranks.getOrPut(it) { ranks.size } } ?: 0
            additions += OverlaySetEntry(recordId, element, hlc.copy(counter = hlc.counter + rank), removedAtMillis = null)
        }

        fun remove(record: OverlayRecord, items: Collection<ListItem>) {
            removals += record.encode() to items.map { it.encode() }
        }
    }
}

/** The corrections of the lists, the same for every profile; a [ProfileOverlay] alone writes them, as not every profile may. */
class HouseholdOverlay internal constructor(private val editor: OverlayEditor) {
    internal suspend fun correctChannel(channel: Delivered<Channel>, vararg corrections: ChannelCorrection): HlcResult = correct(channel, corrections)

    internal suspend fun correctGroup(group: Delivered<ProviderGroup>, vararg corrections: GroupCorrection): HlcResult = correct(group, corrections)

    /** The same corrections of each of [channels], in one gesture: the qualities of one line. */
    internal suspend fun correctChannels(channels: Collection<Delivered<Channel>>, corrections: Array<out ChannelCorrection>): HlcResult {
        require(corrections.isNotEmpty() && channels.isNotEmpty()) { "Nothing to correct" }
        return editor.gesture {
            channels.forEach { channel ->
                val (record, summary) = channel.summary()
                write(record, corrections.fold(summary) { values, correction -> values + correction.fields() })
            }
        }
    }

    /** Gives [channel] a line of its own, out of that of its other qualities, or puts it back there. */
    internal suspend fun setAlone(channel: Delivered<Channel>, isAlone: Boolean): HlcResult {
        val (record, summary) = channel.summary()
        return editor.gesture { write(record, summary + (VARIANT_ALONE to if (isAlone) OverlayValue.Integer(1) else OverlayValue.Cleared)) }
    }

    suspend fun channel(channel: Channel): ChannelCorrections = ChannelCorrections.of(editor.fields(OverlayRecord.ChannelMeta(channel)))

    suspend fun group(group: ProviderGroup): GroupCorrections = GroupCorrections.of(editor.fields(OverlayRecord.GroupMeta(group)))

    private suspend fun correct(delivered: Delivered<*>, corrections: Array<out ChannelCorrection>): HlcResult {
        require(corrections.isNotEmpty()) { "Nothing to correct" }
        val (record, summary) = delivered.summary()
        return editor.gesture { write(record, corrections.fold(summary) { values, correction -> values + correction.fields() }) }
    }
}

/**
 * A group made by [ProfileOverlay.createGroup]; there is none unless [result] is [HlcResult.Issued].
 *
 * @property tags those of the channels it was made with, which tell them from what is added later.
 */
data class CreatedGroup(val group: PersonalGroup, val result: HlcResult, internal val tags: Set<String> = emptySet())

/**
 * What became of a group whose making was taken back.
 *
 * @property result null when there was nothing left to write.
 * @property isKept whether the group stays, with the channels added since.
 */
data class UndoneGroup(val result: HlcResult?, val isKept: Boolean)

/** How profile [profileId] organises the lists. Nothing here reads or changes another profile, the corrections aside, which all share. */
class ProfileOverlay internal constructor(
    val profileId: String,
    private val editor: OverlayEditor,
    private val newId: () -> String,
) {
    private val hidden = OverlayRecord.Hidden(profileId)
    private val hiddenCategories = OverlayRecord.HiddenCategories(profileId)
    private val favourites = OverlayRecord.Favourites(profileId)

    /** The lists the profile makes of channels of any source. */
    val playlists: ProfilePlaylists = ProfilePlaylists(profileId, editor, newId)

    /** The movies and the series the profile put in its favourites and in lists of its own. */
    val titles: ProfileTitles = ProfileTitles(profileId, editor, newId)

    /** As this device has it, with the values it keeps for itself. */
    suspend fun layout(): ListLayout = editor.layoutOf(profileId)

    /** The same profile, for its list of source [sourceId] alone: what it hides, places and names there. */
    fun inListOf(sourceId: String): SourceListOverlay = SourceListOverlay(profileId, sourceId, editor)

    /** The channels of several sources that stand for one another, common to the household. */
    val variants: ChannelVariants = ChannelVariants(profileId, editor, newId)

    suspend fun setRanking(ranking: ChannelRanking): HlcResult =
        editor.set(settingTarget(RANKING, profileId), OverlayValue.Text(ranking.code))

    suspend fun setGroupMode(mode: GroupMode): HlcResult =
        editor.set(settingTarget(GROUP_MODE, profileId), OverlayValue.Text(mode.code))

    /** Whether the qualities of a channel show as one line. */
    suspend fun setVariantsGrouped(isGrouped: Boolean): HlcResult =
        editor.set(settingTarget(GROUP_VARIANTS, profileId), OverlayValue.Integer(if (isGrouped) 1 else 0))

    /** Whether the lists show the names without their country prefix nor their quality marks; that changes no list, only what it shows. */
    suspend fun setNamesSimplified(isSimplified: Boolean): HlcResult =
        editor.set(settingTarget(SIMPLE_NAMES, profileId), OverlayValue.Integer(if (isSimplified) 1 else 0))

    /** Whether the screens show the numbers of the channels; that changes no list, and a number typed finds its channel either way. */
    suspend fun setNumbersShown(isShown: Boolean): HlcResult =
        editor.set(settingTarget(SHOW_NUMBERS, profileId), OverlayValue.Integer(if (isShown) 1 else 0))

    suspend fun hidden(): Set<ListItem> = editor.items(hidden)

    suspend fun hide(item: Delivered<*>): HlcResult = add(hidden, listOf(item))

    suspend fun hide(group: DetectedGroup): HlcResult = editor.gesture { add(hidden, listOf(group)) }

    /** Hides them all at once: the qualities of one line. */
    suspend fun hide(items: Collection<Delivered<*>>): HlcResult = add(hidden, items)

    /** Hides them all in one gesture: [items] as their providers deliver them, and [groups] QorveL made. */
    suspend fun hide(items: Collection<Delivered<*>>, groups: Collection<DetectedGroup>): HlcResult {
        require(items.isNotEmpty() || groups.isNotEmpty()) { "Nothing to hide" }
        return editor.gesture {
            add(hidden, items.map { it.item } + groups)
            describe(items)
        }
    }

    /** Hides all of [categories] of the movies or of the series in one gesture, each with the name its provider gives it. */
    suspend fun hide(categories: Map<TitleCategory, String>): HlcResult {
        require(categories.isNotEmpty()) { "Nothing to hide" }
        return editor.gesture {
            add(hiddenCategories, categories.keys)
            categories.forEach { (category, name) -> write(OverlayRecord.CategoryMeta(category), mapOf(DELIVERED_NAME to OverlayValue.Text(name))) }
        }
    }

    /** [show] for them all at once. */
    suspend fun show(items: Collection<ListItem>, pass: PinPass? = null): HlcResult? = unlocked(pass) {
        val (categories, others) = items.partition { it is TitleCategory }
        editor.gesture {
            if (categories.isNotEmpty()) remove(hiddenCategories, categories)
            if (others.isNotEmpty()) remove(hidden, others)
        }
    }

    /**
     * Shows [item] again, or takes its hiding back. Null, and nothing is written, for a child's profile without [pass], that of its PIN:
     * hiding is free, showing again is not.
     */
    suspend fun show(item: ListItem, pass: PinPass? = null): HlcResult? = show(listOf(item), pass)

    private suspend fun unlocked(pass: PinPass?, write: suspend () -> HlcResult): HlcResult? = editor.unlocked(profileId, pass, write)

    /** Corrects [channel] for the whole household. Null, and nothing is written, for a child's profile without [pass], as in [show]: the lists of the others would change. */
    suspend fun correctChannel(channel: Delivered<Channel>, vararg corrections: ChannelCorrection, pass: PinPass? = null): HlcResult? =
        unlocked(pass) { editor.household.correctChannel(channel, *corrections) }

    /** [correctChannel] for each of [channels], in one gesture. */
    suspend fun correctChannels(channels: Collection<Delivered<Channel>>, vararg corrections: ChannelCorrection, pass: PinPass? = null): HlcResult? =
        unlocked(pass) { editor.household.correctChannels(channels, corrections) }

    /**
     * Gives [channel] a line of its own, out of that of its other qualities, for the whole household; false puts it back there. Null as in
     * [correctChannel].
     */
    suspend fun setAlone(channel: Delivered<Channel>, isAlone: Boolean, pass: PinPass? = null): HlcResult? =
        unlocked(pass) { editor.household.setAlone(channel, isAlone) }

    /** The same for [group]. */
    suspend fun correctGroup(group: Delivered<ProviderGroup>, vararg corrections: GroupCorrection, pass: PinPass? = null): HlcResult? =
        unlocked(pass) { editor.household.correctGroup(group, *corrections) }

    /**
     * Takes [new] for [gone], renamed by its provider, in every profile: its places, its groups, its corrections and what was watched of it.
     * Null, and nothing is written, for a child's profile without [pass], as in [correctChannel].
     *
     * @throws IllegalStateException when that is not proposed any more.
     */
    suspend fun rename(gone: ProviderItem, new: Delivered<*>, pass: PinPass? = null): HlcResult? = unlocked(pass) { editor.rename(gone, new) }

    /** Keeps that [gone] is not [new], which no profile is proposed again. Null as in [rename]. */
    suspend fun refuseRename(gone: ProviderItem, new: ProviderItem, pass: PinPass? = null): HlcResult? = unlocked(pass) { editor.refuse(gone, new) }

    suspend fun favourites(): Set<Channel> = editor.items(favourites).channels()

    suspend fun addFavourite(channel: Delivered<Channel>): HlcResult = add(favourites, listOf(channel))

    suspend fun removeFavourite(channel: Channel): HlcResult = removeFavourites(listOf(channel))

    /** Adds them all in one gesture, with the [positions] that keep them in the order they were asked for; null takes one away. */
    suspend fun addFavourites(channels: Collection<Delivered<Channel>>, positions: Map<ListItem, String?> = emptyMap()): HlcResult =
        add(favourites, OrderContainer.Favourites, channels, positions)

    /**
     * Makes favourites again [channels] that a gesture took out, without describing them: their records still do. [positions] puts them back where
     * they were, which the time they were first added gave those never moved.
     */
    suspend fun putBackFavourites(channels: Collection<Channel>, positions: Map<ListItem, String> = emptyMap()): HlcResult =
        putBack(favourites, OrderContainer.Favourites, channels, positions)

    /** Those of [channels] that are favourites are no longer: the qualities of one line. [positions] are given back as they were, null for none. */
    suspend fun removeFavourites(channels: Collection<Channel>, positions: Map<ListItem, String?> = emptyMap()): HlcResult =
        remove(favourites, OrderContainer.Favourites, channels, positions)

    /** The positions given in [container]; an item without one follows the order of the provider. */
    suspend fun positions(container: OrderContainer): Map<ListItem, OrderPosition> =
        positionsOf(editor.fields(OverlayRecord.Order(profileId, container)))

    /** Puts [item] at [position] of [container], a key of [FractionalIndex]; `null` gives its place back to the default order. */
    suspend fun place(container: OrderContainer, item: ListItem, position: String?): HlcResult {
        position?.let(::requirePosition)
        return editor.gesture { write(OverlayRecord.Order(profileId, container), mapOf(item.encode() to position.orCleared())) }
    }

    /** [place] for several items at once, each with its position; `null` gives one its place back in the default order. */
    suspend fun place(container: OrderContainer, positions: Map<ListItem, String?>): HlcResult {
        positions.values.forEach { it?.let(::requirePosition) }
        return editor.gesture { write(OverlayRecord.Order(profileId, container), positions.encoded()) }
    }

    /** The personal groups of the profile, in no order. */
    suspend fun groups(): Map<PersonalGroup, PersonalGroupState> = buildMap {
        editor.personalGroups(profileId).forEach { (group, fields) -> PersonalGroupState.of(fields)?.let { put(group, it) } }
    }

    /** The channels of [group], those of a deleted one included. */
    suspend fun members(group: PersonalGroup): Set<Channel> = editor.items(meta(group)).channels()

    /** Makes a group called [name], at [position] among the personal ones, after them all when it is null. */
    suspend fun createGroup(name: String, position: String?, members: Collection<Delivered<Channel>> = emptyList()): CreatedGroup = createGroup(name, position, members, inListOf = null)

    /** [inListOf] is the source whose list it is made in, null for that of all of them. */
    internal suspend fun createGroup(name: String, position: String?, members: Collection<Delivered<Channel>>, inListOf: String?): CreatedGroup {
        requireName(name)
        position?.let(::requirePosition)
        // After the deleted ones too, which may come back to theirs.
        val at = position ?: FractionalIndex.between(editor.personalGroups(profileId).values.mapNotNull(SourceParts::lastPlaceOf).maxOrNull(), null)
        val group = PersonalGroup(newId())
        val besides = if (inListOf == null || members.isNotEmpty()) emptyList() else
            editor.reading { SourceGestures(profileId, partsOf(profileId, inListOf), isChild = false).madeEmpty(group) }
        var tags = emptySet<String>()
        val result = editor.gesture {
            write(meta(group), mapOf(NAME to OverlayValue.Text(name), POSITION to OverlayValue.Text(at)))
            write(besides)
            add(meta(group), members.map { it.item })
            tags = additions.mapTo(HashSet()) { it.tag.encode() }
            describe(members)
        }
        return CreatedGroup(group, result, tags)
    }

    /**
     * Takes back the making of [made], read and written at once. The group is deleted, unless a channel was added to it since, from here or from
     * another device: it then stays with that one, and loses those it was made with. A channel taken out then put back is one added since.
     * Deleted meanwhile, it stays so, nothing being written; moved, it is deleted all the same. Null, nothing being written either, once it was
     * renamed: it is of who named it.
     */
    suspend fun undoGroup(made: CreatedGroup): UndoneGroup? = editor.undoGroup(meta(made.group), made)

    /** Renames [group]; a deleted one is there again, with its channels: that is how its deletion is undone. */
    suspend fun renameGroup(group: PersonalGroup, name: String): HlcResult {
        requireName(name)
        return editor.gesture { write(meta(group), mapOf(NAME to OverlayValue.Text(name))) }
    }

    suspend fun placeGroup(group: PersonalGroup, position: String): HlcResult {
        requirePosition(position)
        return editor.gesture { write(meta(group), mapOf(POSITION to OverlayValue.Text(position))) }
    }

    /** Puts [group] between [after] and [before], null at the ends of the personal groups; null when one of the two is no longer there, or when they are the other way round. */
    suspend fun moveGroup(group: PersonalGroup, after: PersonalGroup?, before: PersonalGroup?): HlcResult? =
        groupPlaces(listOf(group), after, before)?.let { placeGroups(it) }

    /**
     * What to write for [groups] to come between [after] and [before], in their order: their positions, and those of the next ones when they
     * leave no room. Null as in [moveGroup].
     */
    suspend fun groupPlaces(groups: List<PersonalGroup>, after: PersonalGroup?, before: PersonalGroup?): Map<PersonalGroup, String>? {
        return placesBetween(groups().mapValues { it.value.position }, groups, after, before)
    }

    /** Puts each of the personal groups at its position, in one gesture. */
    suspend fun placeGroups(positions: Map<PersonalGroup, String>): HlcResult {
        require(positions.isNotEmpty()) { "Nothing to place" }
        positions.values.forEach(::requirePosition)
        return editor.gesture { positions.forEach { (group, position) -> write(meta(group), mapOf(POSITION to OverlayValue.Text(position))) } }
    }

    /** Hides [group] or shows it again, which a child's profile refuses as [show] does. */
    suspend fun setGroupHidden(group: PersonalGroup, isHidden: Boolean, pass: PinPass? = null): HlcResult? {
        val write = suspend { editor.gesture { write(meta(group), mapOf(IS_HIDDEN to OverlayValue.Integer(if (isHidden) 1 else 0))) } }
        return if (isHidden) write() else unlocked(pass, write)
    }

    /** Deletes [group] by its name alone, its channels staying for [renameGroup] to find. */
    suspend fun deleteGroup(group: PersonalGroup): HlcResult = editor.gesture { write(meta(group), mapOf(NAME to OverlayValue.Cleared)) }

    /** [addFavourites] for the members of [group]. */
    suspend fun addMembers(group: PersonalGroup, channels: Collection<Delivered<Channel>>, positions: Map<ListItem, String?> = emptyMap()): HlcResult =
        add(meta(group), group, channels, positions)

    /** [putBackFavourites] for the members of [group]. */
    suspend fun putBackMembers(group: PersonalGroup, channels: Collection<Channel>, positions: Map<ListItem, String> = emptyMap()): HlcResult =
        putBack(meta(group), group, channels, positions)

    suspend fun removeMember(group: PersonalGroup, channel: Channel): HlcResult = removeMembers(group, listOf(channel))

    /** [removeFavourites] for the members of [group]. */
    suspend fun removeMembers(group: PersonalGroup, channels: Collection<Channel>, positions: Map<ListItem, String?> = emptyMap()): HlcResult =
        remove(meta(group), group, channels, positions)

    private fun meta(group: PersonalGroup) = OverlayRecord.PersonalGroupMeta(profileId, group)

    private suspend fun add(record: OverlayRecord, container: OrderContainer, channels: Collection<Delivered<Channel>>, positions: Map<ListItem, String?>): HlcResult {
        require(channels.isNotEmpty()) { "Nothing to add" }
        positions.values.forEach { it?.let(::requirePosition) }
        return editor.gesture {
            add(record, channels.map { it.item })
            describe(channels)
            write(OverlayRecord.Order(profileId, container), positions.encoded())
        }
    }

    private suspend fun remove(record: OverlayRecord, container: OrderContainer, channels: Collection<Channel>, positions: Map<ListItem, String?>): HlcResult {
        positions.values.forEach { it?.let(::requirePosition) }
        return editor.gesture {
            remove(record, channels)
            write(OverlayRecord.Order(profileId, container), positions.encoded())
        }
    }

    private suspend fun putBack(record: OverlayRecord, container: OrderContainer, channels: Collection<Channel>, positions: Map<ListItem, String>): HlcResult {
        require(channels.isNotEmpty()) { "Nothing to put back" }
        positions.values.forEach(::requirePosition)
        return editor.gesture {
            add(record, channels)
            write(OverlayRecord.Order(profileId, container), positions.encoded())
        }
    }

    private fun Map<ListItem, String?>.encoded(): Map<String, OverlayValue> = entries.associate { (item, position) -> item.encode() to position.orCleared() }

    private suspend fun add(record: OverlayRecord, items: Collection<Delivered<*>>): HlcResult {
        require(items.isNotEmpty()) { "Nothing to add" }
        return editor.gesture {
            add(record, items.map { it.item })
            describe(items)
        }
    }

    private fun Set<ListItem>.channels(): Set<Channel> = filterIsInstance<Channel>().toSet()

}

internal fun requireName(name: String) = require(name.isNotBlank()) { "An empty name" }

internal fun requirePosition(position: String) = require(FractionalIndex.isValid(position)) { "Not a position" }

/** What to write for [groups] of the user to come between [after] and [before], [places] being where those of the list are. Null as in [ProfileOverlay.moveGroup]. */
internal fun placesBetween(places: Map<PersonalGroup, OrderPosition?>, groups: List<PersonalGroup>, after: PersonalGroup?, before: PersonalGroup?): Map<PersonalGroup, String>? {
    // In the order of the list: those whose position cannot be read come last.
    val order = places.entries.sortedWith(compareBy<Map.Entry<PersonalGroup, OrderPosition?>, OrderPosition?>(nullsLast()) { it.value }.thenBy { it.key.id }).map { it.key } - groups.toSet()
    if (listOfNotNull(after, before).any { it !in order }) return null
    val next = if (before == null) emptyList() else order.dropWhile { it != before }
    val keys = FractionalIndex.placesAfter(after?.let { places[it]?.key }, groups.size) { rank -> next.getOrNull(rank)?.let { places[it]?.key } } ?: return null
    return (groups + next).zip(keys).toMap()
}

/** What a gesture is made of changed while it was made. */
private class MovedMeanwhile : IllegalStateException("Changed meanwhile")

/** Such a gesture is made this many times at most, then fails rather than lose a write. */
private const val MOST_TRIES = 3
