package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.crypto.MAX_INTEGER
import io.github.zimbrel.qorvel.core.crypto.asInteger
import io.github.zimbrel.qorvel.core.crypto.asText
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlaySetEntry
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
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

/** What entries hold, in clear. */
internal class JournalRecords(val fields: List<OverlayField>, val elements: List<OverlaySetEntry>) {
    /** The latest clock value in them, null when they hold nothing. */
    val latest: Hlc? get() = (fields.map { it.hlc } + elements.map { it.latestClock() }).maxOrNull()

    companion object {
        /** The records of [entries]. An object of neither form is left out, and so is a clock value that leaves none after it, which no clock gives. */
        fun of(entries: List<JsonArray>): JournalRecords {
            val records = entries.flatten().mapNotNull { it as? JsonObject }
            return JournalRecords(
                records.mapNotNull { it.toField() }.filter { it.hlc < NO_LATER },
                records.mapNotNull { it.toElement() }.filter { it.latestClock() < NO_LATER },
            )
        }

        private val NO_LATER = Hlc(Hlc.MAX_PHYSICAL_MILLIS, 0, "")
    }
}

private fun JsonObject.toField(): OverlayField? = OverlayField(
    this["record"].asText() ?: return null,
    this["field"].asText() ?: return null,
    this["value"].toValue() ?: return null,
    this["clock"].asText()?.let(Hlc::decode) ?: return null,
)

private fun JsonObject.toElement(): OverlaySetEntry? {
    val removedAt = this["removedAt"]
    val removedAtMillis = removedAt.asInteger()?.takeIf { it <= Hlc.MAX_PHYSICAL_MILLIS }
    // Unread, a removal would let the element come back.
    if (removedAtMillis == null && removedAt != JsonNull) return null
    return OverlaySetEntry(
        this["record"].asText() ?: return null,
        this["element"].asText() ?: return null,
        this["tag"].asText()?.let(Hlc::decode) ?: return null,
        removedAtMillis,
    )
}

/** Null for what is no value, such as an integer that a browser would read as another one. */
private fun JsonElement?.toValue(): OverlayValue? = when {
    this == JsonNull -> OverlayValue.Cleared
    this !is JsonPrimitive -> null
    isString -> OverlayValue.Text(content)
    else -> content.toLongOrNull()?.takeIf { it in -MAX_INTEGER..MAX_INTEGER }?.let(OverlayValue::Integer)
}
