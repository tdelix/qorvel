package io.github.zimbrel.qorvel.tv.entry

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import io.github.zimbrel.qorvel.tv.MainActivity

/**
 * Opens the app as its icon does, in the place of all that it has open. With the very intent of the launcher of the device: the icon then brings
 * the app back as it is, and does not open a second screen over the first.
 */
internal fun entryOf(context: Context): Intent {
    val packages = context.packageManager
    val ofTheLauncher = packages.getLeanbackLaunchIntentForPackage(context.packageName).takeIf { packages.hasSystemFeature(PackageManager.FEATURE_LEANBACK) }
        ?: packages.getLaunchIntentForPackage(context.packageName)
        ?: Intent(context, MainActivity::class.java)
    // Android names the package beside the screen, which the launchers do not: the two would not be one intent. The screen alone says enough.
    if (ofTheLauncher.component != null) ofTheLauncher.setPackage(null)
    return ofTheLauncher.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
}
