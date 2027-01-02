package io.github.zimbrel.qorvel.tv.secret

import android.content.Context
import io.github.zimbrel.qorvel.core.secret.DeviceKey
import io.github.zimbrel.qorvel.core.secret.VaultStorage
import io.github.zimbrel.qorvel.tv.AppGraph
import io.github.zimbrel.qorvel.tv.NoRefreshTasks
import io.github.zimbrel.qorvel.tv.SecondGraphContext
import io.github.zimbrel.qorvel.tv.sources.CountingDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.time.Clock
import kotlin.time.Instant

/** A Keystore that fails leaves the app with a memory-only vault, exposed by AppGraph, and nothing in clear. */
@RunWith(RobolectricTestRunner::class)
class VaultFallbackTest {

    private val context: Context = SecondGraphContext()
    private val io = CountingDispatcher(Dispatchers.IO)
    private val graph = AppGraph(
        context,
        io,
        Clock.System,
        Instant.fromEpochSeconds(1_700_000_000L),
        databaseName = DB_NAME,
        deviceKey = object : DeviceKey {
            override fun existing() = throw IllegalStateException("keystore unavailable")
            override fun create() = throw IllegalStateException("keystore unavailable")
        },
        refreshTasks = { _, _ -> NoRefreshTasks },
    )

    @After
    fun tearDown() {
        graph.close()
        io.awaitIdle()
        context.deleteDatabase(DB_NAME)
    }

    @Test
    fun failingKeyFactoryOpensAMemoryOnlyVaultThatWritesNoRow() = runBlocking {
        graph.start()
        val vault = graph.vault.await()
        vault.put("src-1/pass", "fake-pass")

        assertEquals(VaultStorage.MEMORY_ONLY, vault.storage)
        assertEquals("fake-pass", vault.get("src-1/pass"))
        assertEquals(0, graph.database.await().sourceQueries.selectAllSecrets().executeAsList().size)
    }

    private companion object {
        const val DB_NAME = "vault-fallback-test.db"
    }
}
