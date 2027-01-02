package io.github.zimbrel.qorvel.core.device

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.search.SearchQuery
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.SerialName
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * What a profile looked for, as it was typed. [showedAdults] tells whether its adult channels were visible then, whatever was found. No data class: its text is
 * never to be written by who logs it.
 */
@Serializable
internal class SearchEntry(@SerialName("t") val text: String, @SerialName("a") val showedAdults: Boolean = false)

/**
 * The last searches of each profile, the latest first, kept in `device_setting`: this device only. They are never to reach the vault, a backup, nor the journal.
 *
 * One done while the adult channels were visible is shown while they are, and nothing tells of it otherwise. Two texts that find the same are one search: the
 * last one typed is kept. What cannot be read is no search. Every call blocks on the database; [add] and [remove] read before they write, one at a time.
 */
class SearchHistoryStore(private val settings: DeviceSettingStore) {
    /** Those of the profile [profileId] now, then each time they change; those of the adult channels with [showsAdults] alone. */
    fun follow(profileId: String, showsAdults: Boolean): Flow<List<String>> = settings.follow(key(profileId)).map { kept ->
        decode(kept).filter { showsAdults || !it.showedAdults }.take(MOST).map { it.text }
    }.distinctUntilChanged()

    /** [text] is the last search of [profileId] from now on; nothing changes for one too short to look for. */
    fun add(profileId: String, text: String, showsAdults: Boolean) {
        val typed = text.trim().take(LONGEST)
        val query = SearchQuery.ofEnough(typed) ?: return
        val all = listOf(SearchEntry(typed, showsAdults)) + decode(settings.get(key(profileId))).filter { SearchQuery.of(it.text) != query }
        // Of each kind apart: those that are not shown never take the place of the others.
        val kept = all.groupBy { it.showedAdults }.flatMapTo(HashSet()) { it.value.take(MOST) }
        settings.put(key(profileId), JSON.encodeToString(ENTRIES, all.filter { it in kept }))
    }

    /** Forgets the search that [text] is. */
    fun remove(profileId: String, text: String) {
        val query = SearchQuery.of(text)
        val before = decode(settings.get(key(profileId)))
        val left = before.filter { SearchQuery.of(it.text) != query }
        if (left.isEmpty()) clear(profileId) else if (left.size < before.size) settings.put(key(profileId), JSON.encodeToString(ENTRIES, left))
    }

    /** Forgets all those of [profileId], those that are not shown too. */
    fun clear(profileId: String) = settings.remove(key(profileId))

    private fun decode(kept: String?): List<SearchEntry> = try {
        kept?.let { JSON.decodeFromString(ENTRIES, it) }.orEmpty()
    } catch (_: SerializationException) {
        emptyList()
    } catch (_: IllegalArgumentException) {
        emptyList()
    }

    /** Never to be renamed, nor put among the settings that the devices tell one another. */
    private fun key(profileId: String) = "$KEY$profileId"

    internal companion object {
        const val KEY = "search_history:"

        /** Of those that were done with the adult channels, and of the others. */
        const val MOST = 10

        /** In characters: a longer one finds nothing more. */
        const val LONGEST = 100

        private val JSON = Json { ignoreUnknownKeys = true }
        private val ENTRIES = ListSerializer(SearchEntry.serializer())
    }
}
