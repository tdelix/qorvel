package io.github.zimbrel.qorvel.tv

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.update.Abi
import io.github.zimbrel.qorvel.mobile.MainActivity as TouchActivity
import io.github.zimbrel.qorvel.tv.entry.TouchReleasesApplication
import io.github.zimbrel.qorvel.tv.update.InstallStatusReceiver
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The in-app update of the build that has one, on the interface of a finger: the same releases, the same checks of the file as on the TV. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "fr-w360dp-h800dp", application = TouchReleasesApplication::class)
class TouchUpdateTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val app: TouchReleasesApplication = ApplicationProvider.getApplicationContext()
    private val server = MockWebServer()
    private val asked = CopyOnWriteArrayList<String>()
    private val apk = "not the application".encodeToByteArray()

    /** What the release says of its file. */
    private var announced = "a".repeat(64)

    @Before
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                asked += request.target
                return when (request.target) {
                    "/repos/zimbrel/qorvel/releases/latest" -> release()
                    "/manifest" -> manifest()
                    "/apk" -> MockResponse(body = apk.decodeToString())
                    else -> MockResponse(code = 404)
                }
            }
        }
        server.start()
        app.updateApiUrl = server.url("").toString().removeSuffix("/")
        shadowOf(app.packageManager).setCanRequestPackageInstalls(true)
    }

    @After
    fun tearDown() = server.close()

    private fun release() = MockResponse(
        body = """{"tag_name":"v9","prerelease":false,"draft":false,"assets":[
            {"name":"qorvel-update.json","browser_download_url":"${server.url("/manifest")}","size":1},
            {"name":"qorvel.apk","browser_download_url":"${server.url("/apk")}","size":${apk.size}}]}""",
    )

    /** The next version for the ABI the installed versionCode names. */
    private fun manifest(): MockResponse {
        @Suppress("DEPRECATION")
        val installed = app.packageManager.getPackageInfo(app.packageName, 0).versionCode
        val next = (installed / 10 + 1) * 10 + installed % 10
        return MockResponse(
            body = """{"format":1,"apks":[{"abi":"${checkNotNull(Abi.ofVersionCode(installed)).id}","versionCode":$next,"versionName":"9.0.0",
                "file":"qorvel.apk","size":${apk.size},"sha256":"$announced"}]}""",
        )
    }

    private fun install() {
        compose.waitUntilExactlyOneExists(hasText("Mise à jour disponible"), HANG_GUARD_MS)
        assertEquals("the file waits for the user", listOf("/repos/zimbrel/qorvel/releases/latest", "/manifest"), asked.toList())
        compose.onNode(hasText("Installer") and hasClickAction()).performClick()
        compose.waitUntilExactlyOneExists(hasText("Le fichier téléchargé a été refusé, car il n’a pas pu être vérifié."), HANG_GUARD_MS)
        assertEquals("/apk", asked.last())
        assertTrue("nothing is left of it", app.cacheDir.resolve("updates").listFiles().orEmpty().isEmpty())
        assertTrue("nothing is given to the system", app.packageManager.packageInstaller.mySessions.isEmpty())
    }

    @Test
    fun aVersionServedIsOfferedAndAFileOfAnotherDigestIsRefused() {
        ActivityScenario.launch(TouchActivity::class.java).use { install() }
    }

    /** The digest is the one announced: what is refused is what the file is. */
    @Test
    fun aFileThatIsNotTheApplicationIsRefused() {
        announced = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }
        ActivityScenario.launch(TouchActivity::class.java).use { install() }
    }

    /** The one of an installation the process before had begun: it opens no database for it. */
    @Test
    fun theStatusOfAnInstallationReachesTheInterfaceThatIsOpenAndMakesNone() {
        InstallStatusReceiver().onReceive(ApplicationProvider.getApplicationContext<Context>(), Intent().putExtra(PackageInstaller.EXTRA_SESSION_ID, 1))
        assertNull(app.selfUpdate)
        val made = checkNotNull(app.mobileGraph)
        assertNotNull(made.selfUpdate)
        assertEquals(made.selfUpdate, app.selfUpdate)
    }
}
