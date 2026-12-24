package io.github.zimbrel.qorvel.core.db

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadSeries
import java.io.File
import java.sql.DriverManager
import java.util.Properties
import kotlin.random.Random
import kotlin.test.Test
import kotlin.time.Clock
import kotlin.time.measureTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.runBlocking

class SeriesImportBenchTest {
    private val words = "une série où l’été revient après la crue des habitants dans la vallée perdue avec sa fille et une carte dessinée par son père".split(' ')

    private fun text(length: Int, random: Random) = buildString { while (this.length < length) append(words.random(random)).append(' ') }.take(length)

    private fun catalogue(length: Int) = Random(7).let { random ->
        (1..30_000).shuffled(random).map { ReadSeries("${it + 1000}", "FR - Série fictive ${text(12, random)}", "${it % 60}", "http://posters.fictive.example/images/$it-${random.nextInt()}.jpg", if (length == 0) null else text(length, random)) }
    }

    @Test
    fun bench() = runBlocking {
        for ((round, length) in listOf(300, 0, 300, 500, 0, 300, 500).withIndex()) run(round, length)
    }

    private suspend fun run(round: Int, length: Int) {
        val file = File.createTempFile("bench", ".db").also { it.delete() }
        val url = "jdbc:sqlite:${file.path}"
        DriverManager.getConnection(url).use { it.createStatement().use { s -> s.execute("PRAGMA journal_mode=WAL") } }
        val driver = JdbcSqliteDriver(url, Properties(), QorvelDatabase.Schema)
        val database = createDatabase(driver)
        val store = SeriesStore(database, CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), Dispatchers.IO), Clock.System, Dispatchers.IO)
        val id = SourceStore(database, Clock.System).add(SourceType.XTREAM, "Fictive", SourceAddress("example.invalid"))
        val categories = (0 until 60).map { ReadCategory("$it", "Category $it", it) }
        val first = catalogue(length)
        val changed = first.mapIndexed { index, it -> if (index % 100 == 0 && it.summary != null) it.copy(summary = it.summary!!.reversed()) else it }
        // A reader that stays keeps the log from starting again: its size is all that was written.
        suspend fun step(name: String, series: List<ReadSeries>) {
            DriverManager.getConnection(url).use { held ->
                held.createStatement().use { it.executeQuery("PRAGMA wal_checkpoint(TRUNCATE)").close() }
                held.autoCommit = false
                val statement = held.createStatement()
                statement.executeQuery("SELECT count(*) FROM source").next()
                val time = measureTime { checkNotNull(store.write(id, categories, series.asFlow())) }
                val written = File(file.path + "-wal").length()
                held.rollback()
                held.autoCommit = true
                statement.executeQuery("PRAGMA wal_checkpoint(TRUNCATE)").close()
                println("BENCH round=$round summary=$length $name ms=${time.inWholeMilliseconds} writtenKB=${written / 1024} fileKB=${file.length() / 1024}")
            }
        }
        step("first", first)
        step("again", first)
        step("onePercent", changed)
        driver.close()
        listOf("", "-wal", "-shm").forEach { File(file.path + it).delete() }
    }
}
