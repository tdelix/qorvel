package io.github.zimbrel.qorvel.tv.update

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.NetConfig
import io.github.zimbrel.qorvel.core.update.UpdateOffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.InetAddress
import java.security.MessageDigest

/**
 * Reads real archives through the system's [android.content.pm.PackageManager] on API 24:
 * `GET_SIGNATURES`, the only path Android 7 has. `update/other-key.apk` is an empty APK of the app's
 * package, signed by a key generated for this test (`update-fixture/make-other-key-apk.sh`).
 */
@RunWith(AndroidJUnit4::class)
class ApkInspectorInstrumentedTest {

    private val testContext: Context = InstrumentationRegistry.getInstrumentation().context
    private val appContext: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val inspector = AndroidApkInspector(appContext.packageManager, appContext.packageName)
    private val dir = File(appContext.cacheDir, "a20-test")
    private val server = MockWebServer()

    @Before
    fun setUp() = server.start(InetAddress.getByName(LOOPBACK), 0)

    @After
    fun tearDown() {
        server.close()
        dir.deleteRecursively()
        File(appContext.cacheDir, OTHER_KEY_FILE).delete()
    }

    @Test
    fun theInstalledArchiveCarriesTheInstalledCertificate() {
        val installed = checkNotNull(inspector.installed()) { "installed app illegible" }
        val archive = checkNotNull(inspector.archive(File(appContext.packageCodePath))) { "installed archive illegible" }

        assertEquals(PACKAGE, archive.packageName)
        assertNotNull(installed.certificateSha256)
        assertEquals(installed.certificateSha256, archive.certificateSha256)
    }

    @Test
    fun anArchiveSignedByAnotherKeyIsReadWithItsOwnCertificate() {
        val archive = checkNotNull(inspector.archive(otherKeyApk())) { "other-key.apk illegible" }

        assertEquals(PACKAGE, archive.packageName)
        assertEquals(1L, archive.versionCode)
        assertNotNull(archive.certificateSha256)
        assertNotEquals(inspector.installed()?.certificateSha256, archive.certificateSha256)
    }

    @Test
    fun theDownloaderRefusesAnArchiveSignedByAnotherKey() = runBlocking {
        val bytes = otherKeyApk().readBytes()
        server.enqueue(MockResponse.Builder().body(Buffer().write(bytes)).build())
        val okHttp = OkHttpClient()
        val net = NetClient(okHttp, NetConfig(appVersion = "test"), Dispatchers.IO)
        val offer = UpdateOffer(
            versionCode = 1,
            versionName = "0.0.1",
            abi = "universal",
            apkUrl = "http://$LOOPBACK:${server.port}/qorvel.apk",
            size = bytes.size.toLong(),
            sha256 = sha256Of(bytes),
            assetDigest = null,
        )

        val result = UpdateDownloader(net, dir, inspector, Dispatchers.IO).download(offer)

        net.close()
        assertEquals(UpdateDownload.Refused(DownloadRefusal.OTHER_CERTIFICATE), result)
        assertEquals(emptyList<String>(), dir.list().orEmpty().toList())
    }

    // Copied out of the test APK's assets: the system parser reads a file path.
    private fun otherKeyApk(): File {
        val file = File(appContext.cacheDir, OTHER_KEY_FILE)
        testContext.assets.open("update/other-key.apk").use { input -> file.outputStream().use { input.copyTo(it) } }
        return file
    }

    private companion object {
        const val PACKAGE = "io.github.zimbrel.qorvel"
        const val LOOPBACK = "127.0.0.1"
        const val OTHER_KEY_FILE = "other-key.apk"

        fun sha256Of(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
