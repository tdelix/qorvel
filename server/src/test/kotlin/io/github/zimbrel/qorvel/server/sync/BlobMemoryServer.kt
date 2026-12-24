package io.github.zimbrel.qorvel.server.sync

import io.github.zimbrel.qorvel.server.ServerConfig
import io.github.zimbrel.qorvel.server.ServerModule
import io.github.zimbrel.qorvel.server.startServer
import kotlinx.coroutines.runBlocking
import java.nio.file.Paths

/**
 * The real server in a JVM of its own, with the heap the test gives it ([BlobMemoryTest]): prints `PORT <n>`, then runs until its input ends.
 * Arguments: the data directory.
 */
fun main(args: Array<String>) {
    val server = startServer(
        ServerConfig(setOf(ServerModule.Sync), port = 0, dataDirectory = Paths.get(args[0]), creationCode = "a-creation-code-for-the-test", reservedBytes = 0),
        host = "127.0.0.1",
    )
    println("PORT ${runBlocking { server.port() }}")
    System.out.flush()
    while (System.`in`.read() >= 0) Unit
    server.stop()
}
