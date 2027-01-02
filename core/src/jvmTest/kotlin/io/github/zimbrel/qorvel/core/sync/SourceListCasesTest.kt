package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.crypto.Libsodium
import io.github.zimbrel.qorvel.core.db.ChannelStore
import io.github.zimbrel.qorvel.core.db.EffectiveListStore
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.db.replaceCache
import io.github.zimbrel.qorvel.core.db.updateClassification
import io.github.zimbrel.qorvel.core.overlay.ChildAccess
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.DeliveredChannel
import io.github.zimbrel.qorvel.core.overlay.DeliveredSource
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.ListArrangement
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlaySetEntry
import io.github.zimbrel.qorvel.core.overlay.OverlayState
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.StreamRef
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import java.io.File
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/** What a device keeps of the cases of `spec/sync/merge-v1.json` on one source alone and on the sources of a child, as it receives them in one order or another: it deletes and moves, and reads the same. */
class SourceListCasesTest {
    private val cases = Json.parseToJsonElement(File(System.getProperty("qorvel.merge.cases")).readText()).jsonObject

    @Test
    fun aChildIsShownASourceAsToldThereWhateverTheOrder() = each("child_sources") { case, io ->
        val batches = batchesOfAnswers(case)
        received(batches, isChild = true, io) { state, order ->
            val access = state.childSources().accessOf("P", case.text("source"), before = null, isListPerSource = true)
            assertEquals(case.getValue("shown").jsonPrimitive.boolean, access == ChildAccess.SHOWN, "${case.text("name")}, $order: $access")
        }
    }

    /** Up to the list that is read, made again after each batch. */
    @Test
    fun theListOfASourceIsShownToAChildAsToldThere() = each("child_sources") { case, io ->
        val source = case.text("source")
        val batches = batchesOfAnswers(case)
        listOf(batches, batches.reversed()).forEach { order ->
            inMemoryDriver().use { driver ->
                val device = JournalBench.launch(driver, SettableClock(), io)
                val lists = EffectiveListStore(device.database, device.secrets, io, isListPerSource = true)
                device.receiver.receive(ReceivedRecords(profile(isChild = true), emptyList()))
                device.database.sourceQueries.insert(source, SourceType.M3U, source, null, "http", "", null, 0, 1)
                ChannelStore(device.database, device.secrets, io).replaceCache(source, channels = listOf(ReadChannel("one", "One", stream = StreamRef.ProviderId("1"))))
                order.forEach { batch ->
                    device.receiver.receive(batch)
                    check(lists.compute("P", source))
                }
                val shown = checkNotNull(lists.read("P", ListGrouping.PROVIDER, sourceId = source)).groups.flatMap { it.channels }
                assertEquals(case.getValue("shown").jsonPrimitive.boolean, shown.isNotEmpty(), "${case.text("name")}, ${if (order === batches) "as told" else "the other way round"}")
            }
        }
    }

    @Test
    fun theCountriesOfOneSourceAreThoseToldThereWhateverTheOrder() = each("lists") { case, io ->
        val isChild = case.getValue("child").jsonPrimitive.boolean
        val household = case.getValue("sources").jsonArray.map { it.jsonPrimitive.content }
        val batches = case.getValue("batches").jsonArray.map { batch ->
            ReceivedRecords(batch.jsonObject.getValue("fields").jsonArray.map { field(it.jsonArray) }, batch.jsonObject.getValue("entries").jsonArray.map { entry(it.jsonArray) })
        }
        received(batches, isChild, io) { state, order ->
            case.getValue("expected").jsonObject.forEach { (sourceId, expected) ->
                val overlay = state.listOverlay("P", parts = state.partsOf("P", isChild, sourceId, isAlone = household.size == 1))
                val source = DeliveredSource(sourceId, 1_000, emptyMap(), listOf(DeliveredChannel("fr", null, 0, "FR", "news"), DeliveredChannel("be", null, 1, "BE", "sport")))
                val groups = ListArrangement(listOf(source), overlay).arrange(overlay).groups
                val countries = groups.filter { it.grouping == ListGrouping.COUNTRY && it.channels.isNotEmpty() }.map { (it.container as Country).code }
                assertEquals(expected.jsonObject.getValue("country").jsonArray.map { it.jsonPrimitive.content }, countries, "${case.text("name")}, in $sourceId, $order")
            }
        }
    }

    /** The list that the device keeps, and not only what [ListArrangement] makes of what it has. */
    @Test
    fun theListKeptOfOneSourceIsAsToldThere() = each("lists") { case, io ->
        val isChild = case.getValue("child").jsonPrimitive.boolean
        val household = case.getValue("sources").jsonArray.map { it.jsonPrimitive.content }
        val batches = case.getValue("batches").jsonArray.map { batch ->
            ReceivedRecords(batch.jsonObject.getValue("fields").jsonArray.map { field(it.jsonArray) }, batch.jsonObject.getValue("entries").jsonArray.map { entry(it.jsonArray) })
        }
        inMemoryDriver().use { driver ->
            val device = JournalBench.launch(driver, SettableClock(), io)
            val lists = EffectiveListStore(device.database, device.secrets, io, isListPerSource = true)
            // A child is shown the lists of the sources that a parent allowed alone.
            val allowed = if (isChild) household.map { OverlayField("child_sources/P", "allowed/$it", OverlayValue.Integer(1), Hlc(1, 0, "a")) } else emptyList()
            device.receiver.receive(ReceivedRecords(profile(isChild) + allowed, emptyList()))
            household.forEachIndexed { rank, id ->
                device.database.sourceQueries.insert(id, SourceType.M3U, id, null, "http", "", null, rank.toLong(), 1)
                ChannelStore(device.database, device.secrets, io).replaceCache(id, channels = listOf("fr", "be").map { ReadChannel(it, it, stream = StreamRef.ProviderId(it)) })
                device.database.channelQueries.updateClassification("FR", null, "news", null, 0L, id, "fr")
                device.database.channelQueries.updateClassification("BE", null, "sport", null, 0L, id, "be")
                check(lists.compute("P", id))
            }
            batches.forEach { batch ->
                device.receiver.receive(batch)
                household.forEach { check(lists.compute("P", it)) }
            }
            case.getValue("expected").jsonObject.forEach { (sourceId, expected) ->
                val list = checkNotNull(lists.read("P", ListGrouping.COUNTRY, sourceId = sourceId))
                check(list.isCurrent)
                val told = "${case.text("name")}, in $sourceId"
                expected.jsonObject["country"]?.let { countries -> assertEquals(countries.jsonArray.map { it.jsonPrimitive.content }, list.groups.mapNotNull { (it.container as? Country)?.code }, told) }
                expected.jsonObject["user"]?.let { groups ->
                    val user = groups.jsonArray.map { it.jsonArray }.map { (name, channels) -> name.jsonPrimitive.content to channels.jsonArray.map { it.jsonPrimitive.content } }
                    assertEquals(user, list.groups.filter { it.container is PersonalGroup }.map { group -> group.name to group.channels.map { it.encode() } }, told)
                }
            }
        }
    }

    private fun batchesOfAnswers(case: JsonObject): List<ReceivedRecords> = case.getValue("batches").jsonArray.map { batch ->
        val (writes, deletions) = batch.jsonArray.map { it.jsonArray }.partition { it.size == 4 }
        ReceivedRecords(writes.map(::field), deletions.map { (set, id) -> OverlaySetEntry(set.jsonPrimitive.content, id.jsonPrimitive.content, Hlc(0, 0, ""), null) })
    }

    private fun profile(isChild: Boolean) =
        listOf("name" to OverlayValue.Text("Ada"), "is_child" to OverlayValue.Integer(if (isChild) 1 else 0), "created_at" to OverlayValue.Integer(1))
            .map { (field, value) -> OverlayField("profile/P", field, value, Hlc(1, 0, "a")) }

    private fun each(name: String, check: suspend (JsonObject, CoroutineDispatcher) -> Unit) = runTest {
        Libsodium.load()
        cases.getValue(name).jsonObject.getValue("cases").jsonArray.forEach { check(it.jsonObject, StandardTestDispatcher(testScheduler)) }
    }

    /** All of [batches] at once, then in [ORDERS] orders, those that follow one another together or not, each on a new device that has the profile already. */
    private suspend fun received(batches: List<ReceivedRecords>, isChild: Boolean, io: CoroutineDispatcher, assertThat: (OverlayState, String) -> Unit) {
        val random = Random(SEED)
        val all = batches.indices.toList()
        val orders = setOf(listOf(all), all.map(::listOf), all.reversed().map(::listOf)) +
            List(ORDERS) { all.shuffled(random).fold(emptyList<List<Int>>()) { parts, next -> if (parts.isEmpty() || random.nextBoolean()) parts.plusElement(listOf(next)) else parts.dropLast(1).plusElement(parts.last() + next) } }
        orders.forEach { order ->
            inMemoryDriver().use { driver ->
                val device = JournalBench.launch(driver, SettableClock(), io)
                device.receiver.receive(ReceivedRecords(profile(isChild), emptyList()))
                check(device.profiles.all().any { it.id == "P" && it.isChild == isChild })
                order.forEach { part -> device.receiver.receive(ReceivedRecords(part.flatMap { batches[it].fields }, part.flatMap { batches[it].entries })) }
                assertThat(device.state(), "$order")
            }
        }
    }

    private suspend fun JournalBench.state(): OverlayState {
        val fields = texts("SELECT DISTINCT record_id FROM overlay_field").flatMap { overlay.read(it).values }
        val entries = database.overlaySetQueries.selectAll().executeAsList().map { OverlaySetEntry(it.record_id, it.element, Hlc.decode(it.tag)!!, it.removed_at) }
        return OverlayState().mergedWith(fields, entries)
    }

    private fun JsonObject.text(name: String) = getValue(name).jsonPrimitive.content

    private fun clock(text: JsonElement) = Hlc.decode(text.jsonPrimitive.content)!!

    private fun field(written: JsonArray): OverlayField = written.let { (record, field, value, at) ->
        val said = value.jsonPrimitive
        val read = if (said == JsonNull) OverlayValue.Cleared else if (said.isString) OverlayValue.Text(said.content) else OverlayValue.Integer(said.long)
        OverlayField(record.jsonPrimitive.content, field.jsonPrimitive.content, read, clock(at))
    }

    private fun entry(written: JsonArray): OverlaySetEntry =
        written.let { (record, element, tag, removedAt) -> OverlaySetEntry(record.jsonPrimitive.content, element.jsonPrimitive.content, clock(tag), removedAt.jsonPrimitive.longOrNull) }

    private companion object {
        const val SEED = 34
        const val ORDERS = 24
    }
}
