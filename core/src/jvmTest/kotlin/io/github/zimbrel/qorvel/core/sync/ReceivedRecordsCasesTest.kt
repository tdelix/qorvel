package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlaySetEntry
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** What is read of records against the cases that every reader has to give the same answer to, spec/sync/records-v1.json. */
class ReceivedRecordsCasesTest {
    private val cases = Json.parseToJsonElement(File(System.getProperty("qorvel.record.cases")).readText()).jsonObject.getValue("cases").jsonArray.map { it.jsonObject }

    @Test
    fun eachCaseIsReadAsItSays() {
        assertEquals(75, cases.size)
        // Every one that differs at once.
        val differing = cases.mapNotNull { case ->
            val read = ReceivedRecords.of(Json.parseToJsonElement(case.text("records")).jsonArray)
            val expected = case.all("fields") { it.field() } to case.all("entries") { it.entry() }
            "${case.text("name")}: ${read.fields} ${read.entries}".takeIf { read.fields to read.entries != expected }
        }
        assertEquals(emptyList(), differing)
    }

    private fun JsonObject.text(name: String) = getValue(name).jsonPrimitive.content

    private fun <T> JsonObject.all(name: String, read: (JsonObject) -> T) = (getValue(name) as JsonArray).map { read(it.jsonObject) }

    private fun JsonObject.clock(name: String) = checkNotNull(Hlc.decode(text(name)))

    private fun JsonObject.field(): OverlayField {
        val value = getValue("value").jsonPrimitive
        val read = if (value == JsonNull) OverlayValue.Cleared else if (value.isString) OverlayValue.Text(value.content) else OverlayValue.Integer(value.long)
        return OverlayField(text("record"), text("field"), read, clock("clock"))
    }

    private fun JsonObject.entry() =
        OverlaySetEntry(text("record"), text("element"), clock("tag"), getValue("removedAt").jsonPrimitive.takeIf { it != JsonNull }?.long)
}
