package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.ChannelClassifier
import io.github.zimbrel.qorvel.core.db.ChannelStore
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.replaceCache
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelCorrection
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.DeliveredChannel
import io.github.zimbrel.qorvel.core.overlay.EffectivePlaylist
import io.github.zimbrel.qorvel.core.overlay.GroupCorrection
import io.github.zimbrel.qorvel.core.overlay.IndexedChannel
import io.github.zimbrel.qorvel.core.overlay.IndexedGroup
import io.github.zimbrel.qorvel.core.overlay.IndexedSource
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.OverlayState
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.TitleCategory
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.core.overlay.issued
import io.github.zimbrel.qorvel.core.overlay.listOf
import io.github.zimbrel.qorvel.core.settings.SettingRegistry
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sources.StreamRef
import kotlinx.io.readString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * The lists the app shows, against those made of the published index and of the overlay alone, as whoever has no database makes them: here, then
 * from spec/sync/list-v1.json, which the site answers too. -Pqorvel.recordLists writes that file again. Fictive values only.
 */
class ListForReadersTest : SyncBench() {
    private val case = File(System.getProperty("qorvel.list.case"))
    private lateinit var first: String
    private lateinit var second: String
    private lateinit var viewer: String
    private lateinit var other: String

    @Test
    fun theIndexAndTheOverlayMakeTheListsOfTheApp() = test({
        tv.profiles.ensureDefault()
        viewer = tv.profiles.current().id
        first = tv.registry.add("Panel", SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        second = tv.registry.add("Second", SourceAddress("second.example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        refresh(first, GROUPS, CHANNELS)
        refresh(second, listOf(ReadCategory("mix", "Mix", 0)), OTHERS)
        other = tv.profiles.create("Second viewer")!!
    }) {
        organise()
        exchange()
        val (state, _) = SharedStateReader(tv.database, tv.secrets, SettingRegistry.ALL, io).read { }
        val told = buildJsonObject {
            put("version", 1)
            put("records", state.toRecords())
            putJsonObject("indexes") { listOf(first, second).forEach { put(it, Json.parseToJsonElement(SourceIndex.read(tv.database, it)!!.content.readString())) } }
            putJsonObject("lists") { listOf(viewer, other).forEach { put(it, shownTo(it)) } }
        }
        assertSameLists(told)
        if (System.getProperty("qorvel.list.record") != null) {
            case.writeText(Json { prettyPrint = true }.encodeToString(JsonObject.serializer(), told) + "\n")
        }
    }

    @Test
    fun theFileSaysTheSame() = assertSameLists(Json.parseToJsonElement(case.readText()).jsonObject)

    private suspend fun refresh(source: String, groups: List<ReadCategory>, channels: List<ReadChannel>) {
        ChannelStore(tv.database, tv.secrets, io).replaceCache(source, groups, channels)
        ChannelClassifier(tv.database, DeviceSettingStore(tv.database, clock), io).classifyDue()
    }

    /** Every gesture that changes a list, and some on the movies and the series, which are to change none. */
    private suspend fun organise() {
        val mine = tv.editor.profile(viewer)
        fun item(key: String, source: String = first) = Delivered(Channel(source, key), "Delivered $key")
        val household = tv.editor.household
        household.correctChannel(item("plain"), GroupCorrection.Name("My own"), ChannelCorrection.Logo("https://example.invalid/fictive.png")).issued()
        household.correctChannel(item("moved"), GroupCorrection.InCountry("BE"), GroupCorrection.WithTheme("news")).issued()
        household.correctGroup(Delivered(ProviderGroup(first, "news"), "News"), GroupCorrection.Name("Headlines")).issued()
        household.setAlone(item("apart-hd"), true).issued()
        mine.addFavourites(listOf(item("gamma-1"), item("one-hd"), item("in-hidden"), item("x1"), item("b1", second))).issued()
        mine.hide(listOf(item("hidden"), Delivered(ProviderGroup(first, "gone"), "Gone"))).issued()
        mine.hide(Country("ES")).issued()
        mine.place(ProviderGroup(first, "news"), Channel(first, "gamma-2"), "V").issued()
        mine.place(OrderContainer.Groups, ProviderGroup(second, "mix"), "V").issued()
        mine.place(OrderContainer.PreferredCountries, Country("BE"), "V").issued()
        mine.createGroup("Mine", "V", listOf(item("plain"), item("two-hd"), item("b2", second))).result.issued()
        mine.createGroup("Empty", "k").result.issued()
        val listed = listOf(item("in-hidden"), item("one-fhd"), item("never"), item("hidden"), item("two-hd"), item("two-fhd"), item("b1", second), item("one-hd"), item("in-hidden-2"), item("plain"))
        mine.playlists.create("Evening", listed, firstNumber = 100).result.issued()
        mine.playlists.create("Nothing").result.issued()
        val last = mine.playlists.create("Before all", listOf(item("moved"))).also { it.result.issued() }.id
        mine.playlists.move(last, null, mine.playlists.all().keys.first()).issued()
        val movies = TitleCategory(TitleKind.MOVIES, first, "news")
        mine.hide(movies, "News").issued()
        mine.place(OrderContainer.TitleCategories(TitleKind.SERIES), TitleCategory(TitleKind.SERIES, first, "sport"), "V").issued()

        val theirs = tv.editor.profile(other)
        theirs.setVariantsGrouped(false).issued()
        theirs.setNamesSimplified(false).issued()
        theirs.playlists.create("Theirs", listOf(item("one-hd"), item("one-fhd"))).result.issued()
    }

    /** What the app shows to [profile], its adult channels being locked. */
    private suspend fun shownTo(profile: String): JsonObject {
        assertEquals(true, tv.lists.compute(profile))
        val lists = ListGrouping.entries.associateWith { assertNotNull(tv.lists.read(profile, it)) }
        val any = lists.values.first()
        return buildJsonObject {
            putJsonObject("groups") {
                // Those of the user are in every one of them.
                lists.forEach { (grouping, list) -> putJsonArray(grouping.name.lowercase()) { list.groups.forEach { add(told(it.key, it.name, it.channels)) } } }
            }
            putJsonObject("channels") {
                lists.values.flatMap { it.groups }.flatMap { it.channels }.distinct().sortedBy { it.encode() }.forEach { channel ->
                    any.channels.getValue(channel).let { put(channel.encode(), told(it.name, it.number, it.place.country, it.place.theme, it.variants.map { one -> one.channel }, it.quality, it.mark)) }
                }
            }
            put("playlists", told(any.playlists))
        }
    }

    private fun assertSameLists(told: JsonObject) {
        val state = ReceivedRecords.of(told.getValue("records").jsonArray).let { OverlayState().mergedWith(it.fields, it.entries) }
        val sources = state.sources().map { (id, source) -> indexed(id, source.createdAt, told.getValue("indexes").jsonObject.getValue(id).jsonObject) }
        val lists = told.getValue("lists").jsonObject
        assertEquals(state.profiles().keys, lists.keys)
        lists.forEach { (profile, expected) ->
            val list = state.listOf(profile, sources)
            val made = buildJsonObject {
                putJsonObject("groups") {
                    ListGrouping.entries.forEach { grouping ->
                        putJsonArray(grouping.name.lowercase()) {
                            list.groups.filter { it.grouping == null || it.grouping == grouping }.forEach { group -> add(told(group.container.encode(), group.name, group.channels.map { it.channel })) }
                        }
                    }
                }
                putJsonObject("channels") {
                    list.groups.flatMap { it.channels }.distinctBy { it.channel }.sortedBy { it.channel.encode() }.forEach {
                        put(it.channel.encode(), told(it.name, it.number, it.place.country, it.place.theme, it.qualities, it.quality, it.mark))
                    }
                }
                put("playlists", told(list.playlists))
            }
            assertEquals(JSON.encodeToString(JsonElement.serializer(), expected), JSON.encodeToString(JsonObject.serializer(), made))
        }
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

    private fun indexed(id: String, createdAt: Long, index: JsonObject) = IndexedSource(
        id,
        createdAt,
        index.getValue("groups").jsonArray.map { it.jsonObject }.map { IndexedGroup(it.text("key")!!, it.text("name")!!, it.long("order")!!, it.isTrue("adult")) },
        index.getValue("channels").jsonArray.map { it.jsonObject }.map {
            val delivered = DeliveredChannel(it.text("key")!!, it.text("group"), it.long("order")!!, it.text("country"), it.text("theme"), it.text("tvgId"), it.text("line"), it.long("rank")!!.toInt())
            IndexedChannel(delivered, it.text("name")!!, it.text("shown"), it.long("number"), it.isTrue("adult"), it.text("quality"))
        },
    )

    private fun JsonObject.text(name: String): String? = get(name)?.jsonPrimitive?.contentOrNull

    private fun JsonObject.long(name: String): Long? = get(name)?.takeIf { it != JsonNull }?.jsonPrimitive?.long

    private fun JsonObject.isTrue(name: String): Boolean = get(name) == JsonPrimitive(true)

    private companion object {
        val JSON = Json { prettyPrint = true }

        val GROUPS = listOf(ReadCategory("news", "News", 0), ReadCategory("sport", "Sport", 1), ReadCategory("gone", "Gone", 3), ReadCategory("x", "XXX", 5))

        fun channel(key: String, name: String, group: String? = null, number: Int? = null, tvgId: String? = null) =
            ReadChannel(key, name, number = number, groupKey = group, tvgId = tvgId, stream = StreamRef.ProviderId(key))

        val CHANNELS = listOf(
            // The qualities of one channel, the best of them not the first delivered.
            channel("one-hd", "FR: FICTIVE ONE HD", "news", number = 7),
            channel("one-fhd", "FR: FICTIVE ONE FHD", "news", number = 8),
            // The same, but that one of them is of an adult group.
            channel("two-hd", "FR: FICTIVE TWO HD", "news"),
            channel("two-fhd", "FR: FICTIVE TWO FHD", "x"),
            // Here the one of the adult group is not the one that leads.
            channel("three-fhd", "FR: FICTIVE THREE FHD", "news"),
            channel("three-hd", "FR: FICTIVE THREE HD", "x"),
            channel("apart-hd", "FR: FICTIVE APART HD", "news"),
            channel("apart-fhd", "FR: FICTIVE APART FHD", "news"),
            // One name for two channels that their guide parts: their quality tells them apart.
            channel("gamma-1", "FR: Gamma HD", "news", tvgId = "gamma1.fr"),
            channel("gamma-2", "FR: Gamma FHD", "news", tvgId = "gamma2.fr"),
            // And for two of two countries: their prefix does.
            channel("beta-arg", "|ARG| Beta", "sport"),
            channel("beta-fr", "|FR| Beta", "sport"),
            channel("alike-1", "|FR| Alike", "sport", tvgId = "a1.fr"),
            channel("alike-2", "|FR| ALIKE", "sport", tvgId = "a2.fr"),
            channel("plain", "Elsewhere"),
            channel("moved", "DE: Fictive Moved", "sport"),
            channel("hidden", "FR: Fictive Hidden", "news"),
            // Of one name, but in no group that shows them side by side.
            channel("in-hidden", "|FR| Fictive Picked", "gone"),
            channel("in-hidden-2", "|BE| Fictive Picked", "gone"),
            channel("in-hidden-3", "FR: Fictive Left", "gone"),
            channel("es", "ES: Fictive Madrid", "sport"),
            channel("x1", "Late", "x"),
            channel("x2", "XXX Fictive", "news"),
        )

        val OTHERS = listOf(channel("b1", "BE: Fictive Bee", "mix", number = 7), channel("b2", "FR: Gamma HD", "mix"), channel("b3", "NL: Fictive Cee SD", "mix"))
    }
}
