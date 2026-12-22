package io.github.zimbrel.qorvel.core.update

import java.io.File
import java.security.MessageDigest
import kotlin.system.exitProcess

/**
 * Checks a release's `qorvel-update.json` against the APKs next to it (`:core:checkUpdateManifest`): `<manifest> <folder of APKs>`.
 * Prints each problem and exits 1 when there is one.
 */
fun main(args: Array<String>) {
    val (manifest, folder) = args.toList().takeIf { it.size == 2 } ?: run {
        System.err.println("usage: <qorvel-update.json> <folder of APKs>")
        exitProcess(2)
    }
    val files = File(folder).listFiles { file -> file.extension == "apk" }.orEmpty()
        .associate { it.name to ApkFile(it.length(), sha256(it)) }
    val problems = UpdateManifestCheck.problems(File(manifest).readText(), files)
    problems.forEach { System.err.println("update manifest: $it") }
    if (problems.isNotEmpty()) exitProcess(1)
    println("update manifest: ${files.size} APK(s) agree with it")
}

private fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(BUFFER)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

private const val BUFFER = 64 * 1024
