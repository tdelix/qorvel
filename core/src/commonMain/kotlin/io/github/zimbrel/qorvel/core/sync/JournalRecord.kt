package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.crypto.asInteger
import io.github.zimbrel.qorvel.core.crypto.asText
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlaySetEntry
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// The records of an entry of the journal, as spec/sync/records-v1.md writes them.

/** A field in clear, as an entry encrypts it whole. */
internal fun OverlayField.toJson(): JsonObject = buildJsonObject {
    put("record", recordId)
    put("field", field)
    put(
        "value",
        when (val value = value) {
            is OverlayValue.Text -> JsonPrimitive(value.value)
            is OverlayValue.Integer -> JsonPrimitive(value.value)
            OverlayValue.Cleared -> JsonNull
            is OverlayValue.Sealed -> error("Encrypted for this device alone")
        },
    )
    put("clock", hlc.encode())
}

internal fun OverlaySetEntry.toJson(): JsonObject = buildJsonObject {
    put("record", recordId)
    put("element", element)
    put("tag", tag.encode())
    put("removedAt", removedAtMillis?.let(::JsonPrimitive) ?: JsonNull)
}

/** What records say, whoever they come from: fields in clear and additions to sets. */
internal class ReceivedRecords(val fields: List<OverlayField>, val entries: List<OverlaySetEntry>) {
    /** The clock value to go on from, null when they say nothing. */
    val latest: Hlc? get() = (fields.map { it.hlc } + entries.map { it.latestClock() }).maxOrNull()

    companion object {
        /** Those of [records] this version can read. An object of neither form is left out, as every reader does. */
        fun of(records: JsonArray): ReceivedRecords {
            val objects = records.filterIsInstance<JsonObject>()
            return ReceivedRecords(objects.mapNotNull { it.toField() }, objects.mapNotNull { it.toEntry() })
        }
    }
}

private fun JsonObject.toField(): OverlayField? {
    val value = when (val value = this["value"] as? JsonPrimitive ?: return null) {
        JsonNull -> OverlayValue.Cleared
        else -> if (value.isString) OverlayValue.Text(value.content) else OverlayValue.Integer(value.content.toLongOrNull() ?: return null)
    }
    return OverlayField(this["record"].asText() ?: return null, this["field"].asText() ?: return null, value, this["clock"].asText()?.let(Hlc::decode) ?: return null)
}

private fun JsonObject.toEntry(): OverlaySetEntry? {
    val removedAt = when (val value = this["removedAt"]) {
        null -> return null
        JsonNull -> null
        else -> value.asInteger()?.takeIf { it <= Hlc.MAX_PHYSICAL_MILLIS } ?: return null
    }
    return OverlaySetEntry(this["record"].asText() ?: return null, this["element"].asText() ?: return null, this["tag"].asText()?.let(Hlc::decode) ?: return null, removedAt)
}
