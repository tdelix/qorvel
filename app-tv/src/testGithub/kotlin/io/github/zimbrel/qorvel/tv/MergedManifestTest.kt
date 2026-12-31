package io.github.zimbrel.qorvel.tv

import android.content.ComponentName
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.util.Properties
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.w3c.dom.Element

/**
 * The manifest that is shipped, with all that the modules and the libraries add to it. The screens of the phone come with the app: they must take
 * nothing from the TV, neither its place in the launcher, nor its look, nor a device it can be installed on.
 */
@RunWith(RobolectricTestRunner::class)
class MergedManifestTest {
    private val manifest: Element = run {
        // Written by the Android plugin for the tests: where the manifest of this variant is.
        val built = Properties().apply { checkNotNull(MergedManifestTest::class.java.classLoader?.getResourceAsStream("com/android/tools/test_config.properties")).use { load(it) } }
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(File(built.getProperty("android_merged_manifest"))).documentElement
    }

    private fun Element.all(tag: String): List<Element> = getElementsByTagName(tag).let { found -> (0 until found.length).map { found.item(it) as Element } }

    private fun Element.own(attribute: String): String = getAttributeNS("http://schemas.android.com/apk/res/android", attribute)

    /** Without those the libraries of the tests add to the manifest of the tests alone. */
    private val activities get() = manifest.all("activity").filterNot { it.own("name").startsWith("androidx.test.") || it.own("name").startsWith("com.github.takahirom.roborazzi.") }

    @Test
    fun theAppHasTheScreenOfTheTvAndThatOfThePhone() {
        assertEquals(setOf(TV, PHONE, RESTART), activities.map { it.own("name") }.toSet())
        assertEquals("no other name for a screen", emptyList<Element>(), manifest.all("activity-alias"))
    }

    @Test
    fun theLauncherOpensTheTvAlone() {
        val categories = activities.associate { it.own("name") to it.all("category").map { category -> category.own("name") }.toSet() }.filterValues { it.isNotEmpty() }
        assertEquals(mapOf(TV to setOf("android.intent.category.LAUNCHER", "android.intent.category.LEANBACK_LAUNCHER")), categories)
    }

    @Test
    fun noOtherAppOpensTheScreenOfThePhone() {
        assertEquals(listOf("false"), activities.filter { it.own("name") == PHONE }.map { it.own("exported") })
    }

    /** It ends the process of the app: it cannot be in it, and nobody else is to ask for it. */
    @Test
    fun theAppIsOpenedAnewFromAProcessOfItsOwn() {
        val processes = activities.associate { it.own("name") to it.own("process") }.filterValues { it.isNotEmpty() }
        assertEquals(mapOf(RESTART to ":restart"), processes)
        assertEquals("false", activities.single { it.own("name") == RESTART }.own("exported"))
    }

    @Test
    fun theApplicationIsThatOfTheTv() {
        val application = manifest.all("application").single()
        assertEquals("io.github.zimbrel.qorvel", manifest.getAttribute("package"))
        assertEquals(QorvelApplication::class.java.name, application.own("name"))
        assertEquals("@android:style/Theme.Black.NoTitleBar.Fullscreen", application.own("theme"))
        assertEquals("@mipmap/ic_launcher", application.own("icon"))
        assertEquals("@drawable/banner", application.own("banner"))
        assertEquals("@string/app_name", application.own("label"))
    }

    /** Two themes of one name would leave a single one, without a word. */
    @Test
    fun theTvStartsOnItsOwnFullScreenWindow() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val theme = context.packageManager.getActivityInfo(ComponentName(context, MainActivity::class.java), 0).themeResource
        assertEquals("Theme.Qorvel.Starting", context.resources.getResourceEntryName(theme))
        val attributes = context.resources.newTheme().apply { applyStyle(theme, true) }.obtainStyledAttributes(intArrayOf(android.R.attr.windowFullscreen))
        assertTrue(attributes.getBoolean(0, false))
        attributes.recycle()
    }

    @Test
    fun thePermissionsAreKnown() {
        assertEquals(
            setOf(
                "android.permission.INTERNET", "android.permission.REQUEST_INSTALL_PACKAGES",
                // What the players bring, to read the network and to keep the device awake while a channel plays.
                "android.permission.ACCESS_NETWORK_STATE", "android.permission.WAKE_LOCK",
                // For the QR code of another device, which the phone alone asks for as it goes to read one: this app holds its screens too.
                "android.permission.CAMERA",
                // The one AndroidX declares for the receivers of the app itself.
                "io.github.zimbrel.qorvel.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
            ),
            // The last one is added by androidx.test:core, to the manifest of the tests alone.
            listOf("uses-permission", "uses-permission-sdk-23").flatMap { manifest.all(it) }.map { it.own("name") }.toSet() - "android.permission.REORDER_TASKS",
        )
    }

    /** A device without a touch screen, or without the launcher of a TV, may still install it. */
    @Test
    fun noHardwareIsRequired() {
        val features = manifest.all("uses-feature").associate { it.own("name") to it.own("required") }
        // Told of the camera too: the permission alone would have a store take it for required.
        val known = setOf("android.software.leanback", "android.hardware.touchscreen", "android.hardware.camera", "android.hardware.camera.any", "android.hardware.camera.autofocus")
        assertEquals(known.associateWith { "false" }, features)
    }

    private companion object {
        const val TV = "io.github.zimbrel.qorvel.tv.MainActivity"
        const val RESTART = "io.github.zimbrel.qorvel.tv.entry.RestartActivity"
        const val PHONE = "io.github.zimbrel.qorvel.mobile.MainActivity"
    }
}
