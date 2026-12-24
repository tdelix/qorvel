package io.github.zimbrel.qorvel.tv.update

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.update.UpdateCheck
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import java.io.File
import kotlin.time.Duration.Companion.milliseconds

/**
 * The in-app update of the GitHub build: the releases read by [check], the APK downloaded and verified, then handed to the
 * system. One per process, in the graph.
 */
internal class GitHubSelfUpdate(
    context: Context,
    scope: CoroutineScope,
    net: NetClient,
    ioDispatcher: CoroutineDispatcher,
    check: suspend () -> UpdateCheck,
) : SelfUpdate {
    private val appContext = context.applicationContext

    /** Installs a verified update; [InstallStatusReceiver] gives it the statuses. */
    val installer: SessionInstaller = SessionInstaller(appContext, ioDispatcher)

    /** The only [UpdateDownloader] of its folder. */
    override val flow: UpdateFlow = UpdateFlow(
        scope = scope,
        files = UpdateDownloader(
            net,
            File(appContext.cacheDir, FOLDER),
            AndroidApkInspector(appContext.packageManager, appContext.packageName),
            ioDispatcher,
        ),
        installer = installer,
        permission = AndroidInstallPermission(appContext),
        // Counts the sleep of the device and ignores its clock, which a box may set late or wrong.
        elapsed = { SystemClock.elapsedRealtime().milliseconds },
        check = check,
    )

    override fun onInstallStatus(intent: Intent) = installer.onStatus(intent)

    private companion object {
        /** In the cache folder (no storage permission), emptied by each download: nothing else goes there. */
        const val FOLDER = "updates"
    }
}
