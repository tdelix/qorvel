package io.github.zimbrel.qorvel.tv.update

import android.content.Context
import android.os.Build
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.update.UpdateChannel
import io.github.zimbrel.qorvel.core.update.UpdateChannelStore
import io.github.zimbrel.qorvel.core.update.UpdateCheck
import io.github.zimbrel.qorvel.core.update.UpdateChecker
import kotlinx.coroutines.CoroutineDispatcher

/**
 * The versions this device is offered, the same whatever the interface it is opened on: those of its channel, for its processor, above the one
 * installed.
 *
 * @param apiUrl where releases are read, asked at each check; none in a build a store updates, which makes none.
 */
class DeviceUpdates(
    context: Context,
    private val net: NetClient,
    private val ioDispatcher: CoroutineDispatcher,
    private val apiUrl: () -> String?,
    private val settings: suspend () -> DeviceSettingStore,
) {
    private val appContext = context.applicationContext

    private fun installed() = appContext.packageManager.getPackageInfo(appContext.packageName, 0)

    private suspend fun channels() = UpdateChannelStore(settings(), ioDispatcher, installed().versionName.orEmpty())

    suspend fun takesTestVersions(): Boolean = channels().load() == UpdateChannel.TEST

    /** From the next check on. */
    suspend fun takeTestVersions(takes: Boolean) = channels().save(if (takes) UpdateChannel.TEST else UpdateChannel.STABLE)

    suspend fun check(): UpdateCheck {
        val channel = channels().load()
        val api = checkNotNull(apiUrl()) { "no update API: this build does not update itself" }
        return UpdateChecker(net, api).check(channel, versionCodeOf(installed(), Build.VERSION.SDK_INT).toInt(), Build.SUPPORTED_ABIS.toList())
    }
}
