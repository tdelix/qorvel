package io.github.zimbrel.qorvel.desktop

import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.security.KeyStore
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.copyToRecursively
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okio.Buffer

/**
 * The app with the only modules of Java that its packages keep, over an empty data folder: everything else runs on a whole Java, and does not see
 * one that was left out. `:desktop:packageTest` runs the image that is packaged, with its launcher, its Java and its archives; `:desktop:test`, which
 * does not wait for one, runs the same on the Java of the build held to these modules.
 */
@OptIn(ExperimentalPathApi::class)
class DesktopPackageTest {
    private val folder: Path = Files.createTempDirectory("desktop-package")
    private val store: File = folder.resolve("server.p12").toFile()
    private val server = MockWebServer()
    private val asked = CopyOnWriteArrayList<String>()
    private lateinit var app: List<String>

    @BeforeTest
    fun start() {
        app = System.getProperty("qorvel.image")?.let { launcherOf(Paths.get(it)) } ?: listOf(
            Paths.get(System.getProperty("java.home"), "bin", "java").toString(), "--limit-modules", System.getProperty("qorvel.modules"),
            "-Djava.awt.headless=true", "-cp", System.getProperty("java.class.path"), PackagedApp::class.java.name,
        )
        server.useHttps(certified())
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                asked += request.target
                return when (request.target) {
                    "/list.m3u" -> MockResponse(body = "#EXTM3U\n#EXTINF:-1 group-title=\"News\" tvg-logo=\"${server.url("/logo.png")}\",Channel 1\n${server.url("/1.ts")}")
                    "/logo.png" -> MockResponse.Builder().addHeader("Content-Type", "image/png").body(logo()).build()
                    // A minute of it.
                    else -> MockResponse.Builder().addHeader("Content-Type", "video/mp2t").body(Buffer().write(ByteArray(1_200 * 1_024))).throttleBody(1_024, 50, TimeUnit.MILLISECONDS).build()
                }
            }
        }
        server.start()
    }

    private fun logo() = Buffer().also { png ->
        val image = BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB).apply { createGraphics().apply { color = Color(PackagedApp.LOGO); fillRect(0, 0, 64, 64) } }
        ImageIO.write(image, "png", png.outputStream())
    }

    /** The launcher runs the main class of a file beside its archives: that of a copy of the image names [PackagedApp]. */
    private fun launcherOf(built: Path): List<String> {
        val image = folder.resolve("qorvel")
        built.copyToRecursively(image, followLinks = false, overwrite = false)
        val settings = image.resolve("lib/app/qorvel.cfg")
        val lines = Files.readAllLines(settings)
        assertEquals(1, lines.count { it.startsWith("app.mainclass=") })
        val tests = Paths.get(PackagedApp::class.java.protectionDomain.codeSource.location.toURI())
        Files.write(settings, lines.flatMap {
            when {
                it.startsWith("app.mainclass=") -> listOf("app.mainclass=${PackagedApp::class.java.name}", "app.classpath=$tests")
                it == "[JavaOptions]" -> listOf(it, "java-options=-Djava.awt.headless=true")
                else -> listOf(it)
            }
        })
        return listOf(image.resolve("bin/qorvel").toString())
    }

    @AfterTest
    fun stop() {
        server.close()
        folder.toFile().deleteRecursively()
    }

    /** A key on an elliptic curve, as most servers have: Java keeps what speaks to them in a module apart. */
    private fun certified() = SSLContext.getInstance("TLS").apply {
        val keytool = ProcessBuilder(
            Paths.get(System.getProperty("java.home"), "bin", "keytool").toString(), "-genkeypair", "-alias", "server", "-keyalg", "EC", "-groupname", "secp256r1",
            "-dname", "CN=localhost", "-ext", "san=dns:localhost,ip:127.0.0.1", "-validity", "2", "-storetype", "PKCS12", "-keystore", store.path, "-storepass", PASSWORD,
        ).redirectErrorStream(true).start()
        val said = keytool.inputStream.bufferedReader().readText()
        assertEquals(0, keytool.waitFor(), said)
        val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(KeyStore.getInstance(store, PASSWORD.toCharArray()), PASSWORD.toCharArray()) }
        init(keys.keyManagers, null, null)
    }.socketFactory

    /** What the app said, once it has ended by itself without an error. */
    private fun launch(): Map<String, String> {
        val out = folder.resolve("out.txt").toFile()
        val picture = File(System.getProperty("qorvel.captures"), "package.png").also { it.parentFile.mkdirs() }
        val launched = ProcessBuilder(app + listOf(server.url("/list.m3u").toString(), store.path, PASSWORD, picture.path))
            .redirectErrorStream(true).redirectOutput(out)
            .apply { environment()["XDG_DATA_HOME"] = folder.resolve("data").toString() }.start()
        val hasEnded = launched.waitFor(2, TimeUnit.MINUTES)
        if (!hasEnded) launched.destroyForcibly()
        assertTrue(hasEnded, "still running: ${out.readText()}")
        assertEquals(0, launched.exitValue(), out.readText())
        return out.readLines().filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
    }

    @Test
    fun withTheJavaOfItsPackagesTheAppOpensItsDatabaseAndDownloadsAndPlaysAListOverHttps() {
        val first = launch()
        assertEquals("0", first["kept"])
        assertEquals(listOf("/1.ts", "/list.m3u", "/logo.png"), asked.sorted())
        assertEquals("looked for", first["engine"], "that of the system, through JNA")
        assertEquals("true", first["playing"], "through the relay of the streams")
        assertEquals("true", first["logo"])
        assertEquals(null, first["warned"])
        assertTrue(Files.size(folder.resolve("data/qorvel/${DesktopSession.DATABASE_FILE}")) > 0)
        assertTrue(first.getValue("authorities").toInt() > 50, "the authorities that public servers are certified by: ${first["authorities"]}")
        assertEquals("Germany,Allemagne,Duitsland,Deutschland,Alemania", first["germany"], "the names Java has in the languages of the app")
        if (System.getProperty("qorvel.image") != null) assertEquals(first["packaged"], first["version"], "the version the app says is that of its package")

        val second = launch()
        assertEquals("1", second["kept"], "the source is there at the next launch")
        assertEquals(1, asked.count { it == "/list.m3u" })
    }

    private companion object {
        const val PASSWORD = "for-the-test"
    }
}
