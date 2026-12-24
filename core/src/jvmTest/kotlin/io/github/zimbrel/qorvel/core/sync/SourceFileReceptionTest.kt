package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

internal const val SITE = "c2a4f6e8-1b3d-4f50-8a7c-9e0d1c2b3a49"

/** What the site tells of a source it adds: [access] or none, and [importer], the television it chose, or none. */
internal fun addedSource(id: String, atMillis: Long, access: String? = null, importer: String? = null): List<OverlayField> = fieldsOf(
    SharedRecord.Source(id), atMillis,
    mapOf(
        "name" to OverlayValue.Text("Added"), "stream_format" to OverlayValue.Cleared, "offset_minutes" to OverlayValue.Integer(0),
        "refresh_interval_ms" to OverlayValue.Integer(86_400_000), "max_connections" to OverlayValue.Cleared, "created_at" to OverlayValue.Integer(atMillis),
    ) + listOfNotNull(access?.let { "access" to OverlayValue.Text(it) }, importer?.let { "importer" to OverlayValue.Text(it) }),
)

internal fun fieldsOf(record: SharedRecord, atMillis: Long, fields: Map<String, OverlayValue>): List<OverlayField> =
    fields.entries.mapIndexed { index, (field, value) -> OverlayField(record.encode(), field, value, Hlc(atMillis, index, SITE)) }

/** A source without an address, whose list is a file. Fictive values only. */
class SourceFileReceptionTest : SyncBench() {
    private val at get() = clock.instant.toEpochMilliseconds()

    private fun file(id: String = "0".repeat(32)) = fieldsOf(
        SharedRecord.SourceFile(SOURCE), at,
        mapOf(
            "attachment_id" to OverlayValue.Text(id), "attachment_key" to OverlayValue.Text("AAAA"), "attachment_sha256" to OverlayValue.Text("AAAA"),
            "attachment_size" to OverlayValue.Integer(10), "attachment_raw_size" to OverlayValue.Integer(10),
        ),
    )

    private suspend fun JournalBench.hears(fields: List<OverlayField>) = check(receiver.receive(ReceivedRecords(fields, emptyList())))

    @Test
    fun aSourceIsThereOnceItsFileIsToldInAnyOrder() = test {
        val source = addedSource(SOURCE, at)
        tv.hears(source)
        assertNull(tv.rows.get(SOURCE), "neither an address nor a file")
        tv.hears(file())
        phone.hears(file())
        assertNull(phone.rows.get(SOURCE))
        phone.hears(source)
        listOf(tv, phone).forEach { device ->
            val added = device.rows.get(SOURCE)!!
            assertEquals(listOf(SourceType.M3U, "Added", null, null), listOf(added.type, added.name, added.host, added.last_refreshed_at))
        }
    }

    @Test
    fun aPartOfAFileMakesNoSource() = test {
        tv.hears(addedSource(SOURCE, at) + file().filter { it.field != "attachment_key" })
        assertNull(tv.rows.get(SOURCE))
    }

    /** It has no secret to miss: what changes of it here is for the others all the same. */
    @Test
    fun aNameGivenHereIsTold() = test {
        tv.hears(addedSource(SOURCE, at) + file())
        tv.registry.update(SOURCE, "Mine", null, null)
        assertEquals(OverlayValue.Text("Mine"), tv.told().of(SharedRecord.Source(SOURCE).encode())["name"]?.value)
    }

    private companion object {
        const val SOURCE = "5d0f6a1e-9b1c-4a73-8f35-2c7d8e9fa0b1"
    }
}
