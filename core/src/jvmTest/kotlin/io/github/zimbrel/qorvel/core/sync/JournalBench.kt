package io.github.zimbrel.qorvel.core.sync

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import io.github.zimbrel.qorvel.core.backup.AutomaticBackup
import io.github.zimbrel.qorvel.core.backup.AutomaticBackupState
import io.github.zimbrel.qorvel.core.backup.BackupFiles
import io.github.zimbrel.qorvel.core.backup.BackupFolder
import io.github.zimbrel.qorvel.core.backup.FolderCalls
import io.github.zimbrel.qorvel.core.backup.VaultBackup
import io.github.zimbrel.qorvel.core.backup.VaultRestore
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
import io.github.zimbrel.qorvel.core.db.EpisodeResumeStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.GuideStore
import io.github.zimbrel.qorvel.core.db.MovieResumeStore
import io.github.zimbrel.qorvel.core.db.ReminderStore
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.db.SourceStore
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.WatchHistoryStore
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.overlay.AuthorClockGuard
import io.github.zimbrel.qorvel.core.overlay.DeviceIdentity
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
import io.github.zimbrel.qorvel.core.overlay.ResumePoint
import io.github.zimbrel.qorvel.core.overlay.WatchedNames
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ProfilePins
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.profile.whoGivesVault
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.secret.DataCipher
import io.github.zimbrel.qorvel.core.secret.DataKeys
import io.github.zimbrel.qorvel.core.secret.FakeDeviceKey
import io.github.zimbrel.qorvel.core.secret.SecretVault
import io.github.zimbrel.qorvel.core.secret.openSecretVault
import io.github.zimbrel.qorvel.core.settings.DeviceCard
import io.github.zimbrel.qorvel.core.settings.DeviceSettingExchange
import io.github.zimbrel.qorvel.core.settings.IS_LIST_PER_SOURCE
import io.github.zimbrel.qorvel.core.settings.OwnSettingStore
import io.github.zimbrel.qorvel.core.vault.DeviceDescription
import io.github.zimbrel.qorvel.core.vault.HouseholdVault
import io.github.zimbrel.qorvel.core.vault.NewCodeReading
import io.github.zimbrel.qorvel.core.vault.WordsCheck
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

internal const val DEVICE = "3f0c7a52-9d1e-4b7c-8a06-5e2d41b9c7f3"

/** A device with everything that writes, on a database that outlives it: a second one on the same [driver] is the next launch. */
internal class JournalBench private constructor(
    val driver: SqlDriver,
    val clock: SettableClock,
    val secrets: CipherSecretVault,
    val rows: SourceStore,
    private val io: CoroutineDispatcher,
    device: String,
    private val name: String,
) {
    val database: QorvelDatabase = createDatabase(driver)
    val settings = DeviceSettingStore(database, clock)
    val identity = DeviceIdentity(device)

    /** What names it, which changes when it takes a place in a vault again. */
    val device: String get() = identity.id
    val hlc = HybridLogicalClock(identity, clock, FIXED_INSTANT - 1.days, DeviceSettingHlcStore(settings, io))
    val registry = SourceRegistry(rows, secrets, io)
    private val matcher = EpgMatchStore(database, io)
    val guides = GuideStore(database, secrets, matcher, clock, io)
    val profiles = ProfileStore(database, clock)
    val pins = ProfilePins(database, clock, { 1.seconds }, io) { digits, salt, _ -> digits + salt }
    val history = WatchHistoryStore(database, clock, io)
    val movies = MovieResumeStore(database, clock, io, identity)
    val episodes = EpisodeResumeStore(database, clock, io, identity)
    val guard = AuthorClockGuard(clock, DeviceSettingClockSkewStore(settings, io))
    val reminders = ReminderStore(database, clock, FIXED_INSTANT - 1.days, io) { guard.earliest() }
    val overlay = OverlayStore(database, secrets, hlc, io)
    val sets = OverlaySetStore(database, hlc, io)
    val editor = OverlayEditor(database, secrets, hlc, io)
    val names = WatchedNames(database, editor, settings, io)
    val household = HouseholdVault(database, secrets, identity, clock, io)
    val ownSettings = OwnSettingStore(settings)

    /** Runs once, between the reading of what waits and its sealing. */
    var meanwhile: (suspend () -> Unit)? = null
    private val watched = object : SecretVault by secrets {
        override suspend fun digest(plain: String): String {
            meanwhile?.also { meanwhile = null }?.invoke()
            return secrets.digest(plain)
        }
    }
    val journal = ChangeJournal(database, household, watched, hlc, guard, ownSettings, name, io)
    val lists = EffectiveListStore(database, secrets, io)

    /** One for each source, as they are once [IS_LIST_PER_SOURCE] is true. */
    val listsOfSources by lazy { EffectiveListStore(database, secrets, io, isListPerSource = true) }

    /** Makes all of [listsOfSources] that is to be. */
    suspend fun computeListsOfSources() {
        while (true) listsOfSources.outdated().firstOrNull()?.let { check(listsOfSources.compute(it.profileId, it.sourceId)) } ?: return
    }

    /** [appVersion] is another one after an update of the app. */
    fun engine(storage: JournalStorage, appVersion: String = "1", receiver: RecordReceiver = this.receiver, isListPerSource: Boolean = IS_LIST_PER_SOURCE) =
        SyncEngine(database, household, storage, journal, receiver, guides, guard, secrets, clock, io, appVersion, device = card?.let { exchangeOf(it) }, viewing = viewing, isListPerSource = isListPerSource)

    /** What its viewer watches. */
    val viewing = MutableStateFlow(Viewing.NOTHING)

    /** What it says of itself; its settings stay its own without it. */
    var card: DeviceCard? = null

    fun exchangeOf(card: DeviceCard, identity: DeviceIdentity = this.identity) = DeviceSettingExchange(database, identity, hlc, guard, card, io, onApplied = { applied += it })

    /** What the app was told to show again, a set each time. */
    val applied = mutableListOf<Set<String>>()

    fun reception() = JournalReception(database, receiver, guides, clock, io)

    /** The PINs of the adults who have one, as whoever knows them all gives them. */
    private fun ofTheAdults() = whoGivesVault(profiles.all()).map { PinPass(it.id) }

    /** Returns its 24 words. */
    suspend fun makeVault(): String = household.prepare(DeviceDescription("Living room", "android-tv"), ofTheAdults())!!.use { new ->
        val words = new.words.joinToString(" ")
        check(new.confirm(new.asked.map { new.words[it - 1] }) == WordsCheck.MADE)
        words
    }

    /** Makes [other] a device of this vault, as pairing them would. */
    suspend fun admit(other: JournalBench) = household.open()!!.use { vault ->
        val pairs = DevicePairStore(other.secrets, io).loadOrCreate()
        val identifier = Identifier(Uuid.parse(other.device).toByteArray())
        val added = KeyringDevice(identifier, "Bedroom", "fire-tv", pairs.sealing.publicKey, pairs.signing.publicKey, addedBy = vault.author)
        val sealed = vault.keyring.next(KeyringSigner(vault.author, vault.pairs.signing.privateKey), vault.keyring.body.devices + added)
        val recovery = vault.keyring.body.recovery
        other.database.vaultQueries.insert(vault.keyring.vault.toByteArray(), recovery.sealingKey, recovery.signingKey, 0)
        listOf(database, other.database).forEach { it.keyringQueries.insert(vault.keyring.version + 1, vault.keyring.epoch, sha256(sealed), sealed, 0) }
        other.database.transaction { Outbox(other.database).noteEverything(clock.now().toEpochMilliseconds()) }
    }

    /** Gives up the [words] of the vault for others, which it returns. */
    suspend fun changeCode(words: String): String = (household.prepareNewCode(words, storage = null, ofTheAdults()) as NewCodeReading.Ready).code.withdrawing(emptySet()).use { code ->
        val new = code.words
        check(code.confirm(code.asked.map { new[it - 1] }) == WordsCheck.MADE)
        new.joinToString(" ")
    }

    /** Takes [keyring] as the one in force. */
    fun accept(keyring: ByteArray, epoch: Long) =
        database.keyringQueries.insert((database.keyringQueries.selectLatest().executeAsOneOrNull()?.version ?: 0) + 1, epoch, sha256(keyring), keyring, 1)

    val receiver = RecordReceiver(database, secrets, registry, rows, profiles, matcher, hlc, guard, io)

    /** That of a former version of the app, which takes no address of a guide longer than [longest]. */
    fun formerReceiver(longest: Int) = RecordReceiver(database, secrets, registry, rows, profiles, matcher, hlc, guard, io, longestGuideAddress = longest)

    /** As [receiver], telling when something was stopped as it writes it. */
    fun receiverTelling(told: (ResumePoint?) -> Unit = {}, stoppedAt: (Long) -> Unit) = RecordReceiver(database, secrets, registry, rows, profiles, matcher, hlc, guard, io, onStopped = { _, at -> stoppedAt(at) }, onTold = { _, stop -> told(stop) })

    val backup = VaultBackup(database, household, journal, receiver, secrets, io)

    val restore = VaultRestore(household, receiver, io)

    private val receiverOfLists by lazy { RecordReceiver(database, secrets, registry, rows, profiles, matcher, hlc, guard, io, isListPerSource = true) }

    /** As [backup], once there is a list for each source. */
    val backupOfLists by lazy { VaultBackup(database, household, journal, receiverOfLists, secrets, io) }

    /** As [restore], once there is a list for each source. */
    val restoreOfLists by lazy { VaultRestore(household, receiverOfLists, io) }

    fun automaticBackup(folderContext: CoroutineContext = io, isPlaying: Flow<Boolean> = flowOf(false), calls: FolderCalls = FolderCalls(folderContext), failure: AutomaticBackupState.Failure? = null, folder: () -> BackupFolder?) =
        AutomaticBackup(database, backup, settings, device, clock, io, folder, calls, isPlaying, failure)

    fun backupFiles(folderContext: CoroutineContext = io, calls: FolderCalls = FolderCalls(folderContext), folder: () -> BackupFolder?) = BackupFiles(database, device, clock, io, folder, calls)

    /** Every row of every table, the bytes too. */
    fun everything(isWithSettings: Boolean = true): Map<String, List<String>> =
        texts("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE '%fts%' AND name NOT LIKE 'sqlite%'").filter { isWithSettings || it != "device_setting" }.associateWith { table ->
            val columns = texts("SELECT name FROM pragma_table_info('$table')").joinToString(" || '|' || ") { "quote($it)" }
            texts("SELECT $columns FROM $table").sorted()
        }.also { check(it.values.any(List<String>::isNotEmpty)) }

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
        return Told.of(records)
    }

    class Told(val fields: List<OverlayField>, val entries: List<OverlaySetEntry>) {
        fun of(record: String): Map<String, OverlayField> = fields.filter { it.recordId == record }.associateBy { it.field }

        companion object {
            fun of(records: List<JsonObject>) = Told(
                records.filter { "field" in it }.map { OverlayField(it.text("record"), it.text("field"), it.getValue("value").toValue(), Hlc.decode(it.text("clock"))!!) },
                records.filter { "element" in it }
                    .map { OverlaySetEntry(it.text("record"), it.text("element"), Hlc.decode(it.text("tag"))!!, it.getValue("removedAt").takeIf { at -> at != JsonNull }?.jsonPrimitive?.long) },
            )

            private fun JsonObject.text(name: String) = getValue(name).jsonPrimitive.content

            private fun JsonElement.toValue(): OverlayValue = when {
                this == JsonNull -> OverlayValue.Cleared
                (this as JsonPrimitive).isString -> OverlayValue.Text(content)
                else -> OverlayValue.Integer(long)
            }
        }
    }

    companion object {
        private val key = FakeDeviceKey()

        private fun watched(onSeal: (String) -> Unit) = object : DataKeys by AesGcmCipher.Companion {
            override fun cipher(key: ByteArray): DataCipher = AesGcmCipher.cipher(key).let { cipher ->
                object : DataCipher by cipher {
                    override fun seal(plain: ByteArray): ByteArray {
                        onSeal(plain.decodeToString())
                        return cipher.seal(plain)
                    }
                }
            }
        }

        /** [onSeal] runs whenever something is about to be encrypted, with its text. Another [key] than that of the former launch: the Keystore lost it. */
        suspend fun launch(
            driver: SqlDriver,
            clock: SettableClock,
            io: CoroutineDispatcher,
            device: String = DEVICE,
            name: String = "Living room",
            key: FakeDeviceKey = this.key,
            onSeal: (String) -> Unit = {},
        ): JournalBench {
            val database = createDatabase(driver)
            val rows = SourceStore(database, clock as Clock)
            return JournalBench(driver, clock, openSecretVault(key, watched(onSeal), rows, DeviceSettingStore(database, clock), io), rows, io, device, name)
        }
    }
}
