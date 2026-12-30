package io.github.zimbrel.qorvel.mobile

import java.io.File
import java.util.Properties
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element

/**
 * The manifest this module brings to the app, with all that the libraries add to it: nothing in it may start the app, or keep it running, once it is closed.
 * What is allowed is told name by name: a library that brings a service, a receiver or a permission is to be looked at first.
 */
class MergedManifestTest {
    private val manifest: Element = run {
        // Written by the Android plugin for the tests: where the manifest of this variant is.
        val built = Properties().apply { checkNotNull(MergedManifestTest::class.java.classLoader?.getResourceAsStream("com/android/tools/test_config.properties")).use { load(it) } }
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(File(built.getProperty("android_merged_manifest"))).documentElement
    }

    private fun Element.all(tag: String): List<Element> = getElementsByTagName(tag).let { found -> (0 until found.length).map { found.item(it) as Element } }

    private fun Element.own(attribute: String): String = getAttributeNS("http://schemas.android.com/apk/res/android", attribute)

    private fun names(vararg tags: String): Set<String> = tags.flatMap { manifest.all(it) }.map { it.own("name") }.toSet() - OF_THE_TESTS

    @Test
    fun noServiceIsThereToRunNorAnyTaskOfTheSystem() {
        // A task of JobScheduler, and WorkManager with it, is a service.
        assertEquals(emptySet<String>(), names("service"))
    }

    @Test
    fun nothingHearsOfTheStartOfTheDeviceNorOfAnythingElseOfTheSystem() {
        // Installs the profile that makes the app start faster, for a tool of the developer alone.
        assertEquals(setOf("androidx.profileinstaller.ProfileInstallReceiver"), names("receiver"))
        assertEquals("only the system and its shell may call it", listOf("android.permission.DUMP"), manifest.all("receiver").map { it.own("permission") })
        val profile = listOf("INSTALL_PROFILE", "SKIP_FILE", "SAVE_PROFILE", "BENCHMARK_OPERATION").map { "androidx.profileinstaller.action.$it" }
        // Without MAIN: the launcher does not know the screens of the phone.
        assertEquals(profile.toSet(), names("action"))
    }

    @Test
    fun theOneActivityIsThatOfTheApp() {
        assertEquals(setOf(MainActivity::class.java.name), names("activity", "activity-alias"))
    }

    @Test
    fun whatStartsWithTheAppIsKnownAndOpenToNoOther() {
        assertEquals(setOf("androidx.core.content.FileProvider", "androidx.startup.InitializationProvider", "org.jetbrains.compose.resources.AndroidContextProvider"), names("provider"))
        assertEquals(setOf("false"), manifest.all("provider").map { it.own("exported") }.toSet())
        // WorkManager starts from here too.
        val started = manifest.all("provider").flatMap { it.all("meta-data") }.map { it.own("name") }.toSet()
        assertEquals(
            setOf(
                // The folder it shares, no code.
                "android.support.FILE_PROVIDER_PATHS",
                "androidx.emoji2.text.EmojiCompatInitializer", "androidx.lifecycle.ProcessLifecycleInitializer",
                "androidx.profileinstaller.ProfileInstallerInitializer", "okhttp3.internal.platform.PlatformInitializer",
            ),
            started,
        )
    }

    /** Neither the start of the device, nor a service in front, nor an exact alarm, nor a notification. */
    @Test
    fun thePermissionsAreTheNetworkTheScreenKeptOnAndTheCameraAlone() {
        assertEquals(
            setOf(
                "android.permission.INTERNET",
                // For the QR code of another device: the user is asked, as they go to read one.
                "android.permission.CAMERA",
                // What the players bring, to read the network and to keep the device awake while a channel plays.
                "android.permission.ACCESS_NETWORK_STATE", "android.permission.WAKE_LOCK",
                // The one AndroidX declares for the receivers of the app itself.
                "${manifest.getAttribute("package")}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
            ),
            names("uses-permission", "uses-permission-sdk-23"),
        )
    }

    /** A store offers the app to a TV that has neither: what is asked for a permission would keep it from there otherwise. */
    @Test
    fun noPartOfTheDeviceIsRequired() {
        val features = manifest.all("uses-feature").associate { it.own("name") to it.own("required") }
        assertEquals(setOf("false"), features.values.toSet())
        val ofTheCamera = setOf("android.hardware.camera", "android.hardware.camera.any", "android.hardware.camera.autofocus")
        assertEquals(ofTheCamera + "android.hardware.touchscreen", features.keys)
    }

    private companion object {
        /** What androidx.test:core adds to this manifest, that of the tests, and not to the one that is shipped. */
        val OF_THE_TESTS = listOf("BootstrapActivity", "EmptyActivity", "EmptyFloatingActivity").map { "androidx.test.core.app.InstrumentationActivityInvoker$$it" }.toSet() +
            "android.permission.REORDER_TASKS"
    }
}
