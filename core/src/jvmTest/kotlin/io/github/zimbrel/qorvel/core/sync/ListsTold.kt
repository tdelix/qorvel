package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectivePlaylist
import io.github.zimbrel.qorvel.core.overlay.IndexedList
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** This, to compare: what differs is then read in the failure. */
internal fun JsonElement.asText(): String = JSON.encodeToString(JsonElement.serializer(), this)

private val JSON = Json { prettyPrint = true }

/** What the app shows to [profile], its adult channels being locked: of every source together, or of [source] alone. */
internal suspend fun JournalBench.shownTo(profile: String, source: String? = null): JsonObject {
    if (source == null) assertEquals(true, lists.compute(profile)) else computeListsOfSources()
    val all = ListGrouping.entries.associateWith { assertNotNull(if (source == null) lists.read(profile, it) else listsOfSources.read(profile, it, sourceId = source)) }
    val any = all.values.first()
    return buildJsonObject {
        putJsonObject("groups") {
            // Those of the user are in every one of them.
            all.forEach { (grouping, list) -> putJsonArray(grouping.name.lowercase()) { list.groups.forEach { add(told(it.key, it.name, it.channels)) } } }
        }
        putJsonObject("channels") {
            all.values.flatMap { it.groups }.flatMap { it.channels }.distinct().sortedBy { it.encode() }.forEach { channel ->
                any.channels.getValue(channel).let { put(channel.encode(), told(it.name, it.number, it.place.country, it.place.theme, it.variants.map { one -> one.channel }, it.quality, it.mark)) }
            }
        }
        put("playlists", told(any.playlists))
    }
}

/** The same of this one. */
internal fun IndexedList.told(): JsonObject = buildJsonObject {
    putJsonObject("groups") {
        ListGrouping.entries.forEach { grouping ->
            putJsonArray(grouping.name.lowercase()) {
                groups.filter { it.grouping == null || it.grouping == grouping }.forEach { group -> add(told(group.container.encode(), group.name, group.channels.map { it.channel })) }
            }
        }
    }
    putJsonObject("channels") {
        groups.flatMap { it.channels }.distinctBy { it.channel }.sortedBy { it.channel.encode() }.forEach {
            put(it.channel.encode(), told(it.name, it.number, it.place.country, it.place.theme, it.qualities, it.quality, it.mark))
        }
    }
    put("playlists", told(playlists))
}

private fun told(id: String, name: String?, channels: List<Channel>) = buildJsonObject {
    put("id", id)
    put("name", name)
    putJsonArray("channels") { channels.forEach { add(it.encode()) } }
}

private fun told(name: String, number: Int, country: String?, theme: String?, qualities: List<Channel>, quality: String?, mark: String?) = buildJsonObject {
    put("name", name)
    put("number", number)
    put("country", country)
    put("theme", theme)
    putJsonArray("qualities") { qualities.forEach { add(it.encode()) } }
    put("quality", quality)
    put("mark", mark)
}

private fun told(playlists: List<EffectivePlaylist>) = JsonArray(
    playlists.map { playlist ->
        buildJsonObject {
            put("id", playlist.id)
            put("name", playlist.name)
            put("firstNumber", playlist.firstNumber)
            putJsonArray("channels") {
                playlist.channels.forEach {
                    addJsonObject {
                        put("channel", it.channel.encode())
                        put("number", it.number)
                        put("name", it.name)
                        put("missing", it.isMissing)
                    }
                }
            }
        }
    },
)
