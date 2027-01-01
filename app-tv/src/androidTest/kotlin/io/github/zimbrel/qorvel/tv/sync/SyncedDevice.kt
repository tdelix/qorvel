package io.github.zimbrel.qorvel.tv.sync

import android.content.Context
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.db.EpgMatchStore
import io.github.zimbrel.qorvel.core.db.EpisodeResumeStore
import io.github.zimbrel.qorvel.core.db.GuideStore
import io.github.zimbrel.qorvel.core.db.MovieResumeStore
import io.github.zimbrel.qorvel.core.db.ReminderStore
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.db.SourceStore
import io.github.zimbrel.qorvel.core.db.WatchHistoryStore
import io.github.zimbrel.qorvel.core.db.address
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.newRecordId
import io.github.zimbrel.qorvel.core.overlay.AuthorClockGuard
import io.github.zimbrel.qorvel.core.overlay.DeviceIdentity
import io.github.zimbrel.qorvel.core.overlay.DeviceSettingClockSkewStore
import io.github.zimbrel.qorvel.core.overlay.DeviceSettingHlcStore
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.overlay.OverlayEditor
import io.github.zimbrel.qorvel.core.overlay.OverlayStore
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.secret.KeystoreCipher
import io.github.zimbrel.qorvel.core.secret.openSecretVault
import io.github.zimbrel.qorvel.core.settings.DeviceCard
import io.github.zimbrel.qorvel.core.settings.DeviceSettingForm
import io.github.zimbrel.qorvel.core.sync.StoppableExchange
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.core.sync.VaultExchange
import io.github.zimbrel.qorvel.core.sync.Viewing
import io.github.zimbrel.qorvel.core.vault.DeviceDescription
import io.github.zimbrel.qorvel.core.vault.HostsInQuestion
import io.github.zimbrel.qorvel.core.vault.HouseholdVault
import io.github.zimbrel.qorvel.core.vault.JoinByShortCode
import io.github.zimbrel.qorvel.core.vault.JoinByShownCode
import io.github.zimbrel.qorvel.core.vault.JoinByWords
import io.github.zimbrel.qorvel.core.vault.PutOutcome
import io.github.zimbrel.qorvel.core.vault.RestoreOutcome
import io.github.zimbrel.qorvel.core.vault.VaultOnStorage
import io.github.zimbrel.qorvel.core.vault.WordsCheck
import io.github.zimbrel.qorvel.tv.vault.ExchangeParts
import io.github.zimbrel.qorvel.tv.vault.FoundReading
import io.github.zimbrel.qorvel.tv.vault.StorageClient
import io.github.zimbrel.qorvel.tv.vault.changeJournal
import io.github.zimbrel.qorvel.tv.vault.deviceStorages
import io.github.zimbrel.qorvel.tv.vault.householdExchange
import io.github.zimbrel.qorvel.tv.vault.settingExchange
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * A device of the household with everything that writes, on the SQLite and the Keystore of the system, and the exchange with a storage at [origin] over HTTP. The
 * app offers no vault yet: this runs the exchange that it would, over parts of its own. Its database and its key are its own, and go with [close].
 */
internal class SyncedDevice private constructor(
    private val context: Context,
    private val databaseName: String,
    private val driver: SqlDriver,
    private val deviceKey: KeystoreCipher,
    private val rows: SourceStore,
    private val secrets: CipherSecretVault,
    private val name: String,
    private val origin: String,
) {
    private val io = Dispatchers.IO
    private val clock = Clock.System
    private val database = createDatabase(driver)
    private val identity = DeviceIdentity(newRecordId())
    private val built = clock.now() - 1.days

    val settings = DeviceSettingStore(database, clock)
    private val hlc = HybridLogicalClock(identity, clock, built, DeviceSettingHlcStore(settings, io))
    val registry = SourceRegistry(rows, secrets, io)
    private val matcher = EpgMatchStore(database, io)
    val guides = GuideStore(database, secrets, matcher, clock, io)
    val profiles = ProfileStore(database, clock)
    val history = WatchHistoryStore(database, clock, io)
    val movies = MovieResumeStore(database, clock, io)
    val episodes = EpisodeResumeStore(database, clock, io)
    val reminders = ReminderStore(database, clock, built, io)
    val overlay = OverlayStore(database, secrets, hlc, io)
    val editor = OverlayEditor(database, secrets, hlc, io)
    private val household = HouseholdVault(database, secrets, identity, clock, io)
    private val guard = AuthorClockGuard(clock, DeviceSettingClockSkewStore(settings, io))
    private val card = DeviceCard("Fictive TV", "1", DeviceSettingForm.OF_A_TV)
    private val parts = ExchangeParts(
        database, secrets, registry, matcher, guides, hlc, guard, settingExchange(database, identity, hlc, guard, card, io, onApplied = {}),
    )

    private val journal = changeJournal(database, household, secrets, hlc, guard, clock, name, io)

    val cuts = Cuts()

    private val okHttp = OkHttpClient.Builder().addNetworkInterceptor(cuts).build()
    private val client = StorageClient(okHttp, networkChanges = emptyFlow())

    /** Those of the app, over nothing that runs: a place is taken before the exchange starts. */
    private val storages = deviceStorages(
        object : StoppableExchange {
            override suspend fun <T> whileStopped(change: suspend () -> T): T = change()
        },
        VaultOnStorage(household, io), JoinByWords(database, household, clock, io), JoinByShortCode(database, household, clock, io),
        JoinByShownCode(database, household, clock, io, network = null, client::toldGuestAt),
        HostsInQuestion(database, household, clock, io, askAgain = {}), DeviceDescription(name, "android-tv"),
        client::creationAt, client::recoveryAt, client::guestAt, client::toldGuestAt,
    )

    private var exchange: VaultExchange? = null
    private var running: Job? = null

    /** What the vault calls it. */
    val nameInVault: String get() = household.deviceName

    /** Makes the vault of the household and puts it on the storage. Returns its 24 words. */
    suspend fun makeVault(code: String): String {
        val words = checkNotNull(household.prepare(DeviceDescription(name, "android-tv"))).use { new ->
            val words = new.words
            check(new.confirm(new.asked.map { words[it - 1] }) == WordsCheck.MADE)
            words.joinToString(" ")
        }
        val put = storages.connect(origin, code, words, seen = null, without = emptySet())
        check(put == PutOutcome.Done) { "the vault was not put on the storage: $put" }
        return words
    }

    /** Takes a place in the vault of [words], as typed by its user, who takes none away. */
    suspend fun join(words: String) {
        val reading = storages.find(origin, words, isInPlace = false)
        check(reading is FoundReading.Found) { "no vault for these words: $reading" }
        val outcome = reading.vault.use { it.restore(without = emptySet(), confirmed = emptyMap(), along = emptySet(), isInPlace = false) }
        check(outcome == RestoreOutcome.RESTORED) { "no place in the vault: $outcome" }
    }

    /** Exchanges from then on, in [scope], as the app in front does. A new exchange each time, as at each launch. */
    suspend fun start(scope: CoroutineScope) {
        checkNotNull(household.place()) { "no storage to exchange with" }
        val exchange = householdExchange(
            { household }, { parts }, client, inFront = MutableStateFlow(true), viewing = MutableStateFlow(Viewing.NOTHING), clock, io, journal = { journal }, appVersion = "1",
            onFailed = { throw it },
        )
        this.exchange = exchange
        running = scope.launch(io) { exchange.follow() }
    }

    /** As when the app closes: nothing is sent nor read any more. */
    suspend fun stop() {
        running?.cancelAndJoin()
        running = null
    }

    /** Waits until all that the storage has is read, from the start of the exchange. */
    suspend fun caughtUp(limit: Duration) {
        val exchange = checkNotNull(exchange)
        withTimeoutOrNull(limit) { exchange.state.first { it == SyncState.UP_TO_DATE } } ?: error("not up to date within $limit: ${exchange.state.value}")
    }

    /** Waits until everything here is sent, all that the others sent is read, and the exchange has nothing in hand. */
    suspend fun settle(limit: Duration = 30.seconds) {
        val exchange = checkNotNull(exchange)
        withTimeoutOrNull(limit) {
            var calm = 0
            while (calm < CALM_LOOKS) {
                delay(LOOK_EVERY)
                calm = if (exchange.state.value == SyncState.UP_TO_DATE && waiting() == 0) calm + 1 else 0
            }
        } ?: error("not calm within $limit: ${exchange.state.value}, ${waiting()} waiting")
    }

    /** Waits for [isSeen], asked again and again: what a screen would read. */
    suspend fun await(limit: Duration, isSeen: suspend SyncedDevice.() -> Boolean): Boolean =
        withTimeoutOrNull(limit) {
            while (!isSeen()) delay(LOOK_AGAIN)
            true
        } == true

    suspend fun waiting(): Int = texts("SELECT count(*) FROM outbox").single().toInt()

    suspend fun sql(statement: String) {
        withContext(io) { driver.execute(null, statement, 0) }
    }

    suspend fun texts(query: String): List<String> = withContext(io) {
        driver.executeQuery(null, query, { cursor -> QueryResult.Value(buildList { while (cursor.next().value) add(checkNotNull(cursor.getString(0))) }) }, 0).value
    }

    /** All that the devices share as this one holds it, in clear, a line each: the rows of the overlay with their clock values, and what the tables of the app say. */
    suspend fun shared(): List<String> = buildList {
        texts("SELECT DISTINCT record_id FROM overlay_field").forEach { record ->
            overlay.read(record).values.forEach { add("${it.recordId} ${it.field} ${(it.value as? OverlayValue.Text)?.value ?: it.value} ${it.hlc.encode()}") }
        }
        addAll(texts("SELECT record_id || ' ' || element || ' ' || tag || ' ' || (removed_at IS NULL) FROM overlay_set"))
        registry.all().forEach { source ->
            val secrets = registry.open(source.id)?.secrets?.fields()
            add("source ${source.id} ${source.type} ${source.name} ${source.address()?.url} ${source.offset_minutes} ${source.created_at} $secrets")
        }
        guides.all().forEach { add("guide ${it.id} ${it.url} ${it.offsetMinutes} ${it.refreshIntervalMs}") }
        addAll(texts("SELECT 'link ' || source_id || ' ' || epg_source_id || ' ' || origin FROM source_epg"))
        addAll(texts("SELECT 'profile ' || id || '|' || name || '|' || is_child || '|' || quote(accent) || '|' || quote(background) || '|' || created_at FROM profile"))
        addAll(texts("SELECT 'history ' || profile_id || '|' || source_id || '|' || channel_key || '|' || watched_at || '|' || watched_ms FROM history"))
        addAll(texts("SELECT 'resume ' || profile_id || '|' || source_id || '|' || movie_key || '|' || position_ms || '|' || quote(duration_ms) || '|' || updated_at FROM movie_resume"))
        addAll(texts("SELECT 'movie seen ' || profile_id || '|' || source_id || '|' || movie_key || '|' || seen_at FROM movie_seen"))
        addAll(texts("SELECT 'episode ' || profile_id || '|' || source_id || '|' || series_key || '|' || episode_key || '|' || position_ms || '|' || quote(duration_ms) || '|' || updated_at FROM episode_resume"))
        addAll(texts("SELECT 'last ' || profile_id || '|' || source_id || '|' || series_key || '|' || episode_key || '|' || updated_at FROM series_watched"))
        addAll(texts("SELECT 'seen ' || profile_id || '|' || source_id || '|' || series_key || '|' || episode_key || '|' || seen_at FROM episode_seen"))
        addAll(texts("SELECT 'reminder ' || profile_id || '|' || source_id || '|' || channel_key || '|' || start || '|' || stop || '|' || quote(title) || '|' || created_at FROM reminder"))
    }.sorted()

    suspend fun close() {
        withTimeout(30.seconds) { stop() }
        okHttp.dispatcher.executorService.shutdown()
        okHttp.connectionPool.evictAll()
        driver.close()
        context.deleteDatabase(databaseName)
        deviceKey.delete()
    }

    companion object {
        private const val DATABASE = "two-devices-test.db"
        private const val KEY_ALIAS = "qorvel-two-devices-test"

        private val LOOK_EVERY = 200.milliseconds
        private val LOOK_AGAIN = 50.milliseconds

        /** Together longer than the engine waits for changes to come together, so that none is about to leave. */
        private const val CALM_LOOKS = 4

        /** A new one, called [name], which holds nothing. */
        suspend fun open(context: Context, name: String, origin: String): SyncedDevice = withContext(Dispatchers.IO) {
            context.deleteDatabase(DATABASE)
            val deviceKey = KeystoreCipher(KEY_ALIAS).also { it.delete() }
            val driver = DriverFactory(context, DATABASE).createDriver()
            val database = createDatabase(driver)
            val rows = SourceStore(database, Clock.System)
            val secrets = openSecretVault(deviceKey, AesGcmCipher, rows, DeviceSettingStore(database, Clock.System), Dispatchers.IO)
            SyncedDevice(context, DATABASE, driver, deviceKey, rows, secrets, name, origin)
        }
    }
}
