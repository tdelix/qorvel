package io.github.zimbrel.qorvel.core.sync

import app.cash.sqldelight.db.SqlDriver
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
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

    @AfterTest
    fun closeDrivers() = drivers.forEach { it.close() }

    internal fun driver(): SqlDriver = inMemoryDriver().also { drivers += it }

    /** [before] is what the television holds as it makes the vault; the phone holds nothing. */
    internal fun test(before: suspend () -> Unit = {}, body: suspend CoroutineScope.() -> Unit) = scope.runTest {
        tv = JournalBench.launch(driver(), clock, io)
        phone = JournalBench.launch(driver(), clock, io, PHONE, "Phone")
        before()
        tv.makeVault()
        phone.join(tv)
        storage.version = 2
        body()
    }

    /** The app of [device] is open for [time]. */
    internal suspend fun open(device: JournalBench, time: Duration = 5.seconds): SyncEngine = coroutineScope {
        val engine = device.engine(storage)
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

    internal suspend fun assertSame() {
        val (here, there) = tv.shared() to phone.shared()
        assertEquals(emptySet(), here - there, "only on the television")
        assertEquals(emptySet(), there - here, "only on the phone")
        listOf(tv, phone).forEach { assertEquals(emptySet(), it.waiting()) }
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
