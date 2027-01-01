package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.profile.PinPass

/**
 * A list a profile made of the titles of one [kind], of any source, in their order. Each title says what it is ([Title.kind]), so that a list
 * of both would need nothing else.
 */
data class TitlePlaylist(val id: String, val kind: TitleKind, val name: String, val titles: List<Title>, internal val places: Map<ListItem, OrderPosition>, internal val position: OrderPosition?)

/** The lists of titles of profile [profileId], in their order. In a transaction of the caller. */
internal fun QorvelDatabase.titlePlaylistsOf(profileId: String): List<TitlePlaylist> = fieldsByRecord(OverlayRecord.titlePlaylistsPrefix(profileId)).mapNotNull { (record, fields) ->
    if (record !is OverlayRecord.TitlePlaylist) return@mapNotNull null
    // It is there as long as it has a name; one that shows where a later version alone knows is left to it.
    val name = (fields[NAME]?.value as? OverlayValue.Text)?.value ?: return@mapNotNull null
    val kind = (fields[KIND]?.value as? OverlayValue.Text)?.value?.let { code -> TitleKind.entries.firstOrNull { it.title == code } } ?: return@mapNotNull null
    val places = positionsOf(fields)
    TitlePlaylist(record.id, kind, name, titlesIn(record, places).filter { it.kind == kind }, places, fields[POSITION]?.position())
}.sortedWith(compareBy<TitlePlaylist, OrderPosition?>(nullsLast()) { it.position }.thenBy { it.id })

/** The favourite titles of profile [profileId], the last one added at the end, as for the channels. In a transaction of the caller. */
internal fun QorvelDatabase.favouriteTitlesOf(profileId: String): List<Title> = titlesIn(OverlayRecord.TitleFavourites(profileId), places = emptyMap())

/** The titles of the set [record]: those of [places] first, then in the order they were added. */
private fun QorvelDatabase.titlesIn(record: OverlayRecord, places: Map<ListItem, OrderPosition>): List<Title> = buildMap { additionsOf(record).forEach { (item, at) -> if (item is Title) put(item, at) } }
    .entries.sortedWith(compareBy<Map.Entry<Title, Hlc?>, OrderPosition?>(nullsLast()) { places[it.key] }.thenBy(nullsLast()) { it.value }.thenBy { it.key.encode() })
    .map { it.key }

/**
 * The movies and the series that profile [profileId] keeps, as its favourites and in lists of its own: they stay whatever becomes of the catalogue,
 * and go with their source or with the profile. No list of channels changes with them. A gesture is as those of [ProfileOverlay], each title being
 * given with the name its provider gives it, which is kept unless it is for adults.
 */
class ProfileTitles internal constructor(private val profileId: String, private val editor: OverlayEditor, private val newId: () -> String) {
    private val favourites = OverlayRecord.TitleFavourites(profileId)

    /** As [ProfilePlaylists.isLocked], for the lists; the favourites are free, as those of the channels are. */
    suspend fun isLocked(pass: PinPass?): Boolean = editor.profile(profileId).playlists.isLocked(pass)

    /** The lists, in their order. */
    suspend fun playlists(): List<TitlePlaylist> = editor.titlePlaylists(profileId)

    suspend fun addFavourite(title: Title, name: String): HlcResult {
        val kept = nameToKeep(title, name)
        return editor.gesture {
            add(favourites, listOf(title))
            keepName(title, kept)
        }
    }

    suspend fun removeFavourite(title: Title): HlcResult = editor.gesture { remove(favourites, listOf(title)) }

    /** Makes a list of [kind] called [name], after the other ones, of [first] with its name if it is given. */
    suspend fun create(kind: TitleKind, name: String, first: Pair<Title, String>? = null): CreatedPlaylist {
        requireName(name)
        require(first == null || first.first.kind == kind) { "Of another kind" }
        val places = PlaylistOrder.keys(after = playlists(), added = listOf(null)) { it?.position?.key }
        val id = newId()
        val kept = first?.let { (title, its) -> nameToKeep(title, its) }
        return CreatedPlaylist(id, editor.gesture {
            places.forEach { (list, key) -> write(record(list?.id ?: id), mapOf(POSITION to OverlayValue.Text(key))) }
            write(record(id), mapOf(NAME to OverlayValue.Text(name), KIND to OverlayValue.Text(kind.title)))
            first?.let { (title, _) ->
                write(record(id), mapOf(title.encode() to OverlayValue.Text(FractionalIndex.spread(null, null, 1).single())))
                add(record(id), listOf(title))
                keepName(title, kept)
            }
        })
    }

    /** Renames [id]; a deleted one is there again, with its titles: that is how its deletion is undone. */
    suspend fun rename(id: String, name: String): HlcResult {
        requireName(name)
        return editor.gesture { write(record(id), mapOf(NAME to OverlayValue.Text(name))) }
    }

    /** Deletes [id] by its name alone, all the rest staying for [rename] to find. */
    suspend fun delete(id: String): HlcResult = editor.gesture { write(record(id), mapOf(NAME to OverlayValue.Cleared)) }

    /** Adds [title] at the end of [id]; one that is there already keeps its place. Null, and nothing is written, for a list that is not there or is of the other kind. */
    suspend fun add(id: String, title: Title, name: String): HlcResult? {
        val list = playlists().firstOrNull { it.id == id && it.kind == title.kind } ?: return null
        val places = if (title in list.titles) emptyMap() else PlaylistOrder.keys(list.titles, listOf(title), last = list.places.values.maxOfOrNull { it.key }) { list.places[it]?.key }
        val kept = nameToKeep(title, name)
        return editor.gesture {
            add(record(id), listOf(title))
            keepName(title, kept)
            write(record(id), places.entries.associate { (its, key) -> its.encode() to OverlayValue.Text(key) })
        }
    }

    /** Takes [title] out of [id]. Its place is kept, for [putBack]. */
    suspend fun remove(id: String, title: Title): HlcResult = editor.gesture { remove(record(id), listOf(title)) }

    /** Puts [title], just removed from [id], back where it was. */
    suspend fun putBack(id: String, title: Title): HlcResult = editor.gesture { add(record(id), listOf(title)) }

    /** Null for a title for adults, whose name is written nowhere, and for a provider that gives none: the one there is stays. */
    private suspend fun nameToKeep(title: Title, name: String): String? = if (editor.isAdult(title, name)) null else keptName(name).ifEmpty { null }

    private fun OverlayEditor.Gesture.keepName(title: Title, name: String?) {
        if (name != null) write(OverlayRecord.TitleMeta(title), mapOf(DELIVERED_NAME to OverlayValue.Text(name)))
    }

    private fun record(id: String) = OverlayRecord.TitlePlaylist(profileId, id)

    private fun requireName(name: String) = require(name.isNotBlank()) { "An empty name" }
}

/** The field that says which titles a list is of, by the word their identifiers start with. */
private const val KIND = "kind"
