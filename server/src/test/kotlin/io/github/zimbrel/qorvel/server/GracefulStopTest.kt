package io.github.zimbrel.qorvel.server

import io.github.zimbrel.qorvel.server.sync.SyncDatabase
import io.github.zimbrel.qorvel.server.sync.SyncStore
import io.github.zimbrel.qorvel.server.sync.encodeBase64Url
import io.github.zimbrel.qorvel.server.sync.fakeKeyring
import io.github.zimbrel.qorvel.server.sync.randomHash
import io.github.zimbrel.qorvel.server.sync.randomId
import io.github.zimbrel.qorvel.server.sync.tempDirectory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/**
 * The server as `docker stop` meets it: a process of its own, given a real SIGTERM while a request is half received. The request
 * must end with its answer, the database must be closed (no write-ahead log left to replay), and the exit code must be that of a
 * process ended by SIGTERM, 128 + 15.
 */
class GracefulStopTest {
    private val code = "graceful-stop-creation-code"

    @Test
    fun probeDelays() {
        val r = listOf(800L, 1000L, 1500L).map { d -> d to runCatching { attempt(d) }.getOrElse { "ERR" + it.message?.take(40) } }
        org.junit.Assert.fail("RESULTS " + r.joinToString(";") { it.first.toString() + "=" + it.second })
    }

    private fun attempt(delay: Long): String {
        val data = tempDirectory()
        val port = ServerSocket(0).use { it.localPort }
        val java = System.getProperty("java.home") + "/bin/java"
        val builder = ProcessBuilder(java, "-cp", System.getProperty("java.class.path"), "io.github.zimbrel.qorvel.server.MainKt")
        builder.environment().apply { put("QORVEL_MODULES", "sync"); put("QORVEL_PORT", port.toString()); put("QORVEL_DATA", data.toString()); put("QORVEL_CREATION_CODE", code) }
        builder.redirectErrorStream(true).redirectOutput(File("/dev/null"))
        val process = builder.start()
        try {
            waitForPort(port)
            val vault = randomId()
            val payload = """{"vault":"$vault","device":"${randomId()}","recoveryTokenHash":"${encodeBase64Url(randomHash())}","keyring":"${encodeBase64Url(fakeKeyring(vault, 1))}"}""".toByteArray()
            return Socket("127.0.0.1", port).use { socket ->
                socket.soTimeout = 20_000
                val out = socket.getOutputStream()
                out.write(("POST /api/v1/vaults HTTP/1.1\r\nHost: localhost\r\nX-QorveL-Creation-Code: $code\r\nContent-Type: application/json\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n").toByteArray())
                out.write(payload, 0, payload.size / 2); out.flush()
                Thread.sleep(300)
                process.destroy()
                Thread.sleep(delay)
                runCatching { out.write(payload, payload.size / 2, payload.size - payload.size / 2); out.flush() }
                socket.getInputStream().readBytes().toString(Charsets.UTF_8).take(12)
            }
        } finally {
            if (process.isAlive) process.destroyForcibly().waitFor()
        }
    }

    @Test
    fun aRequestUnderWayEndsAndTheDatabaseIsClosedWhenTheProcessIsTerminated() {
        val data = tempDirectory()
        val log = Files.createTempFile("qorvel-server", ".log")
        val port = ServerSocket(0).use { it.localPort }
        val java = System.getProperty("java.home") + "/bin/java"
        val builder = ProcessBuilder(java, "-cp", System.getProperty("java.class.path"), "io.github.zimbrel.qorvel.server.MainKt")
        builder.environment().apply {
            put("QORVEL_MODULES", "sync")
            put("QORVEL_PORT", port.toString())
            put("QORVEL_DATA", data.toString())
            put("QORVEL_CREATION_CODE", code)
        }
        builder.redirectErrorStream(true).redirectOutput(log.toFile())
        val process = builder.start()
        try {
            waitForPort(port)
            val vault = randomId()
            val payload = """{"vault":"$vault","device":"${randomId()}","recoveryTokenHash":"${encodeBase64Url(randomHash())}","keyring":"${encodeBase64Url(fakeKeyring(vault, 1))}"}""".toByteArray()
            Socket("127.0.0.1", port).use { socket ->
                socket.soTimeout = 20_000
                val out = socket.getOutputStream()
                val head = "POST /api/v1/vaults HTTP/1.1\r\nHost: localhost\r\nX-QorveL-Creation-Code: $code\r\n" +
                    "Content-Type: application/json\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n"
                out.write(head.toByteArray())
                out.write(payload, 0, payload.size / 2)
                out.flush()
                Thread.sleep(300)
                // Process.destroy() is SIGTERM on Linux: what `docker stop` sends.
                process.destroy()
                // Past the 500 ms that Ktor leaves a request when it stops by itself, within the 2 s that `RunningServer.stop` leaves.
                Thread.sleep(1_000)
                out.write(payload, payload.size / 2, payload.size - payload.size / 2)
                out.flush()
                val answer = socket.getInputStream().readBytes().toString(Charsets.UTF_8)
                assertTrue(answer, answer.startsWith("HTTP/1.1 201"))
                assertTrue(answer, answer.contains("\"deviceToken\":\""))
            }
            assertTrue("the process ends by itself", process.waitFor(20, TimeUnit.SECONDS))
            assertEquals(143, process.exitValue())
            val leftovers = Files.list(data).use { files -> files.map { it.fileName.toString() }.toList() }
            assertFalse("no write-ahead log to replay: $leftovers", leftovers.any { it.endsWith("-wal") })
            SyncDatabase.open(data).use { db -> assertNotNull("the vault answered 201 is stored", SyncStore(db.database).keyringInForce(vault)) }
        } finally {
            if (process.isAlive) process.destroyForcibly().waitFor()
            if (process.exitValue() != 143) println(Files.readString(log))
        }
    }

    private fun waitForPort(port: Int) {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(40)
        while (System.nanoTime() < end) {
            try {
                Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 500) }
                return
            } catch (_: Exception) {
                Thread.sleep(200)
            }
        }
        error("the server did not listen within 40 s")
    }
}
