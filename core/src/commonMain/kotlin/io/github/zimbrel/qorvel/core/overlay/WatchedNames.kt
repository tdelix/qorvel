package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.classify.AdultDetector
import io.github.zimbrel.qorvel.core.classify.AdultDictionary
import io.github.zimbrel.qorvel.core.classify.ClassifyDictionaries
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.MovieStore
import io.github.zimbrel.qorvel.core.db.SeriesStore
import io.github.zimbrel.qorvel.core.db.TitleNames
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.changes
import io.github.zimbrel.qorvel.core.db.showsMovies
import io.github.zimbrel.qorvel.core.sync.stateBytes
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The names of what the profiles watched, for those who read the records of the household without the catalogues of its sources ("The names of what was watched" in
 * spec/sync/records-v1.md). Each is written as it is watched ([movieWatched], [episodeWatched]), and those of a whole source by [bringUpToDate], which the exchange of the vault calls. It asks the provider for nothing.
 *
 * There is to be one for as long as the app runs: it writes each name once at most, whatever the other devices make of it.
 *
 * @param editor on the one clock of the database.
 * @param mostNameBytes how much of the state of the household the names may take, for [bringUpToDate] to write more of them.
 * @param mostStateBytes how large that state may be for any name to be written.
 */
class WatchedNames(
    private val database: QorvelDatabase,
    private val editor: OverlayEditor,
    private val settings: DeviceSettingStore,
    private val ioContext: CoroutineContext,
    private val adultWords: () -> AdultDictionary = { ClassifyDictionaries.bundled.adult },
    private val mostNameBytes: Long = MOST_NAME_BYTES,
    private val mostStateBytes: Long = MOST_STATE_BYTES_WITH_NAMES,
) {
    private val words by lazy { adultWords() }
    private val adults by lazy { AdultDetector(words) }
    private val writing = Mutex()

    /** A field of the record of a title: its own name, or that of an episode. */
    private data class Place(val title: Title, val field: String)

    /** Those written since the app runs. */
    private val written = HashSet<Place>()

    /** What was looked at as it was watched, since the app runs. */
    private val looked = HashSet<Pair<Title, String?>>()

    /** [profileId] watches the movie [key] of [sourceId], or just saw it to its end. */
    suspend fun movieWatched(profileId: String, sourceId: String, key: String) = watched(profileId, Title(TitleKind.MOVIES, sourceId, key), episode = null)

    /** The same for the episode [key] of [seriesKey]. */
    suspend fun episodeWatched(profileId: String, sourceId: String, seriesKey: String, key: String) = watched(profileId, Title(TitleKind.SERIES, sourceId, seriesKey), key)

    private suspend fun watched(profileId: String, title: Title, episode: String?): Unit = writing.withLock {
        val watched = title to episode
        if (watched in looked) return
        var isWhole = false
        val names = reading<Map<Place, String>> {
            if (!showsMovies(profileId)) return@reading emptyMap()
            val names = TitleNames(this, adults)
            val found = buildMap {
                names.of(title)?.let { put(Place(title, DELIVERED_NAME), it) }
                if (episode != null) names.ofEpisode(title, episode)?.let { put(Place(title, EpisodeName.fieldOf(episode)), it) }
            }
            // What no catalogue has yet is looked for again.
            isWhole = found.size == if (episode == null) 1 else 2
            val missing = found.filter { (place, name) -> place !in written && stored(place)?.value != OverlayValue.Text(name) }
            if (missing.isEmpty() || stateBytes() > mostStateBytes) emptyMap() else missing
        }
        if ((names.isEmpty() || write(names.mapValues { OverlayValue.Text(it.value) })) && isWhole) looked += watched
    }

    /** What is to be done of [sourceId]: [readAt] is when each of its catalogues that is whole was read, and [done] what tells that it is. */
    internal class Due(val sourceId: String, val readAt: Map<TitleKind, Long>, val done: String)

    /** The first source whose names are not up to date for [storage], then each time that changes. */
    internal fun due(storage: String): Flow<Due?> = merge(database.sourceQueries.selectAll().changes(), database.deviceSettingQueries.count().changes()).map {
        database.transactionWithResult { database.sourceQueries.selectAll().executeAsList().firstNotNullOfOrNull { dueOf(it.id, storage) } }
    }.distinctUntilChanged { former, due -> former?.sourceId == due?.sourceId && former?.done == due?.done }.flowOn(ioContext)

    private fun dueOf(sourceId: String, storage: String): Due? {
        val readAt = buildMap {
            for ((kind, key) in listOf(TitleKind.MOVIES to MovieStore.readKey(sourceId), TitleKind.SERIES to SeriesStore.readKey(sourceId))) settings.get(key)?.toLongOrNull()?.let { put(kind, it) }
        }
        if (readAt.isEmpty()) return null
        val former = settings.get(doneKey(sourceId))?.let(OverlayPath::decode)?.takeIf { it.size == 4 && it[0] == storage && it[1] == "${words.version}" }
        // A catalogue that is being read again was done for as it was.
        val dates = listOf(TitleKind.MOVIES, TitleKind.SERIES).mapIndexed { at, kind -> readAt[kind]?.toString() ?: former?.get(at + 2).orEmpty() }
        val done = OverlayPath.encode(listOf(storage, "${words.version}") + dates)
        return Due(sourceId, readAt, done).takeIf { former == null || former.drop(2) != dates }
    }

    /** Brings the names of the source of [due] up to date. False when the clock gave no value. [settle] waits for the next writing to be allowed, once what was just written, if anything, is sent. */
    internal suspend fun bringUpToDate(due: Due, settle: suspend (hasWritten: Boolean) -> Unit): Boolean {
        if (!TitleKind.entries.all { clearAdults(OverlayRecord.titleNamesPrefix(it, due.sourceId), settle) }) return false
        val accessAt = reading { overlayFieldQueries.selectField(SharedRecord.Source(due.sourceId).encode(), SOURCE_ACCESS).executeAsOneOrNull()?.hlc_time }
        var room = reading { minOf(mostNameBytes - nameBytes(), mostStateBytes - stateBytes()) }
        for (wanted in reading { calledFor(due) }.chunked(AT_ONCE)) {
            if (room <= 0) break
            val isWritten = writing.withLock {
                val names = LinkedHashMap<Place, OverlayValue>()
                reading {
                    val titles = TitleNames(this, adults)
                    for (one in wanted) {
                        if (one.place in written) continue
                        val name = (one.episode?.let { titles.ofEpisode(one.place.title, it) } ?: if (one.episode == null) titles.of(one.place.title) else null) ?: continue
                        if (!isToWrite(name, stored(one.place), one.lastAt, accessAt, due.readAt.getValue(one.place.title.kind))) continue
                        room -= bytesOf(one.place, name)
                        if (room <= 0) break
                        names[one.place] = OverlayValue.Text(name)
                    }
                }
                if (names.isEmpty()) null else write(names)
            }
            if (isWritten == false) return false
            if (isWritten == true) settle(true)
        }
        // Deleted meanwhile, the source would never take it away.
        reading { if (sourceQueries.selectById(due.sourceId).executeAsOneOrNull() != null) settings.put(doneKey(due.sourceId), due.done) }
        return true
    }

    /** Takes out what is for adults of the records whose identifier starts with [prefix], a slice after the other. False and [settle] as in [bringUpToDate]. */
    private suspend fun clearAdults(prefix: String, settle: suspend (hasWritten: Boolean) -> Unit): Boolean {
        var after = prefix
        while (true) {
            val from = after
            val read: QorvelDatabase.() -> Slice = { sliceAfter(from, DeviceSettingStore.afterAll(prefix)) }
            val slice = writing.withLock {
                var current = reading(read)
                if (current.corrections.isNotEmpty()) {
                    // Of what is there as it is written: another device, or the viewer, may just have given another name.
                    val result = editor.gestureOver(read) { found ->
                        current = found
                        put(found.corrections)
                    }
                    if (result !is HlcResult.Issued) return false
                    written += current.corrections.keys
                }
                current
            }
            after = slice.last ?: return true
            settle(slice.corrections.isNotEmpty())
        }
    }

    /** Whether [name] is to take the place of [stored], for a title watched last at [lastAt]. */
    private fun isToWrite(name: String, stored: OverlayField?, lastAt: Long, accessAt: Long?, readAt: Long): Boolean = when {
        stored == null -> true
        stored.value == OverlayValue.Text(name) -> false
        // Another device found that it is for adults: the two would answer each other for ever.
        stored.value == OverlayValue.Cleared -> lastAt > stored.hlc.physicalMillis
        // The key was of what another address delivered.
        else -> accessAt != null && stored.hlc.physicalMillis < accessAt && accessAt <= readAt
    }

    /** Whole records that follow one another, up to that of the identifier [last], null past the end: what is to be written over the names there that are for adults. */
    private data class Slice(val last: String?, val corrections: Map<Place, OverlayValue>)

    /** The records whose identifier is after [after] and before [end], about [AT_ONCE] of their fields. */
    private fun QorvelDatabase.sliceAfter(after: String, end: String): Slice {
        var rows = overlayFieldQueries.selectNext(after, end, AT_ONCE + 1L).executeAsList()
        if (rows.size > AT_ONCE) {
            // The last record may go on. It is never cut: its name alone may tell that its episodes are for adults, and goes with them.
            val cut = rows.last().record_id
            rows = rows.filter { it.record_id != cut }.ifEmpty { overlayFieldQueries.selectByRecord(cut).executeAsList() }
        }
        val names = TitleNames(this, adults)
        val corrections = rows.map { it.toField() }.groupBy { it.recordId }.flatMap { (recordId, fields) ->
            val title = (OverlayRecord.decode(recordId) as? OverlayRecord.TitleMeta)?.title ?: return@flatMap emptyList()
            names.correctionsOf(title, fields.mapNotNull { field -> (field.value as? OverlayValue.Text)?.let { field.field to it.value } }.toMap())
        }
        return Slice(rows.lastOrNull()?.record_id, corrections.filter { (place) -> place !in written }.toMap())
    }

    /** What is to be written over [texts], those of the record of [title] by their fields. */
    private fun TitleNames.correctionsOf(title: Title, texts: Map<String, String>): List<Pair<Place, OverlayValue>> {
        val isAdult = isAdult(title, texts[DELIVERED_NAME])
        // The key was of another title: what it is called now is no secret.
        val name = if (isAdult) of(title) else null
        val episodes = texts.filterKeys { EpisodeName.episodeOf(it) != null }
        if (isAdult && name == null) return (texts.keys.filter { it == DELIVERED_NAME } + episodes.keys).map { Place(title, it) to OverlayValue.Cleared }
        return listOfNotNull(name?.let { Place(title, DELIVERED_NAME) to OverlayValue.Text(it) }) +
            episodes.mapNotNull { (field, text) -> withoutAdultTitle(text)?.let { Place(title, field) to OverlayValue.Text(it) } }
    }

    private class Wanted(val place: Place, val episode: String?, val lastAt: Long)

    /** All that calls for a name in the catalogues of [due]: what was watched, the last first, then what the profiles chose. */
    private fun QorvelDatabase.calledFor(due: Due): List<Wanted> {
        val profiles = profileQueries.selectAll().executeAsList().map { it.id }.filter { showsMovies(it) }
        if (profiles.isEmpty()) return emptyList()
        fun title(kind: TitleKind, key: String) = Title(kind, due.sourceId, key)
        fun of(title: Title, lastAt: Long) = Wanted(Place(title, DELIVERED_NAME), episode = null, lastAt)
        val movies = watchedTitleQueries.selectMovies(due.sourceId, profiles) { key, at -> of(title(TitleKind.MOVIES, key), at ?: 0) }.executeAsList()
        val episodes = watchedTitleQueries.selectEpisodes(due.sourceId, profiles) { series, key, at ->
            title(TitleKind.SERIES, series).let { listOf(of(it, at ?: 0), Wanted(Place(it, EpisodeName.fieldOf(key)), key, at ?: 0)) }
        }.executeAsList().flatten()
        val chosen = profiles.flatMap { profile -> favouriteTitlesOf(profile) + itemsByRecord(OverlayRecord.titlePlaylistsPrefix(profile)).values.flatten().filterIsInstance<Title>() }
            .filter { it.sourceId == due.sourceId }.map { of(it, lastAt = 0) }
        // A series comes with the last of its episodes, just before it.
        return (movies + episodes).sortedByDescending { it.lastAt }.plus(chosen).filter { it.place.title.kind in due.readAt }.distinctBy { it.place }
    }

    /** False when the clock gave no value: nothing is written then. */
    private suspend fun write(values: Map<Place, OverlayValue>): Boolean {
        if (editor.gesture { put(values) } !is HlcResult.Issued) return false
        written += values.keys
        return true
    }

    private fun OverlayEditor.Gesture.put(values: Map<Place, OverlayValue>) =
        values.entries.groupBy { it.key.title }.forEach { (title, its) -> write(OverlayRecord.TitleMeta(title), its.associate { (place, value) -> place.field to value }) }

    private fun QorvelDatabase.stored(place: Place): OverlayField? = overlayFieldQueries.selectField(OverlayRecord.TitleMeta(place.title).encode(), place.field).executeAsOneOrNull()?.toField()

    private fun QorvelDatabase.nameBytes(): Long = TitleKind.entries.sumOf { kind ->
        val prefix = OverlayRecord.titleNamesPrefix(kind)
        overlayFieldQueries.selectBytesBetween(prefix, DeviceSettingStore.afterAll(prefix)).executeAsOne()
    }

    private fun bytesOf(place: Place, name: String): Long = FIELD_BYTES + OverlayRecord.TitleMeta(place.title).encode().length + place.field.length + name.encodeToByteArray().size

    private suspend fun <T> reading(read: QorvelDatabase.() -> T): T = withContext(ioContext) { database.transactionWithResult { database.read() } }

    companion object {
        internal const val MOST_NAME_BYTES = 6L * 1024 * 1024
        internal const val MOST_STATE_BYTES_WITH_NAMES = 20L * 1024 * 1024

        /** What stands around a field in a snapshot, its clock and its device included. */
        private const val FIELD_BYTES = 110L

        /** How many names are read or leave before what plays is looked at again. */
        private const val AT_ONCE = 256

        /** Where this device keeps that the names of [sourceId] are up to date. */
        internal fun doneKey(sourceId: String): String = "names_shared:$sourceId"
    }
}
