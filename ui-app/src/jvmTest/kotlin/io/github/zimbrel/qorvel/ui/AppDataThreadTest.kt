package io.github.zimbrel.qorvel.ui

import app.cash.sqldelight.Query
import app.cash.sqldelight.Transacter
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer

/** The screens ask from the main thread: the database is never read there, however short it is. Fictive values only. */
class AppDataThreadTest {
    private val threads = CopyOnWriteArraySet<Thread>()
    private val support = TestAppData(opened = { driver -> Watched(driver) { threads += Thread.currentThread() } })
    private val server = MockWebServer()

    private class Watched(private val driver: SqlDriver, private val used: () -> Unit) : SqlDriver by driver {
        override fun <R> executeQuery(identifier: Int?, sql: String, mapper: (SqlCursor) -> QueryResult<R>, parameters: Int, binders: (SqlPreparedStatement.() -> Unit)?): QueryResult<R> {
            used()
            return driver.executeQuery(identifier, sql, mapper, parameters, binders)
        }

        override fun execute(identifier: Int?, sql: String, parameters: Int, binders: (SqlPreparedStatement.() -> Unit)?): QueryResult<Long> {
            used()
            return driver.execute(identifier, sql, parameters, binders)
        }

        override fun newTransaction(): QueryResult<Transacter.Transaction> {
            used()
            return driver.newTransaction()
        }

        override fun addListener(vararg queryKeys: String, listener: Query.Listener) = driver.addListener(*queryKeys, listener = listener)
        override fun removeListener(vararg queryKeys: String, listener: Query.Listener) = driver.removeListener(*queryKeys, listener = listener)
        override fun notifyListeners(vararg queryKeys: String) = driver.notifyListeners(*queryKeys)
    }

    @AfterTest
    fun stop() {
        support.close()
        server.close()
    }

    @Test
    fun whatTheScreensAskForIsReadOffTheirThread() = runBlocking {
        withTimeout(60_000) {
            server.enqueue(MockResponse.Builder().body("#EXTM3U\n#EXTINF:-1,\nhttp://s.invalid/1\n#EXTINF:-1,Beta\nhttp://s.invalid/2\n").build())
            server.start()
            val data = support.data
            val source = data.sources.await().add("List", null, SourceSecrets.M3u(server.url("/a.m3u").toString()))
            data.importer.await().import(source)
            data.liveGroups().first { !it.isNullOrEmpty() }
            threads.clear()

            data.profileId()
            data.hiddenItems().first()
            data.channelNames(source)
            data.hidesAdults().first()
            assertFalse(Thread.currentThread() in threads, "read on the thread that asks")
        }
    }
}
