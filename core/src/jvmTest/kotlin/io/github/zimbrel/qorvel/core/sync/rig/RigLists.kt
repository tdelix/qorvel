package io.github.zimbrel.qorvel.core.sync.rig

import io.github.zimbrel.qorvel.core.db.ChannelClassifier
import io.github.zimbrel.qorvel.core.db.ChannelStore
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.replaceCache
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.GroupCorrection
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.core.overlay.issued
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sources.StreamRef
import io.github.zimbrel.qorvel.core.sync.AttachmentStorage
import io.github.zimbrel.qorvel.core.sync.IndexOutcome
import io.github.zimbrel.qorvel.core.sync.JournalBench
import io.github.zimbrel.qorvel.core.sync.SourceIndexPublisher
import io.github.zimbrel.qorvel.core.sync.shownTo
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** The lists of the device of the rig: two fictive sources that it read and publishes, what it shows of them, and the gestures that the app makes. */
internal class RigLists(private val device: JournalBench, private val clock: SettableClock, private val attachments: AttachmentStorage) {
    /** Has the device read its sources, and publish them for whoever does not. */
    suspend fun addSources(): JsonObject {
        device.profiles.ensureDefault()
        val settings = DeviceSettingStore(device.database, clock)
        val publisher = SourceIndexPublisher(device.database, device.household, attachments, device.secrets, device.hlc, device.guard, clock, settings, Dispatchers.IO)
        val ids = SOURCES.map { (name, channels) ->
            val id = device.registry.add(name, SourceAddress("${name.lowercase()}.example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
            val read = channels.map { (key, name) -> ReadChannel(key, name, groupKey = "all", stream = StreamRef.ProviderId(key)) }
            ChannelStore(device.database, device.secrets, Dispatchers.IO).replaceCache(id, listOf(ReadCategory("all", "All of $name", 0)), read)
            id
        }
        ChannelClassifier(device.database, settings, Dispatchers.IO).classifyDue()
        ids.forEach { check(publisher.publish(it) == IndexOutcome.PUBLISHED) }
        return buildJsonObject {
            put("profile", device.profiles.current().id)
            put("sources", JsonArray(ids.map(::JsonPrimitive)))
        }
    }

    suspend fun shown(profile: String): JsonObject = device.shownTo(profile)

    suspend fun elements(record: String): JsonObject = buildJsonObject { put("elements", JsonArray(device.sets.read(record).sorted().map(::JsonPrimitive))) }

    suspend fun make(body: JsonObject): JsonObject {
        fun text(name: String) = body.getValue(name).jsonPrimitive.content
        val profile = device.editor.profile(text("profile"))
        val channels = body["channels"]?.jsonArray.orEmpty().map { it.jsonPrimitive.content.split('/', limit = 3) }.map { (_, source, key) -> Channel(source, key) }
        val delivered = channels.map { channel -> Delivered(channel, SOURCES.firstNotNullOf { (_, channels) -> channels[channel.key] }) }
        val result = when (text("does")) {
            "hide" -> profile.hide(delivered)
            "show" -> profile.show(channels)
            "addFavourites" -> profile.addFavourites(delivered)
            "removeFavourites" -> profile.removeFavourites(channels)
            "addMembers" -> profile.addMembers(PersonalGroup(text("group")), delivered)
            "removeMembers" -> profile.removeMembers(PersonalGroup(text("group")), channels)
            "renameGroup" -> profile.renameGroup(PersonalGroup(text("group")), text("name"))
            "renameChannel" -> profile.correctChannel(delivered.single(), GroupCorrection.Name(text("name")))
            else -> error("unknown gesture")
        }
        checkNotNull(result) { "refused" }.issued()
        return JsonObject(emptyMap())
    }

    private companion object {
        /** By name, the channels of each, by key: two qualities of one, and one that both sources have. */
        val SOURCES = listOf(
            "House" to mapOf("one-hd" to "FR: FICTIVE ONE HD", "one-fhd" to "FR: FICTIVE ONE FHD", "two" to "FR: FICTIVE TWO", "three" to "FR: FICTIVE THREE", "bee" to "BE: FICTIVE BEE"),
            "Cabin" to mapOf("two-too" to "FR: FICTIVE TWO", "four" to "FR: FICTIVE FOUR"),
        )
    }
}
