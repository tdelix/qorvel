package io.github.zimbrel.qorvel.tv.update

import android.annotation.SuppressLint
import android.content.pm.PackageInfo
import android.os.Build

/** The whole version code: the long one from API 28, the int one before. */
// NewApi: [sdkInt] is Build.VERSION.SDK_INT in the app, a parameter only so that tests can pick a path.
@SuppressLint("NewApi")
@Suppress("DEPRECATION")
internal fun versionCodeOf(info: PackageInfo, sdkInt: Int): Long =
    if (sdkInt >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()
