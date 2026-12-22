package io.github.zimbrel.qorvel.ui

import io.github.zimbrel.qorvel.core.db.DriverFactory
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import io.github.zimbrel.qorvel.core.db.createDatabase

class TmpProbeTest {
    @Test
    fun probe() = runBlocking {
        val f = File(Files.createTempDirectory("p").toFile(), "v.db")
        val db = createDatabase(DriverFactory(f.path).createDriver())
        val r = (1..2).map { n -> async(Dispatchers.IO) { runCatching { repeat(200) { i -> db.transaction { db.deviceSettingQueries.replace("k$n-$i", "v", 1L) } } } } }.awaitAll()
        println("PROBE " + r.map { it.exceptionOrNull()?.let { e -> e.javaClass.name + ": " + e.message + " | " + e.stackTrace.take(6).joinToString(" < ") } })
        check(r.all { it.isSuccess }) { "PROBE " + r.map { it.exceptionOrNull()?.message } }
    }
}
