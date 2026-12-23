package io.github.zimbrel.qorvel.tv.update

import android.content.Intent

/**
 * The in-app update of a build that updates itself, assembled once by the graph through `Distribution`, the one file each
 * flavour has of its own: the GitHub build has it, the builds a store updates (Amazon Appstore, F-Droid) have none.
 */
interface SelfUpdate {
    /** What the screens follow and drive. */
    val flow: UpdateFlow

    /** A status of an installation session, which the system gave the receiver of the manifest. */
    fun onInstallStatus(intent: Intent)
}
