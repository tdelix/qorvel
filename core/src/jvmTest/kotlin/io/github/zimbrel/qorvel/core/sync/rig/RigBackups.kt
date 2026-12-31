package io.github.zimbrel.qorvel.core.sync.rig

import io.github.zimbrel.qorvel.core.backup.ExportOutcome
import io.github.zimbrel.qorvel.core.backup.RestoreReading
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.sync.JournalBench
import io.github.zimbrel.qorvel.core.vault.DeviceDescription
import io.github.zimbrel.qorvel.core.vault.NewCodeReading
import java.nio.file.Path
import kotlin.uuid.Uuid
import kotlinx.coroutines.Dispatchers
import kotlinx.io.Buffer
import kotlinx.io.readByteArray
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The backups of [device] and its 24 words, as the app has them. */
internal class RigBackups(private val device: JournalBench, private val clock: SettableClock, private val folder: Path) {
    suspend fun export(): JsonObject {
        val file = Buffer()
        check(device.backup.export(file) is ExportOutcome.Done)
        return buildJsonObject { put("file", file.readByteArray().toHexString()) }
    }

    suspend fun import(file: String, words: String): JsonObject = buildJsonObject { put("outcome", device.backup.import(sourceOf(file), words).name) }

    /** Takes the vault back from [file] on a device that has nothing. */
    suspend fun restore(file: String, words: String): JsonObject {
        val newcomer = JournalBench.launch(deviceDriver(folder), clock, Dispatchers.IO, "${Uuid.random()}")
        return when (val read = newcomer.restore.read(sourceOf(file), words)) {
            is RestoreReading.Refused -> buildJsonObject { put("outcome", read.why.name) }
            is RestoreReading.WrongWords -> buildJsonObject { put("outcome", "WRONG_WORDS") }
            is RestoreReading.Found -> read.vault.use { found ->
                val outcome = found.restore(DeviceDescription("Newcomer", "android-tv"))
                buildJsonObject {
                    put("outcome", outcome.name)
                    put("vault", found.vault)
                    put("devices", found.devices.size)
                    put("sources", JsonArray(newcomer.database.sourceQueries.selectAll().executeAsList().map { JsonPrimitive(it.name) }))
                }
            }
        }
    }

    /** Whether [words] are those that the device holds for the ones in force. */
    suspend fun check(words: String): JsonObject {
        val reading = device.household.prepareNewCode(words, storage = null)
        if (reading is NewCodeReading.Ready) reading.code.close()
        return buildJsonObject { put("inForce", reading is NewCodeReading.Ready) }
    }

    private fun sourceOf(file: String) = Buffer().apply { write(file.hexToByteArray()) }
}
