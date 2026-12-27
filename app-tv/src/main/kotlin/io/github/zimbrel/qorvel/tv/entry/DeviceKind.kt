package io.github.zimbrel.qorvel.tv.entry

import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.hardware.input.InputManager
import android.os.BatteryManager
import android.view.InputDevice
import io.github.zimbrel.qorvel.core.device.AppInterface

/** What a device says of itself. The size of its screen and its keyboard are left out: they tell a TV from a tablet for nobody. */
data class DeviceSigns(
    /** One is enough: the mode of the display, or a feature that TVs and TV boxes alone declare. */
    val isTv: Boolean = false,
    val hasTelephony: Boolean = false,
    val hasTouchscreen: Boolean = false,
    val hasMultitouch: Boolean = false,
    /** A Chromebook, or a computer. */
    val isComputer: Boolean = false,
    /** A touch screen that is really there: many boxes declare one that they do not have. */
    val hasTouchDevice: Boolean = false,
    val hasBattery: Boolean = false,
)

/** The interface of such a device, or null when only the user can tell, as for a box without the mark of a TV. */
fun interfaceOf(signs: DeviceSigns): AppInterface? = with(signs) {
    when {
        isTv -> AppInterface.TV
        hasTelephony && hasTouchscreen -> AppInterface.TOUCH
        isComputer -> AppInterface.TOUCH
        hasMultitouch && hasTouchDevice && hasBattery -> AppInterface.TOUCH
        else -> null
    }
}

/** Reads the signs. Neither the database nor the network is asked, and nothing is kept. */
fun signsOf(context: Context): DeviceSigns {
    val has: (String) -> Boolean = context.packageManager::hasSystemFeature
    val inputs = context.getSystemService(InputManager::class.java)
    // The last state of the battery, which Android keeps: nothing is listened to.
    val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    return DeviceSigns(
        isTv = context.getSystemService(UiModeManager::class.java).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION || TV_FEATURES.any(has),
        hasTelephony = has(PackageManager.FEATURE_TELEPHONY),
        hasTouchscreen = has(PackageManager.FEATURE_TOUCHSCREEN),
        hasMultitouch = has(PackageManager.FEATURE_TOUCHSCREEN_MULTITOUCH),
        isComputer = COMPUTER_FEATURES.any(has),
        hasTouchDevice = inputs.inputDeviceIds.any { id ->
            inputs.getInputDevice(id)?.let { !it.isVirtual && it.supportsSource(InputDevice.SOURCE_TOUCHSCREEN) } == true
        },
        hasBattery = battery?.getBooleanExtra(BatteryManager.EXTRA_PRESENT, false) == true,
    )
}

// Android names the type of a TV in a constant it has deprecated, and the two others not at all.
private val TV_FEATURES = listOf(PackageManager.FEATURE_LEANBACK, "android.hardware.type.television", "amazon.hardware.fire_tv")
private val COMPUTER_FEATURES = listOf("org.chromium.arc", "android.hardware.type.pc")
