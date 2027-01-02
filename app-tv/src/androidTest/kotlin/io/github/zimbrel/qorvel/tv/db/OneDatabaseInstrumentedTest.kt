package io.github.zimbrel.qorvel.tv.db

import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.db.OpenedSource
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.secret.KeystoreCipher
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.mobile.MobileGraph
import io.github.zimbrel.qorvel.tv.AppGraph
import java.io.File
import java.net.InetAddress
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What was set on the interface of the TV is there on that of a finger, with the secrets of the sources, under the real Keystore: one database, that
 * one graph after the other opens, as one process after the other does.
 */
@RunWith(AndroidJUnit4::class)
class OneDatabaseInstrumentedTest {
    /** The files of the app of the tests stay out of it. */
    private class Apart(base: Context) : ContextWrapper(base) {
        private fun apart(name: String) = "one-database-$name"
        override fun getApplicationContext(): Context = this
        override fun getCacheDir(): File = File(super.getCacheDir(), "one-database").apply { mkdirs() }
        override fun getDatabasePath(name: String): File = super.getDatabasePath(apart(name))
        override fun deleteDatabase(name: String): Boolean = super.deleteDatabase(apart(name))
        override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?, errorHandler: DatabaseErrorHandler?): SQLiteDatabase =
            super.openOrCreateDatabase(apart(name), mode, factory, errorHandler)
    }

    private class Kept(val sources: List<Pair<String, String>>, val profiles: List<String>, val inUse: String, val favourites: List<String>)

    private val context = Apart(InstrumentationRegistry.getInstrumentation().targetContext)
    private val key = KeystoreCipher("qorvel-one-database-test")
    private val buildTime = Instant.fromEpochSeconds(1_700_000_000L)
    private val server = MockWebServer()

    @Before
    fun setUp() {
        context.deleteDatabase(DriverFactory.DATABASE_NAME)
        val list = "#EXTM3U\n#EXTINF:-1 group-title=\"News\",Alpha\nhttp://stream.invalid/1\n#EXTINF:-1 group-title=\"News\",Beta\nhttp://stream.invalid/2\n"
        server.enqueue(MockResponse(body = list))
        server.start(InetAddress.getByName("127.0.0.1"), 0)
    }

    @After
    fun tearDown() {
        server.close()
        context.deleteDatabase(DriverFactory.DATABASE_NAME)
        key.delete()
    }

    @Test
    fun whatIsSetOnTheTvIsThereForAFinger() {
        val before = onTheTv()
        assertEquals(1, before.sources.size)
        assertEquals("the default one and the new one", 2, before.profiles.size)
        assertEquals("Second", before.inUse)
        assertEquals(1, before.favourites.size)

        val after = forAFinger()

        assertEquals(before.sources, after.sources)
        assertEquals(before.profiles, after.profiles)
        assertEquals(before.inUse, after.inUse)
        assertEquals(before.favourites, after.favourites)
        assertEquals("the list was read once", 1, server.requestCount)
    }

    private fun onTheTv(): Kept = AppGraph(
        context, Dispatchers.IO, Clock.System, buildTime, deviceKey = key, updateApiUrl = { null }, refreshTasks = { _, _ -> null },
    ).use { graph ->
        // As the app does: the lists of a profile are made from then on.
        graph.start()
        waiting {
            val id = graph.sources.await().add("List", null, SourceSecrets.M3u(server.url("/list.m3u").toString()))
            graph.importer.await().import(id)
            check(graph.createProfile("Second").await().isMade)
            val second = graph.profiles().first { it.size == 2 }.single { it.name == "Second" }
            check(graph.useProfile(second.id).await())
            val alpha = graph.channelLists().filterNotNull().first { it.channels.size == 2 }.channels.entries.single { it.value.name == "Alpha" }.key
            graph.overlayEditor.await().profile(second.id).addFavourite(checkNotNull(graph.effectiveLists.await().delivered(alpha)))
            Kept(
                graph.sources.await().all().map { it.name to addressOf(graph.sources.await().open(it.id)) },
                graph.profiles().first().map { it.name },
                checkNotNull(graph.profile.value).name,
                graph.overlayEditor.await().profile(second.id).favourites().map { it.key },
            )
        }
    }

    private fun forAFinger(): Kept {
        // The graph follows its screens on the main thread, and reads its lists only while it is in front.
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        lateinit var graph: MobileGraph
        InstrumentationRegistry.getInstrumentation().runOnMainSync { graph = MobileGraph(context, buildTime, deviceKey = key, scope = scope).also { it.inFront(true) } }
        try {
            return waiting {
                val data = graph.data
                val viewer = data.viewers.also { data.database.await() }.current.filterNotNull().first().profile
                check(data.effectiveList(ListGrouping.PROVIDER).filterNotNull().first { it.channels.size == 2 }.channels.values.any { it.name == "Alpha" })
                Kept(
                    data.sources.await().all().map { it.name to addressOf(data.sources.await().open(it.id)) },
                    data.viewers.all.first().map { it.name },
                    viewer.name,
                    data.overlayEditor.await().profile(viewer.id).favourites().map { it.key },
                )
            }
        } finally {
            scope.cancel()
            graph.data.close()
        }
    }

    /** Out of the vault. */
    private fun addressOf(source: OpenedSource?): String = (source?.secrets as SourceSecrets.M3u).listUrl

    private fun <T> waiting(block: suspend CoroutineScope.() -> T): T = runBlocking { withTimeout(60_000, block) }
}
