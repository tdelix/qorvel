package io.github.zimbrel.qorvel.core.sync

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import io.github.zimbrel.qorvel.core.crypto.DevicePairStore
import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.JournalEntry
import io.github.zimbrel.qorvel.core.crypto.KeyringDevice
import io.github.zimbrel.qorvel.core.crypto.KeyringSigner
import io.github.zimbrel.qorvel.core.crypto.next
import io.github.zimbrel.qorvel.core.crypto.openEntry
import io.github.zimbrel.qorvel.core.crypto.sha256
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.EffectiveListStore
import io.github.zimbrel.qorvel.core.db.EpgMatchStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.GuideStore
import io.github.zimbrel.qorvel.core.db.MovieResumeStore
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.db.SourceStore
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.WatchHistoryStore
import io.github.zimbrel.qorvel.core.db.address
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.overlay.AuthorClockGuard
import io.github.zimbrel.qorvel.core.overlay.DeviceSettingClockSkewStore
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
import kotlin.uuid.Uuid

internal const val DEVICE = "3f0c7a52-9d1e-4b7c-8a06-5e2d41b9c7f3"

/** A device with everything that writes, on a database that outlives it: a second one on the same [driver] is the next launch. */
internal class JournalBench private constructor(
    val driver: SqlDriver, val clock: SettableClock, val secrets: CipherSecretVault, val rows: SourceStore, private val io: CoroutineDispatcher, val id: String, private val name: String,
) {
    val database: QorvelDatabase = createDatabase(driver)
    private val settings = DeviceSettingStore(database, clock)
    val hlc = HybridLogicalClock(id, clock, FIXED_INSTANT - 1.days, DeviceSettingHlcStore(settings, io))
    val registry = SourceRegistry(rows, secrets, io)
    val guides = GuideStore(database, secrets, EpgMatchStore(database, io), clock, io)
    val profiles = ProfileStore(database, clock)
    val pins = ProfilePins(database, clock, { 1.seconds }, io) { digits, salt, _ -> digits + salt }
    val history = WatchHistoryStore(database, clock, io)
    val movies = MovieResumeStore(database, clock, io)
    val overlay = OverlayStore(database, secrets, hlc, io)
    val sets = OverlaySetStore(database, hlc, io)
    val editor = OverlayEditor(database, secrets, hlc, io)
    val household = HouseholdVault(database, secrets, id, clock, io)
    val ownSettings = OwnSettingStore(settings)

    /** Runs once, between the reading of what waits and its sealing. */
    var meanwhile: (suspend () -> Unit)? = null
    private val watched = object : SecretVault by secrets {
        override suspend fun digest(plain: String): String {
            meanwhile?.also { meanwhile = null }?.invoke()
            return secrets.digest(plain)
        }
    }
    val guard = AuthorClockGuard(clock, DeviceSettingClockSkewStore(settings, io))
    val journal = ChangeJournal(database, household, watched, hlc, guard, ownSettings, name, io)
    val lists = EffectiveListStore(database, secrets, io)

    fun engine(storage: JournalStorage) = SyncEngine(database, household, storage, secrets, registry, guides, hlc, guard, ownSettings, name, clock, io)

    /** Puts this device in the vault of [other], which both then know, as the 24 words would. What it holds is not told. */
    suspend fun join(other: JournalBench) {
        val (vault, keyring) = other.household.open()!!.use { opened ->
            val pairs = DevicePairStore(secrets, io).loadOrCreate()
            val self = KeyringDevice(Identifier(Uuid.parse(id).toByteArray()), name, "android-tv", pairs.sealing.publicKey, pairs.signing.publicKey, addedBy = opened.author)
            other.database.vaultQueries.selectOne().executeAsOne() to opened.keyring.next(KeyringSigner(opened.author, opened.pairs.signing.privateKey), opened.keyring.body.devices + self)
        }
        database.vaultQueries.insert(vault.vault_id, vault.recovery_x25519, vault.recovery_ed25519, 1L)
        accept(keyring, epoch = 1)
        other.accept(keyring, epoch = 1)
    }

    fun accept(keyring: ByteArray, epoch: Long) =
        database.keyringQueries.insert(database.keyringQueries.selectLatest().executeAsOneOrNull().let { (it?.version ?: 1L) + 1 }, epoch, sha256(keyring), keyring, 1L)

    /** All that the devices share as this one holds it, in clear: the rows of the overlay with their clock values, and what the tables of the app say. */
    suspend fun shared(): Set<String> = buildSet {
        texts("SELECT DISTINCT record_id FROM overlay_field").forEach { record -> overlay.read(record).values.forEach { add("${it.recordId} ${it.field} ${it.value.shown()} ${it.hlc.encode()}") } }
        addAll(texts("SELECT record_id || ' ' || element || ' ' || tag || ' ' || (removed_at IS NULL) FROM overlay_set"))
        addAll(content())
    }

    /** What the tables of the app say. */
    suspend fun content(): Set<String> = buildSet {
        registry.all().forEach { source ->
            val secrets = registry.open(source.id)!!.secrets?.fields()
            add("source ${source.id} ${source.type} ${source.name} ${source.address()?.url} ${source.stream_format_override} ${source.offset_minutes} ${source.refresh_interval_ms} ${source.max_connections} ${source.created_at} $secrets")
        }
        guides.all().forEach { add("guide ${it.id} ${it.host} ${it.url} ${it.offsetMinutes} ${it.refreshIntervalMs} ${it.announcedBy}") }
        addAll(texts("SELECT source_id || ' ' || epg_source_id || ' ' || origin FROM source_epg"))
        addAll(
            texts(
                "SELECT id || '|' || name || '|' || is_child || '|' || quote(pin_hash) || '|' || quote(pin_salt) || '|' || quote(rating_cap) || '|' || quote(ui_language) || '|' || " +
                    "quote(audio_languages) || '|' || quote(subtitle_languages) || '|' || quote(accent) || '|' || quote(background) || '|' || created_at FROM profile",
            ),
        )
        addAll(texts("SELECT 'history ' || profile_id || '|' || source_id || '|' || channel_key || '|' || watched_at || '|' || watched_ms FROM history"))
        addAll(texts("SELECT 'resume ' || profile_id || '|' || source_id || '|' || movie_key || '|' || position_ms || '|' || quote(duration_ms) || '|' || updated_at FROM movie_resume"))
    }

    private fun OverlayValue.shown() = if (this is OverlayValue.Text) value else "$this"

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
        journal.forget(journal.sealed(IDS_AT_ONCE.toLong()))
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

        suspend fun launch(driver: SqlDriver, clock: SettableClock, io: CoroutineDispatcher, id: String = DEVICE, name: String = "Living room"): JournalBench {
            val database = createDatabase(driver)
            val rows = SourceStore(database, clock as Clock)
            return JournalBench(driver, clock, openSecretVault(key, AesGcmCipher, rows, DeviceSettingStore(database, clock), io), rows, io, id, name)
        }
    }
}
