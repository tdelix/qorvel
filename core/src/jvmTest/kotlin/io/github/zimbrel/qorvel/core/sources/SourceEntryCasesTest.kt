package io.github.zimbrel.qorvel.core.sources

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** What is typed against the cases that the site has to give the same answer to, spec/sync/source-entry-v1.json. */
class SourceEntryCasesTest {
    private val cases = Json.parseToJsonElement(File(System.getProperty("qorvel.entry.cases")).readText()).jsonObject.getValue("cases").jsonArray.map { it.jsonObject }

    @Test
    fun eachEntryIsTakenAsItsCaseSays() {
        assertEquals(CASES, cases.size)
        // Every one that differs at once.
        val differing = cases.mapNotNull { case ->
            val entry = case.getValue("entry").jsonObject.entry()
            val expected = case["refused"]?.let { "refused ${it.jsonPrimitive.content}" }
                ?: case["tries"]?.let { addresses -> "tries ${addresses.jsonArray.map { it.jsonPrimitive.content }}" }
                ?: case.getValue("opens").jsonObject.kept()
            val taken = taken { if (entry is SourceEntry.M3u) entry.resolveAsList() else entry.resolve() }
            // A list is told to be an account or not only when it can be kept.
            val account = if (entry is SourceEntry.M3u && "opens" in case) taken(entry::resolve) else null
            val expectedAccount = if (account == null) null else (case["account"] ?: case.getValue("opens")).jsonObject.kept()
            "${case.text("name")}: $taken, $account".takeIf { taken != expected || account != expectedAccount }
        }
        assertEquals(emptyList(), differing)
    }

    private fun taken(resolve: () -> ResolvedEntry): String = try {
        val resolved = resolve()
        val address = resolved.addresses.singleOrNull()
        if (address == null) {
            "tries ${resolved.addresses.map { it.url }}"
        } else {
            kept(resolved.secrets.type.name, address.url, resolved.secrets.fields().mapKeys { it.key.fieldName })
        }
    } catch (e: InvalidEntry) {
        "refused " + when (e.error) {
            EntryError.MISSING -> "missing"
            EntryError.ADDRESS -> "address"
            EntryError.MAC -> "mac"
            EntryError.CREDENTIAL_IN_ADDRESS -> "credential"
        }
    }

    private fun JsonObject.kept() = kept(text("type"), text("address"), getValue("secrets").jsonObject.mapValues { it.value.jsonPrimitive.content })

    private fun kept(type: String, address: String, secrets: Map<String, String>) = "$type $address ${secrets.toSortedMap()}"

    private fun JsonObject.entry(): SourceEntry = when (val type = text("type")) {
        "M3U" -> SourceEntry.M3u(text("url"))
        "XTREAM" -> SourceEntry.Xtream(text("server"), text("username"), text("password"))
        "STALKER" -> SourceEntry.Stalker(text("portal"), text("mac"), text("serialNumber"))
        else -> error("no such type: $type")
    }

    private fun JsonObject.text(name: String) = getValue(name).jsonPrimitive.content

    private companion object {
        const val CASES = 57
    }
}
