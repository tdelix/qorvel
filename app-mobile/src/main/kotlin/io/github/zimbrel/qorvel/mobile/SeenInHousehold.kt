package io.github.zimbrel.qorvel.mobile

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import io.github.zimbrel.qorvel.core.device.SmallWindowStore
import io.github.zimbrel.qorvel.core.settings.DeviceCard
import io.github.zimbrel.qorvel.core.settings.DeviceSettingForm
import io.github.zimbrel.qorvel.core.update.UpdateChannelStore
import io.github.zimbrel.qorvel.core.vault.DeviceDescription

/** What the other devices of the household see of this phone or tablet: the name its owner gave it, or else its model. */
internal fun seenInHousehold(context: Context) =
    DeviceDescription(Settings.Global.getString(context.contentResolver, DEVICE_NAME)?.takeIf { it.isNotBlank() } ?: Build.MODEL, "android")

/** What they may set of it from there: its own settings alone, that of the versions where it [updatesItself] and that of the small window where it has one. */
internal fun settableFromElsewhere(context: Context, appVersion: String, updatesItself: Boolean): DeviceCard {
    val hasSmallWindow = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && context.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    val without = setOfNotNull(UpdateChannelStore.SETTING_KEY.takeUnless { updatesItself }, SmallWindowStore.SETTING_KEY.takeUnless { hasSmallWindow })
    return DeviceCard(Build.MODEL, appVersion, DeviceSettingForm.OF_A_PHONE.filter { it.key !in without })
}

/** `Settings.Global.DEVICE_NAME`, which Android 7.0 has no name for. */
private const val DEVICE_NAME = "device_name"
