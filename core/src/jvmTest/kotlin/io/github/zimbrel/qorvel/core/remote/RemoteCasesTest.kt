package io.github.zimbrel.qorvel.core.remote

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** The cases of spec/sync/remote-v1.json, which the site answers too: the files it writes are those that this device reads, for the same table. */
class RemoteCasesTest {

    private val told = Json.parseToJsonElement(File(checkNotNull(System.getProperty("qorvel.remote.cases"))).readText()).jsonObject

    private fun JsonObject.text(name: String) = getValue(name).jsonPrimitive.contentOrNull

    private val JsonObject.screen get() = text("context")?.let { id -> RemoteContext.entries.single { it.id == id } }

    private val JsonObject.press get() = KeyPress(getValue("key").jsonPrimitive.int, Gesture.valueOf(text("gesture")!!))

    @Test
    fun aFileOfTheSiteIsReadAndSaysWhatTheSiteShows() {
        for (case in told.getValue("cases").jsonArray.map { it.jsonObject }) {
            val name = case.text("name")
            val read = assertIs<MappingImport.Accepted>(RemoteMappingFile.decode(case.getValue("file").toString()), name)
            assertEquals(emptyList(), read.dropped, name)
            // This device leaves out a list of nothing.
            val nothing = listOf("overrides", "global").associateWith { JsonArray(emptyList()) }
            assertEquals(case.getValue("file").jsonObject.toMap(), nothing + Json.parseToJsonElement(RemoteMappingFile.encode(read.mapping)).jsonObject, name)
            for (cell in case.getValue("cells").jsonArray.map { it.jsonObject }) {
                val choices = choicesFor(cell.screen, cell.press)
                assertEquals(cell.text("action"), read.mapping.shown(cell.screen, cell.press)?.name, "$name: $cell")
                assertEquals(cell.getValue("protected").jsonPrimitive.boolean, choices.isEmpty(), "$name: $cell")
                cell["choices"]?.jsonArray?.let { its -> assertEquals(its.map { it.jsonPrimitive.contentOrNull }, choices.map { it?.name }, "$name: $cell") }
            }
        }
    }

    @Test
    fun whatTheGuardKeepsIsRefusedWithTheWholeFile() {
        for (setting in told.getValue("refused").jsonArray) {
            val refused = assertIs<MappingImport.Refused>(RemoteMappingFile.decode("""{"format": 1, "overrides": [$setting]}"""))
            assertIs<MappingFileError.Protected>(refused.error)
        }
    }
}
