package io.github.zimbrel.qorvel.core.sync

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import io.github.zimbrel.qorvel.core.crypto.JournalEntry
import io.github.zimbrel.qorvel.core.crypto.openEntry
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.EpgMatchStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.GuideStore
import io.github.zimbrel.qorvel.core.db.MovieResumeStore
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.db.SourceStore
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.WatchHistoryStore
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.overlay.DeviceSettingHlcStore
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.overlay.OverlayEditor
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlaySetEntry
import io.github.zimbrel.qorvel.core.overlay.OverlaySetStore
import io.github.zimbrel.qorvel.core.overlay.OverlayStore
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.profile.ProfilePins
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.secret.FakeDeviceKey
import io.github.zimbrel.qorvel.core.secret.SecretVault
import io.github.zimbrel.qorvel.core.secret.openSecretVault
import io.github.zimbrel.qorvel.core.settings.OwnSettingStore
import io.github.zimbrel.qorvel.core.vault.DeviceDescription
import io.github.zimbrel.qorvel.core.vault.HouseholdVault
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

internal const val DEVICE = "3f0c7a52-9d1e-4b7c-8a06-5e2d41b9c7f3"

/** A device with everything that writes, on a database that outlives it: a second one on the same [driver] is the next launch. */
internal class JournalBench private constructor(val driver: SqlDriver, val clock: SettableClock, val secrets: CipherSecretVault, val rows: SourceStore, io: CoroutineDispatcher) {
    val database: QorvelDatabase = createDatabase(driver)
    private val settings = DeviceSettingStore(database, clock)
    val hlc = HybridLogicalClock(DEVICE, clock, FIXED_INSTANT - 1.days, DeviceSettingHlcStore(settings, io))
    val registry = SourceRegistry(rows, secrets, io)
    val guides = GuideStore(database, secrets, EpgMatchStore(database, io), clock, io)
    val profiles = ProfileStore(database, clock)
    val pins = ProfilePins(database, clock, { 1.seconds }, io) { digits, salt, _ -> digits + salt }
    val history = WatchHistoryStore(database, clock, io)
    val movies = MovieResumeStore(database, clock, io)
    val overlay = OverlayStore(database, secrets, hlc, io)
    val sets = OverlaySetStore(database, hlc, io)
    val editor = OverlayEditor(database, secrets, hlc, io)
    val household = HouseholdVault(database, secrets, DEVICE, clock, io)
    val ownSettings = OwnSettingStore(settings)

    /** Runs once, between the reading of what waits and its sealing. */
    var meanwhile: (suspend () -> Unit)? = null
    private val watched = object : SecretVault by secrets {
        override suspend fun digest(plain: String): String {
            meanwhile?.also { meanwhile = null }?.invoke()
            return secrets.digest(plain)
        }
    }
    val journal = ChangeJournal(database, household, watched, hlc, ownSettings, "Living room", io)

    suspend fun makeVault() = household.prepare(DeviceDescription("Living room", "android-tv"))!!.use { new -> new.confirm(new.asked.map { new.words[it - 1] }) }

    fun sql(statement: String) {
        driver.execute(null, statement, 0)
    }

    fun texts(query: String): List<String> =
        driver.executeQuery(null, query, { cursor -> QueryResult.Value(buildList { while (cursor.next().value) add(cursor.getString(0)!!) }) }, 0).value

    /** What waits, a line each. */
    fun waiting(): Set<String> = texts("SELECT record_id || ' ' || item || CASE is_element WHEN 1 THEN ' +' ELSE '' END FROM outbox WHERE record_id IS NOT NULL ORDER BY id").toSet()

    /** Seals what waits. */
    suspend fun seal() = journal.sealWaiting()

    /** The entries to send, opened as another device of the household would. */
    suspend fun entries(): List<JournalEntry> = household.open()!!.use { vault ->
        journal.sealed(1_000).map { openEntry(it.bytes, vault.keyring.vault, vault.keyring.vaultKey, vault.keyring::signingKeyOf) }
    }

    /** What sealing tells, the former entries being sent. */
    suspend fun told(): Told {
        journal.sealed(1_000).forEach { journal.forget(it) }
        check(seal() == SealOutcome.DONE)
        val records = entries().flatMap { it.records }.map { it.jsonObject }
        return Told(
            records.filter { "field" in it }.map { OverlayField(it.text("record"), it.text("field"), it.getValue("value").toValue(), Hlc.decode(it.text("clock"))!!) },
            records.filter { "element" in it }
                .map { OverlaySetEntry(it.text("record"), it.text("element"), Hlc.decode(it.text("tag"))!!, it.getValue("removedAt").takeIf { at -> at != JsonNull }?.jsonPrimitive?.long) },
        )
    }

    class Told(val fields: List<OverlayField>, val entries: List<OverlaySetEntry>) {
        fun of(record: String): Map<String, OverlayField> = fields.filter { it.recordId == record }.associateBy { it.field }
    }

    private fun JsonObject.text(name: String) = getValue(name).jsonPrimitive.content

    private fun JsonElement.toValue(): OverlayValue = when {
        this == JsonNull -> OverlayValue.Cleared
        (this as JsonPrimitive).isString -> OverlayValue.Text(content)
        else -> OverlayValue.Integer(long)
    }

    companion object {
        private val key = FakeDeviceKey()

        suspend fun launch(driver: SqlDriver, clock: SettableClock, io: CoroutineDispatcher): JournalBench {
            val database = createDatabase(driver)
            val rows = SourceStore(database, clock as Clock)
            return JournalBench(driver, clock, openSecretVault(key, AesGcmCipher, rows, DeviceSettingStore(database, clock), io), rows, io)
        }
    }
}
