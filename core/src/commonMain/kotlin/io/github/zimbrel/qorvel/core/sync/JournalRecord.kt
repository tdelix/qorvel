package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.crypto.DevicePairStore
import io.github.zimbrel.qorvel.core.crypto.MAX_INTEGER
import io.github.zimbrel.qorvel.core.crypto.asInteger
import io.github.zimbrel.qorvel.core.crypto.asText
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.OverlaySetEntry
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.SECRET_PREFIX
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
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

    /** The same, what each record says by itself. */
    fun byRecord(): List<ReceivedRecords> {
        val (fields, entries) = fields.groupBy { it.recordId } to entries.groupBy { it.recordId }
        return (fields.keys + entries.keys).map { ReceivedRecords(fields[it].orEmpty(), entries[it].orEmpty()) }
    }

    companion object {
        /**
         * Those of [records] this version can read. An object of neither form is left out, as every reader does, and so are a clock value that leaves none
         * after it, which no clock gives, and what bears the name under which this device keeps its own keys, beside the secrets of the sources.
         */
        fun of(records: JsonArray): ReceivedRecords {
            val objects = records.filterIsInstance<JsonObject>()
            return ReceivedRecords(
                objects.mapNotNull { it.toField() }.filter { it.hlc < NO_LATER && OverlayRecord.decode(it.recordId) != KEYS_OF_THIS_DEVICE },
                objects.mapNotNull { it.toEntry() }.filter { it.latestClock() < NO_LATER && OverlayRecord.decode(it.recordId) != KEYS_OF_THIS_DEVICE },
            )
        }

        private val NO_LATER = Hlc(Hlc.MAX_PHYSICAL_MILLIS, 0, "")
        private val KEYS_OF_THIS_DEVICE = SharedRecord.Source(DevicePairStore.OWNER)
    }
}

/** An integer that a browser would read as another one is no value, nor is any integer a secret: only a text is encrypted. */
private fun JsonObject.toField(): OverlayField? {
    val value = when (val value = this["value"] as? JsonPrimitive ?: return null) {
        JsonNull -> OverlayValue.Cleared
        else -> if (value.isString) OverlayValue.Text(value.content) else OverlayValue.Integer(value.content.toLongOrNull()?.takeIf { it in -MAX_INTEGER..MAX_INTEGER } ?: return null)
    }
    val field = this["field"].asText() ?: return null
    if (value is OverlayValue.Integer && field.startsWith(SECRET_PREFIX)) return null
    return OverlayField(this["record"].asText() ?: return null, field, value, this["clock"].asText()?.let(Hlc::decode) ?: return null)
}

private fun JsonObject.toEntry(): OverlaySetEntry? {
    val removedAt = when (val value = this["removedAt"]) {
        null -> return null
        JsonNull -> null
        else -> value.asInteger()?.takeIf { it <= Hlc.MAX_PHYSICAL_MILLIS } ?: return null
    }
    return OverlaySetEntry(this["record"].asText() ?: return null, this["element"].asText() ?: return null, this["tag"].asText()?.let(Hlc::decode) ?: return null, removedAt)
}
