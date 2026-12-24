package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.overlay.DeliveredChannel
import io.github.zimbrel.qorvel.core.overlay.IndexedChannel
import io.github.zimbrel.qorvel.core.overlay.IndexedGroup
import io.github.zimbrel.qorvel.core.overlay.IndexedSource
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/** The source [id] as its published [index] tells it, read as whoever has no database does. */
internal fun indexedSource(id: String, createdAt: Long, index: JsonObject) = IndexedSource(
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
