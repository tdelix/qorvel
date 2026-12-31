package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.ChannelClassifier
import io.github.zimbrel.qorvel.core.db.ChannelStore
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.replaceCache
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.DetectedGroup
import io.github.zimbrel.qorvel.core.overlay.GroupCorrection
import io.github.zimbrel.qorvel.core.overlay.HlcResult
import io.github.zimbrel.qorvel.core.overlay.IndexedSource
import io.github.zimbrel.qorvel.core.overlay.ListGesture
import io.github.zimbrel.qorvel.core.overlay.ListGestures
import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.OverlayState
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.core.overlay.PlaylistGestures
import io.github.zimbrel.qorvel.core.overlay.ProfileOverlay
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.RecordChange
import io.github.zimbrel.qorvel.core.overlay.issued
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
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.time.Duration.Companion.seconds

/**
 * What the app writes for each gesture on its lists, as the TV makes it, against what those who have the published indexes and the overlay alone write: here,
 * then from spec/sync/gestures-v1.json, which the site answers too. -Pqorvel.recordGestures writes that file again. Fictive values only.
 */
class GesturesForReadersTest : SyncBench() {
    private val case = File(System.getProperty("qorvel.gesture.case"))
    private lateinit var first: String
    private lateinit var second: String
    private lateinit var viewer: String
    private lateinit var before: SharedState
    private val steps = mutableListOf<JsonElement>()
    private val mine: ProfileOverlay get() = tv.editor.profile(viewer)

    @Test
    fun theIndexAndTheOverlayMakeTheGesturesOfTheApp() = test({
        tv.profiles.ensureDefault()
        viewer = tv.profiles.current().id
        first = tv.registry.add("Panel", SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        second = tv.registry.add("Second", SourceAddress("second.example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        refresh(first, GROUPS, CHANNELS)
        refresh(second, listOf(ReadCategory("mix", "Mix", 0)), OTHERS)
    }) {
        // Two at one spot, as two devices put them, with another after them.
        mine.place(ProviderGroup(first, "sport"), mapOf(of("es") to "V", of("rugby") to "V", of("golf") to "k")).issued()
        // Where a device that shows it first once put a quality that does not lead its line here: the line stays the first one.
        mine.place(ProviderGroup(first, "news"), of("one-hd"), "0V").issued()
        exchange()
        before = read()
        val start = before.toRecords()
        makeThem()
        val told = buildJsonObject {
            put("version", 1)
            put("profile", viewer)
            put("records", start)
            putJsonObject("indexes") { listOf(first, second).forEach { put(it, Json.parseToJsonElement(SourceIndex.read(tv.database, it)!!.content.readString())) } }
            put("gestures", JsonArray(steps))
        }
        assertSameGestures(told)
        if (System.getProperty("qorvel.gesture.record") != null) {
            case.writeText(Json { prettyPrint = true }.encodeToString(JsonObject.serializer(), told) + "\n")
        }
    }

    @Test
    fun theFileSaysTheSame() = assertSameGestures(Json.parseToJsonElement(case.readText()).jsonObject)

    private suspend fun makeThem() {
        val news = ProviderGroup(first, "news")
        val sport = ProviderGroup(first, "sport")
        hide("one quality", listOf(of("one-sd")), isKept = true)
        hide("a line that has another quality hidden, a group and a country", listOf(of("one-fhd"), of("plain"), sport, Country("ES")))
        hide("some of it hidden already", listOf(of("one-sd"), of("plain")), isKept = true)
        step("showing a line and a channel", "show", { args(ids(of("one-sd"), of("plain"))) }) {
            mine.show(listOf(of("one-sd"), of("plain")).flatMap { tv.lists.hiddenWith(viewer, it) })!!
        }

        val alone = listOf(of("one-fhd"))
        val atEnd = tv.lists.placesAtTheEnd(viewer, OrderContainer.Favourites, alone)
        val unplaced = former(OrderContainer.Favourites, alone)
        step("a favourite alone", "addFavourites", { args(ids(alone)) }, { mine.removeFavourites(alone, unplaced) }) { mine.addFavourites(delivered(alone), atEnd) }
        addFavourites("three favourites of two sources", listOf(of("rugby"), of("b1", second), of("one-fhd")))
        addFavourites("the same for good", listOf(of("rugby"), of("b1", second), of("one-fhd")), isKept = true)
        addFavourites("one that is there already with one that is not", listOf(of("one-fhd"), of("plain")), isKept = true)
        val favourites = listOf(of("one-fhd"), of("rugby"), of("golf"))
        val removed = lines(favourites).filter { it in mine.favourites() }
        val places = tv.lists.positionsOf(viewer, OrderContainer.Favourites, removed)
        step("favourites taken out", "removeFavourites", { args(ids(favourites)) }, { mine.putBackFavourites(removed, places) }) { mine.removeFavourites(removed) }
        move("a favourite", OrderContainer.Favourites, listOf(of("plain")), of("rugby"), of("b1", second))

        val group = createGroup("a group with its channels", "Mine", listOf(of("b2", second), of("two"), of("one-fhd")))
        step("another name for a group", "renameGroup", { args(id(group), JsonPrimitive("Ours")) }) { mine.renameGroup(group, "Ours") }
        val added = listOf(of("plain"), of("golf"), of("b1", second))
        val afterThem = tv.lists.placesAtTheEnd(viewer, group, tv.lists.asDelivered(added))
        val without = former(group, added)
        step("members of a group", "addToGroup", { args(id(group), ids(added)) }, { mine.removeMembers(group, added, without) }) { mine.addMembers(group, delivered(added), afterThem) }
        val members = listOf(of("one-fhd"))
        val held = tv.lists.positionsOf(viewer, group, members)
        step("a member taken out", "removeFromGroup", { args(id(group), ids(members)) }, { mine.putBackMembers(group, members, held) }) { mine.removeMembers(group, members) }
        step("a group deleted", "deleteGroup", { args(id(group)) }, { mine.renameGroup(group, "Ours") }) { mine.deleteGroup(group) }
        val last = createGroup("an empty group", "Last", emptyList())
        step("the last one for good", "deleteGroup", { args(id(last)) }) { mine.deleteGroup(last) }
        val other = createGroup("a group after one that was deleted", "Other", emptyList())
        val own = assertNotNull(mine.groupPlaces(listOf(other), null, group))
        val formerly = mine.groups().filterKeys { it in own }.mapValues { it.value.position!!.key }
        step("a group of the user before another", "moveGroups", { args(ids(other), JsonNull, id(group)) }, { mine.placeGroups(formerly) }) { mine.placeGroups(own) }

        move("two lines between two others", news, listOf(of("two"), of("one-fhd")), of("plain"), of("three"))
        move("a line to the start", news, listOf(of("three")), null, of("one-fhd"))
        move("a line to the end", news, listOf(of("one-fhd")), of("three"), null)
        move("a line where there is no room", sport, listOf(of("b-arg")), of("es"), of("rugby"))
        move("a line of a country", Country("FR"), listOf(of("three")), null, of("one-fhd"))
        moveGroups("the groups of a provider", listOf(sport), null, news)
        moveGroups("the countries", listOf(Country("ES")), null, Country("FR"))

        val qualities = delivered(lines(listOf(of("one-fhd"))))
        step("a name for a line", "renameChannel", { args(id(of("one-fhd")), JsonPrimitive("My own")) }) { mine.correctChannels(qualities, GroupCorrection.Name("My own"))!! }
        step("the name delivered", "renameChannel", { args(id(of("one-fhd")), JsonPrimitive("FR: FICTIVE ONE FHD")) }) { mine.correctChannels(qualities, GroupCorrection.Name(null))!! }
        step("a name for the group of a provider", "renameGroup", { args(id(news), JsonPrimitive("Headlines")) }) { mine.correctGroup(tv.lists.delivered(news)!!, GroupCorrection.Name("Headlines"))!! }
        makePlaylists()
    }

    private suspend fun makePlaylists() {
        val lists = mine.playlists
        suspend fun line(list: String, channel: Channel) = tv.lists.membersOf(viewer, list, channel)
        // Two qualities of one line, for it to go as a whole.
        val evening = createPlaylist("a playlist of two sources", "Evening", listOf(of("one-hd"), of("b1", second), of("one-fhd"), of("rugby")))
        val sports = createPlaylist("an empty playlist", "Sports", emptyList())
        step("another name for a playlist", "renamePlaylist", { args(JsonPrimitive(evening), JsonPrimitive("Late")) }, { lists.rename(evening, "Evening") }) { lists.rename(evening, "Late") }
        step("a first number", "numberPlaylist", { args(JsonPrimitive(evening), JsonPrimitive(100)) }, { lists.setFirstNumber(evening, 1) }) { lists.setFirstNumber(evening, 100) }
        step("a playlist before another", "movePlaylist", { args(JsonPrimitive(sports), JsonNull, JsonPrimitive(evening)) }) { lists.move(sports, null, evening)!! }
        val gone = line(evening, of("one-fhd"))
        assertEquals(listOf(of("one-hd"), of("one-fhd")), gone)
        step("a line out of a playlist", "removeFromPlaylist", { args(JsonPrimitive(evening), ids(of("one-fhd"))) }, { lists.putBack(evening, gone) }) { lists.remove(evening, gone) }
        step("a channel in a playlist", "addToPlaylist", { args(JsonPrimitive(evening), ids(of("plain"))) }) { lists.add(evening, delivered(listOf(of("plain"))))!! }
        step("the last channel taken out", "removeFromPlaylist", { args(JsonPrimitive(evening), ids(of("plain"))) }) { lists.remove(evening, listOf(of("plain"))) }
        step("a channel after one that was taken out", "addToPlaylist", { args(JsonPrimitive(evening), ids(of("golf"))) }) { lists.add(evening, delivered(listOf(of("golf"))))!! }
        step("a channel to the start of a playlist", "moveInPlaylist", { args(JsonPrimitive(evening), ids(of("golf")), JsonNull, id(of("one-fhd"))) }) {
            lists.moveChannels(evening, listOf(of("golf")), null, line(evening, of("one-fhd")).first())!!
        }
        step("a line between two channels of a playlist", "moveInPlaylist", { args(JsonPrimitive(evening), ids(of("one-fhd")), id(of("b1", second)), id(of("rugby"))) }) {
            lists.moveChannels(evening, line(evening, of("one-fhd")), of("b1", second), of("rugby"))!!
        }
        step("a playlist deleted", "deletePlaylist", { args(JsonPrimitive(evening)) }, { lists.rename(evening, "Evening") }) { lists.delete(evening) }
    }

    private suspend fun createPlaylist(name: String, called: String, members: List<Channel>): String {
        lateinit var id: String
        step(name, "createPlaylist", { args(JsonPrimitive(id), JsonPrimitive(called), ids(members)) }) { mine.playlists.create(called, delivered(members)).also { id = it.id }.result }
        return id
    }

    // --- the gestures, as the TV writes them

    private suspend fun hide(name: String, items: List<ListItem>, isKept: Boolean = false) {
        val delivered = delivered(lines(items.filterIsInstance<Channel>())) + items.filterIsInstance<ProviderGroup>().map { tv.lists.delivered(it)!! }
        val detected = items.filterIsInstance<DetectedGroup>()
        val new = (delivered.map { it.item } + detected).filter { it !in mine.hidden() }
        step(name, "hide", { args(ids(items)) }, if (isKept) null else ({ mine.show(new)!! })) { mine.hide(delivered, detected) }
    }

    private suspend fun addFavourites(name: String, channels: List<Channel>, isKept: Boolean = false) {
        val present = mine.favourites()
        val added = channels.filter { channel -> lines(listOf(channel)).none { it in present } }
        val places = tv.lists.placesAtTheEnd(viewer, OrderContainer.Favourites, added)
        val former = former(OrderContainer.Favourites, places.keys)
        step(name, "addFavourites", { args(ids(channels)) }, if (isKept) null else ({ mine.removeFavourites(added, former) })) { mine.addFavourites(delivered(added), places) }
    }

    private suspend fun createGroup(name: String, called: String, members: List<Channel>): PersonalGroup {
        lateinit var group: PersonalGroup
        step(name, "createGroup", { args(JsonPrimitive(group.id), JsonPrimitive(called), ids(members)) }) {
            mine.createGroup(called, position = null, delivered(members)).also { group = it.group }.result
        }
        return group
    }

    private suspend fun move(name: String, container: OrderContainer, channels: List<Channel>, after: Channel?, before: Channel?) {
        val own: Map<ListItem, String?> = assertNotNull(tv.lists.placesBetween(viewer, container, channels, after, before), name)
        val given = mine.positions(container)
        val places = own + (lines(own.keys.filterIsInstance<Channel>()) - own.keys).filter { it in given }.associateWith { null }
        val former = former(container, places.keys)
        step(name, "moveChannels", { args(JsonPrimitive(container.encode()), ids(channels), id(after), id(before)) }, { mine.place(container, former) }) { mine.place(container, places) }
    }

    private suspend fun moveGroups(name: String, groups: List<ListItem>, after: ListItem?, before: ListItem?) {
        val places = assertNotNull(tv.lists.placesBetween(viewer, OrderContainer.Groups, groups, after, before), name)
        val former = former(OrderContainer.Groups, places.keys)
        step(name, "moveGroups", { args(ids(groups), id(after), id(before)) }, { mine.place(OrderContainer.Groups, former) }) { mine.place(OrderContainer.Groups, places) }
    }

    private suspend fun lines(channels: List<Channel>): List<Channel> = tv.lists.variantsOf(viewer, channels).let { lines -> channels.flatMap { lines[it] ?: listOf(it) } }

    private suspend fun delivered(channels: List<Channel>): List<Delivered<Channel>> = tv.lists.delivered(channels).let { delivered -> channels.map(delivered::getValue) }

    private suspend fun former(container: OrderContainer, items: Collection<ListItem>): Map<ListItem, String?> = mine.positions(container).let { given -> items.associateWith { given[it]?.key } }

    // --- what they write

    /** Makes a gesture, then takes it back when [undo] does: [call] is that of [ListGestures] and of the site, with its [arguments]. */
    private suspend fun step(name: String, call: String, arguments: () -> JsonArray, undo: (suspend () -> HlcResult)? = null, gesture: suspend () -> HlcResult) {
        gesture().issued()
        val written = written()
        val undone = undo?.let {
            it().issued()
            written()
        }
        steps += buildJsonObject {
            put("name", name)
            put("call", call)
            put("arguments", arguments())
            put("records", written)
            put("undo", undone ?: JsonNull)
        }
    }

    /** What the last gesture wrote, but for the logo, which the app alone knows; the list is then made again and the time passes. */
    private suspend fun written(): JsonArray {
        val after = read()
        val new = SharedState((after.fields - before.fields.toSet()).filter { it.field != "delivered_logo" }, after.entries - before.entries.toSet(), isWhole = true)
        before = after
        clock.instant += 1.seconds
        tv.lists.compute(viewer)
        return new.toRecords()
    }

    private suspend fun read(): SharedState = SharedStateReader(tv.database, tv.secrets, SettingRegistry.ALL, io).read { }.first.also { tv.lists.compute(viewer) }

    // --- the same without the database

    private fun assertSameGestures(told: JsonObject) {
        var state = told.getValue("records").merged(OverlayState())
        val sources = state.sources().map { (id, source) -> indexedSource(id, source.createdAt, told.getValue("indexes").jsonObject.getValue(id).jsonObject) }
        told.getValue("gestures").jsonArray.map { it.jsonObject }.forEach { step ->
            val name = step.text("name")
            val made = assertNotNull(make(state, told.text("profile"), sources, step.text("call"), step.getValue("arguments").jsonArray), name)
            assertEquals(said(step.getValue("records")), said(made.changes), name)
            state = step.getValue("records").merged(state)
            val undo = step.getValue("undo")
            if (undo == JsonNull) return@forEach
            assertEquals(said(undo), said(made.undo), "$name, undone")
            state = undo.merged(state)
        }
    }

    private fun make(state: OverlayState, profile: String, sources: List<IndexedSource>, call: String, arguments: JsonArray): ListGesture? {
        val gestures = ListGestures(state, profile, sources)
        val playlists = PlaylistGestures(state, profile, sources)
        fun text(at: Int) = arguments[at].jsonPrimitive.contentOrNull
        fun all(at: Int) = arguments[at].jsonArray.map { it.jsonPrimitive.content }
        fun channel(id: String) = ListItem.decode(id) as Channel
        fun group(id: String) = OrderContainer.decode(id)!!
        fun own(at: Int) = group(text(at)!!) as PersonalGroup
        return when (call) {
            "hide" -> gestures.hide(all(0).map { ListItem.decode(it)!! })
            "show" -> gestures.show(all(0).map { ListItem.decode(it)!! })
            "addFavourites" -> gestures.addFavourites(all(0).map(::channel))
            "removeFavourites" -> gestures.removeFavourites(all(0).map(::channel))
            "createGroup" -> gestures.createGroup(PersonalGroup(text(0)!!), text(1)!!, all(2).map(::channel))
            "renameGroup" -> when (val its = group(text(0)!!)) {
                is ProviderGroup -> gestures.renameProviderGroup(its, text(1))
                else -> gestures.renameGroup(its as PersonalGroup, text(1)!!)
            }
            "deleteGroup" -> gestures.deleteGroup(own(0))
            "addToGroup" -> gestures.addToGroup(own(0), all(1).map(::channel))
            "removeFromGroup" -> gestures.removeFromGroup(own(0), all(1).map(::channel))
            "moveChannels" -> gestures.moveChannels(group(text(0)!!), all(1).map(::channel), text(2)?.let(::channel), text(3)?.let(::channel))
            "moveGroups" -> gestures.moveGroups(all(0).map(::group), text(1)?.let(::group), text(2)?.let(::group))
            "renameChannel" -> gestures.renameChannel(channel(text(0)!!), text(1))
            "createPlaylist" -> playlists.create(text(0)!!, text(1)!!, all(2).map(::channel))
            "renamePlaylist" -> playlists.rename(text(0)!!, text(1)!!)
            "numberPlaylist" -> playlists.setFirstNumber(text(0)!!, arguments[1].jsonPrimitive.int)
            "movePlaylist" -> playlists.move(text(0)!!, text(1), text(2))
            "deletePlaylist" -> playlists.delete(text(0)!!)
            "addToPlaylist" -> playlists.add(text(0)!!, all(1).map(::channel))
            "removeFromPlaylist" -> playlists.remove(text(0)!!, all(1).map(::channel))
            "moveInPlaylist" -> playlists.moveChannels(text(0)!!, all(1).map(::channel), text(2)?.let(::channel), text(3)?.let(::channel))
            else -> error("No such gesture")
        }
    }

    private fun JsonObject.text(name: String): String = getValue(name).jsonPrimitive.content

    private fun JsonElement.merged(state: OverlayState): OverlayState = ReceivedRecords.of(jsonArray).let { state.mergedWith(it.fields, it.entries) }

    /** One text per thing written, whatever their order. */
    private fun said(records: JsonElement): List<String> = ReceivedRecords.of(records.jsonArray).let { received ->
        received.fields.map { it.recordId.said(it.field, it.value) } + received.entries.map { it.recordId.said(it.element, it.removedAtMillis == null) }.distinct()
    }.sorted()

    private fun said(changes: List<RecordChange>): List<String> = changes.map {
        when (it) {
            is RecordChange.Field -> it.recordId.said(it.field, it.value)
            is RecordChange.Element -> it.recordId.said(it.element, it.isIn)
        }
    }.sorted()

    private fun String.said(key: String, value: Any) = "$this | $key | ${(value as? OverlayValue.Text)?.value ?: value}"

    // --- what they are made on

    private suspend fun refresh(source: String, groups: List<ReadCategory>, channels: List<ReadChannel>) {
        ChannelStore(tv.database, tv.secrets, io).replaceCache(source, groups, channels)
        ChannelClassifier(tv.database, DeviceSettingStore(tv.database, clock), io).classifyDue()
    }

    private fun of(key: String, source: String = first) = Channel(source, key)

    private fun args(vararg all: JsonElement) = JsonArray(all.asList())

    private fun ids(vararg items: Any) = ids(items.asList())

    private fun ids(items: List<Any>) = JsonArray(items.map(::id))

    private fun id(item: Any?): JsonElement = when (item) {
        null -> JsonNull
        is ListItem -> JsonPrimitive(item.encode())
        else -> JsonPrimitive((item as OrderContainer).encode())
    }

    private companion object {
        val GROUPS = listOf(ReadCategory("news", "News", 0), ReadCategory("sport", "Sport", 1))

        fun channel(key: String, name: String, group: String) = ReadChannel(key, name, groupKey = group, stream = StreamRef.ProviderId(key))

        val CHANNELS = listOf(
            // The qualities of one channel, the best of them not the first delivered.
            channel("one-hd", "FR: FICTIVE ONE HD", "news"),
            channel("one-fhd", "FR: FICTIVE ONE FHD", "news"),
            channel("one-sd", "FR: FICTIVE ONE SD", "news"),
            channel("plain", "Elsewhere", "news"),
            channel("two", "FR: Fictive Two", "news"),
            channel("three", "FR: Fictive Three", "news"),
            channel("b-arg", "|ARG| Beta", "sport"),
            channel("es", "ES: Fictive Madrid", "sport"),
            channel("rugby", "FR: Fictive Rugby", "sport"),
            channel("golf", "FR: Fictive Golf", "sport"),
        )

        val OTHERS = listOf(channel("b1", "BE: Fictive Bee", "mix"), channel("b2", "FR: Fictive Cee", "mix"))
    }
}
