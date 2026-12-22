package io.github.zimbrel.qorvel.tv.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings

/**
 * "Unknown sources": one switch for the whole device up to API 25, one per app from API 26, which the
 * manifest's `REQUEST_INSTALL_PACKAGES` makes possible. Its screen is found thanks to the manifest's `queries`.
 */
class AndroidInstallPermission(context: Context) : InstallPermission {
    private val appContext = context.applicationContext

    @Suppress("DEPRECATION")
    override fun granted(): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        appContext.packageManager.canRequestPackageInstalls()
    } else {
        Settings.Secure.getInt(appContext.contentResolver, Settings.Secure.INSTALL_NON_MARKET_APPS, 0) == 1
    }

    override fun settingsIntent(): Intent? {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", appContext.packageName, null))
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS)
        }
        return intent.takeIf { it.resolveActivity(appContext.packageManager) != null }
    }
}
