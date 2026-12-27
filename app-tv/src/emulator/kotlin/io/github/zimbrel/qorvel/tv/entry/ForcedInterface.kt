package io.github.zimbrel.qorvel.tv.entry

import android.app.Activity
import android.app.Application
import android.content.Context
import android.database.ContentObserver
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import io.github.zimbrel.qorvel.core.device.AppInterface
import io.github.zimbrel.qorvel.tv.MainActivity
import io.github.zimbrel.qorvel.tv.QorvelApplication
import io.github.zimbrel.qorvel.mobile.MainActivity as TouchActivity

/**
 * The interface a build that is never published is told to open, by `adb shell settings put global qorvel_interface tv`, or `touch`: the emulators
 * are phones, on which the TV is tried and measured too. It is not kept. Android 12 and later let an app read a setting they do not know.
 */
internal fun forcedInterface(context: Context): AppInterface? = when (Settings.Global.getString(context.contentResolver, FORCED_INTERFACE)) {
    "tv" -> AppInterface.TV
    "touch" -> AppInterface.TOUCH
    else -> null
}

/** Told of another one while it is on the screen, the app is opened anew on it, as it is when its user changes the interface: whatever plays then. */
internal fun followForcedInterface(app: QorvelApplication) {
    var shown: Activity? = null
    app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
        override fun onActivityStarted(activity: Activity) {
            shown = activity
        }

        override fun onActivityStopped(activity: Activity) {
            if (shown === activity) shown = null
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    })
    app.contentResolver.registerContentObserver(Settings.Global.getUriFor(FORCED_INTERFACE), false, object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            if ((forcedInterface(app) ?: return) == app.opened) return
            when (val screen = shown) {
                is MainActivity -> screen.restart()
                is TouchActivity -> screen.restart()
            }
        }
    })
}

private const val FORCED_INTERFACE = "qorvel_interface"
