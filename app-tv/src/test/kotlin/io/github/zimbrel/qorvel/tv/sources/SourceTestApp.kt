package io.github.zimbrel.qorvel.tv.sources

import android.os.Looper
import android.os.SystemClock
import app.cash.sqldelight.Transacter
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import io.github.zimbrel.qorvel.core.device.InterfaceChoices
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.DeviceKey
import io.github.zimbrel.qorvel.core.secret.VaultCipher
import io.github.zimbrel.qorvel.core.settings.IS_LIST_PER_SOURCE
import io.github.zimbrel.qorvel.tv.AppGraph
import io.github.zimbrel.qorvel.tv.HANG_GUARD_MS
import io.github.zimbrel.qorvel.tv.NoRefreshTasks
import io.github.zimbrel.qorvel.tv.SecondGraphContext
import io.github.zimbrel.qorvel.tv.heldStream
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.ui.language.ProfileLanguage
import io.github.zimbrel.qorvel.tv.work.RefreshTasks
import io.github.zimbrel.qorvel.tv.work.Refreshed
import io.github.zimbrel.qorvel.tv.vault.IS_VAULT_OFFERED
import io.github.zimbrel.qorvel.tv.vault.VaultAccess
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okio.BufferedSink
import org.junit.rules.ExternalResource
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/** The app's graph over a local provider, restarted at will on the same database. Fictive values only. */
class SourceTestApp : ExternalResource() {
    val server = MockWebServer()
    private val answers = mutableMapOf<String, () -> MockResponse>()
    private val graphs = mutableListOf<AppGraph>()
    private val drivers = CopyOnWriteArrayList<SqlDriver>()
    private val io = CountingDispatcher(Dispatchers.IO)

    /** Those of the graphs started from then on. */
    var clock: Clock = Clock.System

    /** The time elapsed since the device started, for the graphs started from then on. */
    var elapsed: () -> Duration = { SystemClock.elapsedRealtime().milliseconds }

    /** Where releases are read; never GitHub: nothing answers on this port unless a test points it at [server]. */
    @Volatile
    var updateApiUrl: String = "http://127.0.0.1:1"
    var refreshTasks: RefreshTasks = NoRefreshTasks
    var guideTasks: RefreshTasks = NoRefreshTasks

    /** Told of each read of the database, on its thread, before it is done. */
    @Volatile
    var beforeQuery: (sql: String) -> Unit = {}

    /** Told of each transaction, on its thread, before it begins: what waits here holds nobody else back. */
    @Volatile
    var beforeTransaction: () -> Unit = {}

    /** The same as [beforeQuery], of each setting of this device, with its key. */
    @Volatile
    var beforeSetting: (key: String) -> Unit = {}

    /** The choice of the interface, for the graphs started from then on. */
    var interfaces: InterfaceChoices? = null

    /** The next profile to use is stored, then cannot be read by the graph. */
    fun failOnceTheProfileIsStored() {
        beforeQuery = { if (Throwable().stackTrace.any { call -> call.className == ProfileLanguage::class.java.name }) error("busy") }
    }

    /** The file of the database. */
    val database: File get() = SecondGraphContext().getDatabasePath(DB_NAME)

    override fun before() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = answers[request.route()]?.invoke() ?: MockResponse(code = 404)
        }
        server.start()
    }

    override fun after() {
        closing.countDown()
        graphs.forEach { it.close() }
        server.close()
        // The files of the test go next: a read under way would open the database again.
        io.awaitClosed()
    }

    /** Requests are told apart by path and `action`. */
    private fun RecordedRequest.route() = url.encodedPath + url.queryParameter("action")?.let { "#$it" }.orEmpty()

    fun answer(route: String, body: String) = answer(route) { MockResponse(body = body) }

    fun answer(route: String, response: () -> MockResponse) {
        answers[route] = response
    }

    /** Let go by the streams held, as the test ends. */
    private val closing = CountDownLatch(1)

    /** A stream that starts, by [start], and sends nothing more until the test ends: a channel still loading, which neither fails nor ends. */
    fun heldStream(start: String = ""): MockResponse = heldStream(closing, start)

    /** Answers [path] with the beginning of a list, the rest once [release] is down: a download under way. */
    fun holdList(path: String, release: CountDownLatch) = answer(path) {
        MockResponse.Builder().body(object : MockResponseBody {
            override val contentLength = -1L
            override fun writeTo(sink: BufferedSink) {
                sink.writeUtf8("#EXTM3U\n#EXTINF:-1,New\nhttp://stream.invalid/1\n")
                sink.flush()
                release.await(HANG_GUARD_MS, TimeUnit.MILLISECONDS)
            }
        }).build()
    }

    /** Writes in the database of the last graph started what the app has no way to. */
    fun write(sql: String) {
        drivers.last().execute(null, sql, 0)
    }

    /** The lists on their way, in the private folder of the importer. */
    fun lists(): List<File> = File(SecondGraphContext().cacheDir, "lists").listFiles().orEmpty().toList()

    fun address(path: String): String = server.url(path).toString()

    /** What was asked since the last call. */
    fun routes(): List<String> = generateSequence { server.takeRequest(0, TimeUnit.MILLISECONDS) }.map { it.route() }.toList()

    /** The app started on [key]: null for a Keystore that fails; [offersVault] is as in the app when null; [beforeOpening] may fail the opening of the database. The previous one, if any, is closed as a killed process. */
    fun start(key: VaultCipher? = AesGcmCipher.sessionKey(), offersVault: Boolean? = null, vaultOf: (VaultAccess) -> VaultAccess = { it }, isListPerSource: Boolean = IS_LIST_PER_SOURCE, beforeOpening: () -> Unit = {}): AppGraph {
        graphs.forEach { it.close() }
        return AppGraph(
            SecondGraphContext(),
            io,
            clock,
            Instant.fromEpochSeconds(1_700_000_000L),
            databaseName = DB_NAME,
            openDriver = { beforeOpening(); Watched(it.createDriver()).also(drivers::add) },
            deviceKey = object : DeviceKey {
                override fun existing() = key ?: error("keystore unavailable")
                override fun create() = key ?: error("keystore unavailable")
            },
            updateApiUrl = { updateApiUrl },
            refreshTasks = { _, kind -> if (kind == Refreshed.SOURCE) refreshTasks else guideTasks },
            elapsed = elapsed,
            offersVault = offersVault ?: IS_VAULT_OFFERED,
            vaultOf = vaultOf,
            interfaces = interfaces,
            isListPerSource = isListPerSource,
        ).also { graphs += it }
    }

    /** Waits until nothing runs in the background of the app any more. */
    fun awaitIdle() = io.awaitIdle()

    /** Ends the app and all that holds its database open, for a test to damage the file. */
    fun stop() {
        graphs.forEach { it.close() }
        // What runs is not stopped by it: a write that ends later would put back the file the test damaged.
        io.awaitIdle()
        drivers.forEach { it.close() }
        drivers.clear()
    }

    fun serveList(path: String = "/list.m3u", vararg names: String = arrayOf("Alpha", "Beta")) =
        answer(path, "#EXTM3U\n" + names.joinToString("") { "#EXTINF:-1 group-title=\"News\",$it\nhttp://stream.invalid/$it\n" })

    fun serveXtream(prefix: String = "/panel") {
        answer("$prefix/player_api.php", """{"user_info":{"auth":1,"status":"Active"}}""")
        answer("$prefix/player_api.php#get_live_categories", """[{"category_id":"1","category_name":"News"}]""")
        answer("$prefix/player_api.php#get_live_streams", """[{"stream_id":7,"name":"Gamma","category_id":"1"}]""")
    }

    fun servePortal(path: String = "/portal.php") {
        answer("$path#handshake", """{"js":{"token":"FICTIVE"}}""")
        answer("$path#get_profile", """{"js":{"id":"1"}}""")
        answer("$path#get_genres", """{"js":[{"id":"10","title":"News"}]}""")
        answer("$path#get_ordered_list", """{"js":{"total_items":"2","max_page_items":14,"data":[
            {"id":"1","name":"Delta","cmd":"ffmpeg http://localhost/ch/1_","tv_genre_id":"10"},
            {"id":"2","name":"Epsilon","cmd":"ffmpeg http://localhost/ch/2_","tv_genre_id":"10"}]}}""")
        answer("$path#create_link", """{"js":{"cmd":"ffmpeg http://stream.invalid/play?token=FICTIVE"}}""")
    }

    private inner class Watched(private val driver: SqlDriver) : SqlDriver by driver {
        override fun newTransaction(): QueryResult<Transacter.Transaction> {
            beforeTransaction()
            return driver.newTransaction()
        }

        override fun <R> executeQuery(
            identifier: Int?,
            sql: String,
            mapper: (SqlCursor) -> QueryResult<R>,
            parameters: Int,
            binders: (SqlPreparedStatement.() -> Unit)?,
        ): QueryResult<R> {
            beforeQuery(sql)
            if (binders != null && parameters == 1 && "FROM device_setting" in sql) Bound(beforeSetting).binders()
            return driver.executeQuery(identifier, sql, mapper, parameters, binders)
        }
    }

    /** Tells [onText] of each text that is bound to a query. */
    private class Bound(private val onText: (String) -> Unit) : SqlPreparedStatement {
        override fun bindBytes(index: Int, bytes: ByteArray?) = Unit
        override fun bindLong(index: Int, long: Long?) = Unit
        override fun bindDouble(index: Int, double: Double?) = Unit
        override fun bindBoolean(index: Int, boolean: Boolean?) = Unit
        override fun bindString(index: Int, string: String?) {
            string?.let(onText)
        }
    }

    companion object {
        private const val DB_NAME = "source-test.db"
        const val USER = "fictive-user"
        const val PASSWORD = "fictive-pass"
        const val MAC = "00:1A:79:0F:1C:7E"
        const val TIMEOUT_MS = HANG_GUARD_MS
    }
}

/**
 * Deletes the source [id] as its screen does, the main thread going on meanwhile as in the app: the deletion looks there at what is shown, and a test that
 * blocked that thread for it would never end.
 */
suspend fun AppGraph.deleteSource(id: String): SettingEnd = withTimeout(DELETION_MS) {
    val deletion = sourceManager.changeSource(id, SourceChange.Delete, pass = null)
    while (!deletion.isCompleted) {
        shadowOf(Looper.getMainLooper()).idle()
        delay(5)
    }
    deletion.await()
}

private const val DELETION_MS = 20_000L

/** Tells when nothing given to [delegate] runs any more: what an app that is closed cancels goes on for a while, and may open the database again as its file goes. */
internal class CountingDispatcher(private val delegate: CoroutineDispatcher) : CoroutineDispatcher() {
    private val running = AtomicInteger()

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        running.incrementAndGet()
        delegate.dispatch(context) {
            try {
                block.run()
            } finally {
                running.decrementAndGet()
            }
        }
    }

    fun awaitIdle(withinMs: Long = HANG_GUARD_MS) {
        val end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(withinMs)
        while (running.get() > 0) {
            check(System.nanoTime() < end) { "${running.get()} tasks of the app still run after $withinMs ms" }
            Thread.sleep(1)
        }
    }

    /** The same, once the app was closed: what it cancelled has little left to do, and a test that holds it back is to fail for it. */
    fun awaitClosed() = awaitIdle(CLOSED_WITHIN_MS)

    private companion object {
        const val CLOSED_WITHIN_MS = 20_000L
    }
}
