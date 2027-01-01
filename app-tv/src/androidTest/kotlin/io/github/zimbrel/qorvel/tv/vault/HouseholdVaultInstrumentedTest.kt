package io.github.zimbrel.qorvel.tv.vault

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.overlay.DeviceIdStore
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.secret.KeystoreCipher
import io.github.zimbrel.qorvel.core.vault.HouseholdVault
import io.github.zimbrel.qorvel.core.vault.ShownWords
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.core.vault.WordsCheck
import io.github.zimbrel.qorvel.tv.AppGraph
import java.io.File
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The vault of the household as the settings make it, on the device: its words from the native library, its keys under the Keystore, its rows in the
 * file of a database. No storage of the network is known to it. The app does not offer it: this test alone has it do so. Fictive values only.
 */
@RunWith(AndroidJUnit4::class)
class HouseholdVaultInstrumentedTest {
    private val apart = Apart(InstrumentationRegistry.getInstrumentation().targetContext)
    private var driver: SqlDriver? = null
    private var graph: AppGraph? = null

    @Before
    fun forget() {
        apart.deleteDatabase(DATABASE)
        apart.folder.deleteRecursively()
        KeystoreCipher(KEY).delete()
    }

    @After
    fun cleanUp() {
        leave()
        forget()
    }

    /** One launch of the app, on what the one before left, up to its first screen: the profile in use is known by then, and says who may make a vault. */
    private suspend fun launch(): AppGraph {
        leave()
        return AppGraph(
            apart, Dispatchers.IO, Clock.System, Instant.fromEpochSeconds(1_700_000_000L), DATABASE,
            openDriver = { factory -> factory.createDriver().also { driver = it } },
            deviceKey = KeystoreCipher(KEY),
            updateApiUrl = { null },
            offersVault = true,
        ).also {
            graph = it
            it.database.await()
        }
    }

    /** As the end of the process does, the file of the database included. */
    private fun leave() {
        graph?.close()
        graph = null
        driver?.close()
        driver = null
    }

    private val AppGraph.offered get() = checkNotNull(householdVault)

    private fun ShownWords.answer() = asked.map { words[it - 1] }

    private suspend fun AppGraph.makeTheVault() = checkNotNull(offered.prepare(null)).use { assertEquals(WordsCheck.MADE, it.confirm(it.answer())) }

    private suspend fun AppGraph.vaultId() = checkNotNull(database.await().vaultQueries.selectOne().executeAsOneOrNull()).vault_id

    /** This device as the vault, opened with its keys, has it. */
    private suspend fun AppGraph.member() = database.await().let { database ->
        val identity = DeviceIdStore(DeviceSettingStore(database, clock), Dispatchers.IO).loadOrCreate()
        HouseholdVault(database, vault.await(), identity, clock, Dispatchers.IO).members().single()
    }

    @Test
    fun aVaultMadeOnTheDeviceIsOpenAtTheNextLaunch() = runBlocking<Unit> {
        val first = launch()
        assertEquals(VaultState.NONE, first.offered.state())
        first.makeTheVault()
        assertEquals(VaultState.OPEN, first.offered.state())
        val id = first.vaultId()
        val member = first.member()

        val next = launch()
        assertEquals("at the next launch", VaultState.OPEN, next.offered.state())
        assertArrayEquals(id, next.vaultId())
        assertEquals(member, next.member())
        assertTrue(member.isActive && member.isThisOne)
        assertNull("one vault for a device", next.offered.prepare(null))
    }

    /** What the device is, asked of Android in another way than the app does: Amazon has its players declare it. */
    @Test
    fun theVaultKnowsThisDeviceForThePlatformItIs() = runBlocking<Unit> {
        val expected = if (apart.packageManager.hasSystemFeature("amazon.hardware.fire_tv")) "fire-tv" else "android-tv"
        val graph = launch()
        graph.makeTheVault()
        assertEquals(expected, graph.member().platform)
    }

    @Test
    fun aChildWhoIsRefusedWritesNothing() = runBlocking<Unit> {
        val graph = launch()
        // All that the app writes of itself to get there is written by then.
        val ofTheAdult = checkNotNull(graph.offered.prepare(null))
        assertTrue(graph.createProfile("Child", Pin.of(CODE)).await().isMade)
        val child = graph.profiles().first { all -> all.any { it.isChild } }.single { it.isChild }.id
        assertTrue(graph.useProfile(child).await())
        val rows = rows()
        val files = files()

        assertNull(graph.offered.prepare(null))
        val answer = ofTheAdult.use { it.confirm(it.answer()) }

        assertEquals("tables written", emptySet<String>(), changed(rows, rows()))
        assertEquals("files written", emptySet<String>(), changed(files, files()))
        assertEquals(WordsCheck.REFUSED, answer)
        assertEquals(VaultState.NONE, graph.offered.state())

        // With its PIN it makes one, and that shows in the very same rows.
        val pass = (graph.pin(child).attempt(checkNotNull(Pin.of(CODE))) as PinAttempt.Right).pass
        checkNotNull(graph.offered.prepare(pass)).use { assertEquals(WordsCheck.MADE, it.confirm(it.answer())) }
        assertTrue(changed(rows, rows()).containsAll(setOf("vault", "keyring", "source_secret")))
    }

    /** The names of what is not the same in both, or only in one. */
    private fun <T> changed(before: Map<String, T>, after: Map<String, T>) = (before.keys + after.keys).filter { before[it] != after[it] }.toSet()

    /** Every row of the database, by table. The virtual tables are left out: what they hold is in others. */
    private fun rows(): Map<String, List<String>> =
        texts("SELECT name FROM sqlite_master WHERE type = 'table' AND sql NOT LIKE 'CREATE VIRTUAL%'").associateWith { table ->
            val columns = texts("PRAGMA table_info(\"$table\")", column = 1)
            texts("SELECT ${columns.joinToString(" || ',' || ") { "quote(\"$it\")" }} FROM \"$table\" ORDER BY 1")
        }

    private fun texts(sql: String, column: Int = 0): List<String> = checkNotNull(driver).executeQuery(
        null,
        sql,
        { cursor -> QueryResult.Value(buildList { while (cursor.next().value) add(checkNotNull(cursor.getString(column))) }) },
        0,
    ).value

    private fun files(): Map<String, List<Byte>?> =
        apart.folder.walkTopDown().associate { it.relativeTo(apart.folder).path to if (it.isFile) it.readBytes().toList() else null }

    /** Beside the app that runs already: what this one keeps in files goes to a [folder] of its own. */
    private class Apart(app: Context) : ContextWrapper(app) {
        val folder = File(app.filesDir, "household-vault-test")

        private fun own(name: String) = File(folder, name).apply { mkdirs() }

        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = own("files")
        override fun getCacheDir(): File = own("cache")
        override fun getNoBackupFilesDir(): File = own("no-backup")
        override fun getExternalFilesDir(type: String?): File = own("external/${type.orEmpty()}")
    }

    private companion object {
        const val DATABASE = "household-vault-test.db"
        const val KEY = "qorvel-household-vault-test"
        const val CODE = "2468"
    }
}
