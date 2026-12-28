package io.github.zimbrel.qorvel.core.sync

import app.cash.sqldelight.db.SqlDriver
import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.address
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

internal const val PHONE = "7b1de0c4-5a2f-4c38-9b6e-0d9f8a7c6b51"

/** Two devices of one vault and the storage between them. Fictive values only. */
abstract class SyncBench {
    private val drivers = mutableListOf<SqlDriver>()
    internal val scope = TestScope()
    internal val io = StandardTestDispatcher(scope.testScheduler)
    internal val storage = FakeStorage().apply { now = { scope.testScheduler.currentTime.milliseconds } }

    /** The time of both, unless a test parts them. */
    internal val clock = SettableClock()
    internal lateinit var tv: JournalBench
    internal lateinit var phone: JournalBench

    /** The 24 words of their vault. */
    internal lateinit var words: String

    @AfterTest
    fun closeDrivers() = drivers.forEach { it.close() }

    internal fun driver(): SqlDriver = inMemoryDriver().also { drivers += it }

    /** [before] is what the television holds as it makes the vault; the phone holds nothing. */
    internal fun test(before: suspend () -> Unit = {}, body: suspend CoroutineScope.() -> Unit) = scope.runTest {
        tv = JournalBench.launch(driver(), clock, io)
        phone = JournalBench.launch(driver(), clock, io, PHONE, "Phone")
        before()
        words = tv.makeVault()
        tv.admit(phone)
        storage.learnFrom(tv)
        body()
    }

    /** The app of [device] is open for [time]. */
    internal suspend fun open(device: JournalBench, time: Duration = 5.seconds, appVersion: String = "1"): SyncEngine = coroutineScope {
        val engine = device.engine(storage, appVersion)
        val app = launch { engine.run() }
        delay(time)
        app.cancelAndJoin()
        engine
    }

    /** Each device is open in turn, until both read all that the other says. */
    internal suspend fun exchange() = repeat(3) {
        open(tv)
        open(phone)
    }

    /** What names it in the vault. */
    internal val JournalBench.id: String get() = "${Identifier(Uuid.parse(device).toByteArray())}"

    internal suspend fun assertSame() {
        val (here, there) = tv.shared() to phone.shared()
        assertEquals(emptySet(), here - there, "only on the television")
        assertEquals(emptySet(), there - here, "only on the phone")
        listOf(tv, phone).forEach { assertEquals(emptySet(), it.waiting()) }
    }

    /** All that the devices share as this one holds it, in clear: the rows of the overlay with their clock values, and what the tables of the app say. */
    internal suspend fun JournalBench.shared(): Set<String> = buildSet {
        texts("SELECT DISTINCT record_id FROM overlay_field").forEach { record ->
            overlay.read(record).values.forEach { add("${it.recordId} ${it.field} ${(it.value as? OverlayValue.Text)?.value ?: it.value} ${it.hlc.encode()}") }
        }
        addAll(texts("SELECT record_id || ' ' || element || ' ' || tag || ' ' || (removed_at IS NULL) FROM overlay_set"))
        addAll(content())
    }

    /** What the tables of the app say. */
    internal suspend fun JournalBench.content(): Set<String> = buildSet {
        registry.all().forEach { source ->
            val secrets = registry.open(source.id)!!.secrets?.fields()
            add(
                "source ${source.id} ${source.type} ${source.name} ${source.address()?.url} ${source.stream_format_override} ${source.offset_minutes} " +
                    "${source.refresh_interval_ms} ${source.max_connections} ${source.created_at} $secrets",
            )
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
        addAll(texts("SELECT 'movie seen ' || profile_id || '|' || source_id || '|' || movie_key || '|' || seen_at FROM movie_seen"))
        addAll(texts("SELECT 'episode ' || profile_id || '|' || source_id || '|' || series_key || '|' || episode_key || '|' || position_ms || '|' || quote(duration_ms) || '|' || updated_at FROM episode_resume"))
        addAll(texts("SELECT 'last ' || profile_id || '|' || source_id || '|' || series_key || '|' || episode_key || '|' || updated_at FROM series_watched"))
        addAll(texts("SELECT 'seen ' || profile_id || '|' || source_id || '|' || series_key || '|' || episode_key || '|' || seen_at FROM episode_seen"))
        addAll(texts("SELECT 'reminder ' || profile_id || '|' || source_id || '|' || channel_key || '|' || start || '|' || stop || '|' || quote(title) || '|' || in_guide || '|' || created_at FROM reminder"))
    }

    /** What is read in the files of the device: [secret] is in none of its tables. */
    internal fun assertHidden(device: JournalBench, secret: String) {
        device.texts("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE '%fts%'").forEach { table ->
            val columns = device.texts("SELECT name FROM pragma_table_info('$table')")
            val rows = device.texts("SELECT ${columns.joinToString(" || '|' || ") { "quote(\"$it\")" }} FROM \"$table\"")
            assertFalse(rows.any { secret in it || secret.encodeToByteArray().toHexString().uppercase() in it }, table)
        }
    }

    internal fun assertNothingReadableIn(storage: FakeStorage, secret: String) =
        assertTrue(storage.entries.none { secret in it.decodeToString() })
}
