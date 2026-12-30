package io.github.zimbrel.qorvel.server.sync

import org.junit.rules.ExternalResource
import java.nio.file.Files
import java.nio.file.Path

/** The directories of one test, each a new one, deleted at its end whether it passed or not. A database left there holds its room as long as it is open: [database] is closed too. */
class TempDirectories : ExternalResource() {
    private val directories = mutableListOf<Path>()
    private val databases = mutableListOf<SyncDatabase>()

    operator fun invoke(): Path = Files.createTempDirectory("qorvel-test").also(directories::add)

    fun database(): SyncDatabase = SyncDatabase.open(invoke()).also(databases::add)

    override fun after() {
        databases.forEach(SyncDatabase::close)
        directories.forEach { it.toFile().deleteRecursively() }
    }
}
