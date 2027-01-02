package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.ChannelClassifier
import io.github.zimbrel.qorvel.core.db.ChannelStore
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.replaceCache
import io.github.zimbrel.qorvel.core.overlay.GROUP_MODE
import io.github.zimbrel.qorvel.core.overlay.IndexedSource
import io.github.zimbrel.qorvel.core.overlay.OverlayState
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.RANKING
import io.github.zimbrel.qorvel.core.overlay.listOf
import io.github.zimbrel.qorvel.core.settings.ProfileSettings
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.StreamRef
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * What the site writes for each gesture (spec/sync/site-gestures-v1.json), as a device that receives it has it: the list the site shows, and that of a device that
 * received the same gesture from the app (gestures-v1.json). Fictive values only.
 */
class SiteGesturesTest : SyncBench() {
    private val ofApp = read("qorvel.gesture.case")
    private val ofSite = read("qorvel.site.gesture.case")
    private val profile = ofApp.getValue("profile").jsonPrimitive.content
    private var sources: List<IndexedSource>
    private var state = OverlayState()

    init {
        merge(ofApp.getValue("records"))
        sources = state.sources().map { (id, source) -> indexedSource(id, source.createdAt, ofApp.getValue("indexes").jsonObject.getValue(id).jsonObject) }
    }

    @Test
    fun theAppHasTheListOfTheSiteAfterEachGesture() = scope.runTest {
        tv = JournalBench.launch(driver(), clock, io)
        phone = JournalBench.launch(driver(), clock, io, PHONE, "Phone")
        listOf(tv, phone).forEach { device ->
            device.hear(ofApp.getValue("records"))
            sources.forEach { device.refresh(it) }
        }
        val (fromSite, fromApp) = listOf(ofSite, ofApp).map { told -> told.getValue("gestures").jsonArray.map { it.jsonObject } }
        assertEquals(fromApp.map { it.getValue("name") }, fromSite.map { it.getValue("name") })
        var former = assertSame("before any").asText()
        fromSite.zip(fromApp).forEach { (its, same) ->
            val name = its.getValue("name").jsonPrimitive.content
            val before = former
            take(its.getValue("records"), same.getValue("records"))
            former = assertSame(name).asText()
            if (its.getValue("undo") == JsonNull) return@forEach
            assertNotEquals(before, former, "$name changes nothing")
            take(its.getValue("undo"), same.getValue("undo"))
            former = assertSame("$name, undone").asText()
            assertEquals(before, former, "$name, undone")
        }
    }

    /** The gestures made in the list of one source, those of a child among them: that list, and that of the other source, are the same everywhere. */
    @Test
    fun theAppHasTheListsOfTheSiteAfterEachGestureInOneOfThem() = assertSameLists("ofSource")

    @Test
    fun theAppHasTheListOfTheSiteAfterEachGestureInTheOnlyOne() = assertSameLists("ofOnlySource")

    private fun assertSameLists(key: String) = scope.runTest {
        val told = ofApp.getValue(key).jsonObject
        tv = JournalBench.launch(driver(), clock, io)
        phone = JournalBench.launch(driver(), clock, io, PHONE, "Phone")
        listOf(tv, phone).forEach { device ->
            device.hear(ofApp.getValue("records"))
            device.hear(told.getValue("records"))
        }
        merge(told.getValue("records"))
        sources = sources.filter { it.id in state.sources() }
        listOf(tv, phone).forEach { device -> sources.forEach { device.refresh(it) } }
        val fromApp = told.getValue("gestures").jsonArray.map { it.jsonObject }
        val fromSite = ofSite.getValue(key).jsonArray.map { it.jsonObject }
        assertEquals(fromApp.map { it.getValue("name") }, fromSite.map { it.getValue("name") })
        fromSite.zip(fromApp).forEach { (its, same) ->
            val name = its.getValue("name").jsonPrimitive.content
            val whose = same["profile"]?.jsonPrimitive?.content ?: profile
            suspend fun shown(name: String) = sources.map { assertSame(name, whose, it.id).asText() to assertSameLayout(name, whose, it.id) }
            val before = shown("before $name")
            take(its.getValue("records"), same.getValue("records"))
            val after = shown(name)
            if (its.getValue("undo") == JsonNull) return@forEach
            assertNotEquals(before, after, "$name changes nothing")
            take(its.getValue("undo"), same.getValue("undo"))
            assertEquals(before, shown("$name, undone"), "$name, undone")
        }
    }

    private suspend fun take(fromSite: JsonElement, fromApp: JsonElement) {
        merge(fromSite)
        tv.hear(fromSite)
        phone.hear(fromApp)
    }

    private suspend fun assertSame(name: String, profile: String = this.profile, source: String? = null): JsonObject {
        val shown = tv.shownTo(profile, source)
        assertEquals(state.listOf(profile, sources, source).told().asText(), shown.asText(), "$name, on the site")
        assertEquals(phone.shownTo(profile, source).asText(), shown.asText(), "$name, made on the app")
        return shown
    }

    private suspend fun assertSameLayout(name: String, profile: String, source: String): List<String?> {
        val (tv, phone) = listOf(tv, phone).map { device -> device.editor.profile(profile).inListOf(source).layout().let { listOf(it.ranking?.code, it.groupMode?.code) } }
        assertEquals(ProfileSettings(state, profile, source).chosen.let { its -> listOf(RANKING, GROUP_MODE).map { (its.getValue(it) as? OverlayValue.Text)?.value } }, tv, "$name, on the site")
        assertEquals(phone, tv, "$name, made on the app")
        return tv
    }

    private fun merge(records: JsonElement) {
        state = ReceivedRecords.of(records.jsonArray).let { state.mergedWith(it.fields, it.entries) }
    }

    private suspend fun JournalBench.hear(records: JsonElement) = assertTrue(receiver.receive(ReceivedRecords.of(records.jsonArray)))

    /** As it reads them from the provider. */
    private suspend fun JournalBench.refresh(source: IndexedSource) {
        val channels = source.channels.sortedBy { it.delivered.order }.map { ReadChannel(it.delivered.key, it.name, groupKey = it.delivered.groupKey, stream = StreamRef.ProviderId(it.delivered.key)) }
        ChannelStore(database, secrets, io).replaceCache(source.id, source.groups.sortedBy { it.order }.map { ReadCategory(it.key, it.name, it.order.toInt()) }, channels)
        ChannelClassifier(database, DeviceSettingStore(database, clock), io).classifyDue()
    }

    private fun read(property: String): JsonObject = Json.parseToJsonElement(File(System.getProperty(property)).readText()).jsonObject
}
