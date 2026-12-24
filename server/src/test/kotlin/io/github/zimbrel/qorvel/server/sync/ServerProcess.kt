package io.github.zimbrel.qorvel.server.sync

import java.nio.file.Files
import java.nio.file.Path

/** The server, or one of its commands ([args]), in a process of its own that a test can kill, started from [from]. */
internal fun serverProcess(data: Path, vararg args: String, from: Path = data): Process {
    val java = System.getProperty("java.home") + "/bin/java"
    val builder = ProcessBuilder(java, "-cp", System.getProperty("java.class.path"), "io.github.zimbrel.qorvel.server.MainKt", *args)
    builder.environment().putAll(mapOf("QORVEL_MODULES" to "sync", "QORVEL_PORT" to "0", "QORVEL_DATA" to data.toString(), "QORVEL_CREATION_CODE" to "the code of the tests"))
    return builder.directory(from.toFile()).redirectErrorStream(true).redirectOutput(Files.createTempFile("qorvel-server", ".log").toFile()).start()
}
