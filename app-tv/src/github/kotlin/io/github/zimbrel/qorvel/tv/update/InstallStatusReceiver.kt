package io.github.zimbrel.qorvel.tv.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.zimbrel.qorvel.tv.QorvelApplication

/** Receives the statuses of an installation session, from the system only (not exported), for [SessionInstaller] through the graph of the interface that is open. */
class InstallStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        (context.applicationContext as QorvelApplication).selfUpdate?.onInstallStatus(intent)
    }
}
