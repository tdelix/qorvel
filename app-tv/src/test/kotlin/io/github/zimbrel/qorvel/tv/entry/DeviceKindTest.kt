package io.github.zimbrel.qorvel.tv.entry

import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.hardware.input.InputManager
import android.os.BatteryManager
import android.view.InputDevice
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.device.AppInterface
import io.github.zimbrel.qorvel.core.device.AppInterface.TOUCH
import io.github.zimbrel.qorvel.core.device.AppInterface.TV
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.InputDeviceBuilder

/** The devices the app is installed on, by what each one declares to Android. */
@RunWith(RobolectricTestRunner::class)
class DeviceKindTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private val touch = PackageManager.FEATURE_TOUCHSCREEN
    private val multitouch = PackageManager.FEATURE_TOUCHSCREEN_MULTITOUCH

    @Before
    fun aDeviceThatDeclaresNothing() {
        val known = listOf(
            touch, multitouch, PackageManager.FEATURE_TELEPHONY, PackageManager.FEATURE_LEANBACK, PackageManager.FEATURE_PC,
            "android.hardware.type.television", "amazon.hardware.fire_tv", "org.chromium.arc",
        )
        known.forEach { shadowOf(context.packageManager).setSystemFeature(it, false) }
        battery(false)
    }

    private fun features(vararg names: String) = names.forEach { shadowOf(context.packageManager).setSystemFeature(it, true) }

    private fun tvMode() = shadowOf(context.getSystemService(UiModeManager::class.java)).setCurrentModeType(Configuration.UI_MODE_TYPE_TELEVISION)

    @Suppress("DEPRECATION")
    private fun battery(present: Boolean) = context.sendStickyBroadcast(Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BatteryManager.EXTRA_PRESENT, present))

    private fun input(id: Int, sources: Int) =
        shadowOf(context.getSystemService(InputManager::class.java)).addInputDevice(InputDeviceBuilder.newBuilder().setId(id).setSources(sources).build())

    private fun recognised(): AppInterface? = interfaceOf(signsOf(context))

    @Test
    fun aShieldIsATv() {
        features(PackageManager.FEATURE_LEANBACK, "android.hardware.type.television")
        tvMode()
        assertEquals(TV, recognised())
    }

    @Test
    fun aFireTvIsATvByItsOwnFeatureAlone() {
        features("amazon.hardware.fire_tv")
        assertEquals(TV, recognised())
    }

    @Test
    fun aBoxWithAndroidTvIsATv() {
        features(PackageManager.FEATURE_LEANBACK)
        assertEquals(TV, recognised())
    }

    @Test
    fun theModeOrTheTypeOfATvIsEnough() {
        features("android.hardware.type.television")
        assertEquals(TV, recognised())
        shadowOf(context.packageManager).setSystemFeature("android.hardware.type.television", false)
        tvMode()
        assertEquals(TV, recognised())
    }

    /** What a TV says of itself goes before all that it has of a phone. */
    @Test
    fun aTvWithATouchScreenAndABatteryIsATv() {
        features(PackageManager.FEATURE_LEANBACK, PackageManager.FEATURE_TELEPHONY, touch, multitouch)
        input(1, InputDevice.SOURCE_TOUCHSCREEN)
        battery(true)
        assertEquals(TV, recognised())
    }

    @Test
    fun aBoxWithoutTheMarkOfATvIsAsked() {
        input(1, InputDevice.SOURCE_DPAD or InputDevice.SOURCE_KEYBOARD)
        assertNull(recognised())
    }

    @Test
    fun aBoxThatDeclaresATouchScreenItDoesNotHaveIsAsked() {
        features(touch, multitouch)
        input(1, InputDevice.SOURCE_DPAD or InputDevice.SOURCE_KEYBOARD)
        // A remote that moves a pointer is no finger.
        input(2, InputDevice.SOURCE_MOUSE)
        assertNull(recognised())
        input(3, InputDevice.SOURCE_TOUCHSCREEN)
        assertNull("a touch screen without a battery may be a screen on a wall", recognised())
    }

    @Test
    fun aBatteryAloneMakesNoTabletOfABox() {
        features(touch, multitouch)
        battery(true)
        assertNull(recognised())
    }

    @Test
    fun aPhoneIsHeldInTheHand() {
        features(PackageManager.FEATURE_TELEPHONY, touch)
        assertEquals(TOUCH, recognised())
    }

    @Test
    fun aBoxWithASimCardAndNoTouchScreenIsAsked() {
        features(PackageManager.FEATURE_TELEPHONY)
        assertNull(recognised())
    }

    @Test
    fun aTabletIsHeldInTheHandWithAKeyboardOrWithout() {
        features(touch, multitouch)
        input(1, InputDevice.SOURCE_TOUCHSCREEN)
        battery(true)
        assertEquals(TOUCH, recognised())
        input(2, InputDevice.SOURCE_KEYBOARD or InputDevice.SOURCE_DPAD)
        assertEquals(TOUCH, recognised())
    }

    @Test
    fun aChromebookOrAComputerHasTheInterfaceOfTheTablet() {
        features("org.chromium.arc")
        assertEquals(TOUCH, recognised())
        shadowOf(context.packageManager).setSystemFeature("org.chromium.arc", false)
        features(PackageManager.FEATURE_PC)
        assertEquals(TOUCH, recognised())
    }
}
