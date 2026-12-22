package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlaySetEntry
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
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
