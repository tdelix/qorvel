package io.github.zimbrel.qorvel.ui

import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.DeviceKey
import io.github.zimbrel.qorvel.core.secret.VaultCipher
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.time.Clock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.io.files.Path
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient

class TmpProbeTest {
    @Test
    fun probe() = runBlocking {
        val dir = Files.createTempDirectory("p").toFile()
        val server = MockWebServer().also { it.start() }
        repeat(4) { server.enqueue(MockResponse.Builder().body("#EXTM3U\n#EXTINF:-1,Alpha\nhttp://s.invalid/1\n").build()) }
        val key = object : DeviceKey {
            var s: VaultCipher? = null
            override fun existing() = s
            override fun create() = AesGcmCipher.sessionKey().also { s = it }
        }
        val d = AppData({ DriverFactory(File(dir, "v.db").path).createDriver() }, key, OkHttpClient(), Path(dir.path), Dispatchers.IO, Clock.System, "1.0", { true }, MutableStateFlow(true), MutableStateFlow(true))
        val a = d.sources.await().add("A", null, SourceSecrets.M3u(server.url("/a").toString()))
        val b = d.sources.await().add("B", null, SourceSecrets.M3u(server.url("/b").toString()))
        val r = listOf(a, b).map { id -> async { runCatching { d.importer.await().import(id) } } }.awaitAll()
        d.close()
        check(r.all { it.isSuccess }) { "PROBE " + r.map { it.exceptionOrNull()?.let { e -> generateSequence<Throwable>(e) { it.cause }.joinToString(" <- ") { x -> x.javaClass.name + ":" + x.message } + " @ " + e.stackTrace.take(8).joinToString(" < ") } } }
    }
}
