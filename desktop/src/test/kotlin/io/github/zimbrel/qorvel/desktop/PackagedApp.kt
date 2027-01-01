package io.github.zimbrel.qorvel.desktop

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import com.sun.jna.Native
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.player.mpv.FakeMpvCore
import io.github.zimbrel.qorvel.tv.player.mpv.MpvLibrary
import io.github.zimbrel.qorvel.tv.player.mpv.MpvMissingException
import io.github.zimbrel.qorvel.tv.player.mpv.MpvPlaybackEngine
import java.io.File
import java.security.KeyStore
import java.util.Locale
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import javax.swing.SwingUtilities
import kotlin.system.exitProcess
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.impl.use
import org.jetbrains.skiko.MainUIDispatcher

/**
 * What [DesktopPackageTest] runs in place of the window, which needs a screen: the same session, over the classes and
 * the Java of the package alone. It says what it found, a `name=value` per line.
 */
object PackagedApp {
    /** The address of a list, the store that holds the certificate of its server and its password, where to draw the window. */
    @JvmStatic
    fun main(args: Array<String>) {
        val (list, store, password, picture) = args
        val build = BuildDate.read()
        say("version", build.version)
        say("packaged", System.getProperty("jpackage.app-version"))
        say("modules", ModuleLayer.boot().modules().map { it.name }.sorted().joinToString(","))
        say("authorities", trusting(null).acceptedIssuers.size)
        say("germany", LANGUAGES.joinToString(",") { Locale.Builder().setRegion("DE").build().getDisplayCountry(Locale.forLanguageTag(it)) })
        say("jna", Native.POINTER_SIZE)
        val instance = (OnlyInstance.take(DataFolder.current()) as Launch.First).instance
        // The library itself may not be here: it is looked for, and its place is taken.
        say("engine", runCatching(MpvLibrary::find).exceptionOrNull()?.takeUnless { it is MpvMissingException } ?: "looked for")
        val engines = DesktopEngines { streams, windows -> MpvPlaybackEngine(streams, windows) { FakeMpvCore(it).apply { isLasting = true } } }
        val session = DesktopSession(instance, build, warn = { say("warned", it) }, okHttp = clientTrusting(File(store), password), engineIn = engines::make)
        runBlocking {
            withTimeout(60_000) {
                session.data.open()
                val sources = session.data.sources.await()
                say("kept", sources.all().size)
                if (sources.all().isEmpty()) {
                    val source = sources.add("List", null, SourceSecrets.M3u(list))
                    say("imported", session.data.importer.await().import(source))
                }
            }
        }
        draw(session, File(picture))
        SwingUtilities.invokeAndWait(session::close)
        instance.close()
        say("closed", true)
        exitProcess(0)
    }

    private fun say(name: String, value: Any?) = println("$name=$value")

    private fun trusting(store: KeyStore?): X509TrustManager =
        TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(store) }.trustManagers.filterIsInstance<X509TrustManager>().single()

    private fun clientTrusting(store: File, password: String): OkHttpClient {
        val trust = trusting(KeyStore.getInstance(store, password.toCharArray()))
        val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
        return OkHttpClient.Builder().sslSocketFactory(tls.socketFactory, trust).build()
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun draw(session: DesktopSession, picture: File) {
        lateinit var scene: ImageComposeScene
        SwingUtilities.invokeAndWait { session.inFront(true); scene = ImageComposeScene(1280, 800, Density(1f), MainUIDispatcher) { DesktopRoot(session, DesktopBack()) {} } }
        // Its texts, its lists, its logos and what it plays come by themselves, some pictures later.
        var hasLogo = false
        var isPlaying = false
        for (frame in 0 until 1_000) {
            if (frame > 100 && hasLogo && isPlaying) break
            Thread.sleep(20)
            SwingUtilities.invokeAndWait {
                scene.render(frame * 16_000_000L).use { image ->
                    if (frame % 25 == 0) Bitmap.makeFromImage(image).use { shown -> hasLogo = (0 until shown.height step 4).any { y -> (0 until shown.width step 4).any { x -> shown.getColor(x, y) == LOGO } } }
                }
                isPlaying = session.playing.live.session?.playback?.value == LivePlayback.Playing
            }
        }
        say("logo", hasLogo)
        say("playing", isPlaying)
        SwingUtilities.invokeAndWait {
            picture.writeBytes(scene.render(17_000_000_000L).use { image -> image.encodeToData(EncodedImageFormat.PNG)!!.use { it.bytes } })
            scene.close()
        }
    }

    /** The colour of the logo the test gives. */
    const val LOGO = 0xFF00C040.toInt()

    private val LANGUAGES = listOf("en", "fr", "nl", "de", "es")
}
