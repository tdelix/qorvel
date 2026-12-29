package io.github.zimbrel.qorvel.core.update

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * The releases this device is offered, kept in `device_setting` (this device only, never synchronised);
 * database calls run on [ioDispatcher]. Until the user chooses (settings screen), or when the
 * value is unreadable, an installed `rc` follows the test channel and any other version the stable one.
 */
class UpdateChannelStore(
    private val settings: DeviceSettingStore,
    private val ioDispatcher: CoroutineDispatcher,
    private val installedVersionName: String,
) {
    suspend fun load(): UpdateChannel = withContext(ioDispatcher) {
        val chosen = settings.get(SETTING_KEY)
        UpdateChannel.entries.firstOrNull { it.code == chosen } ?: defaultChannel()
    }

    suspend fun save(channel: UpdateChannel) = withContext(ioDispatcher) {
        settings.put(SETTING_KEY, channel.code)
    }

    private fun defaultChannel(): UpdateChannel =
        if (RELEASE_CANDIDATE.containsMatchIn(installedVersionName)) UpdateChannel.TEST else UpdateChannel.STABLE

    companion object {
        const val SETTING_KEY = "update_channel"

        /** `0.1.0-rc1`, `0.1.0-rc.2`: the names the pre-releases take. */
        private val RELEASE_CANDIDATE = Regex("""-rc\.?\d*$""", RegexOption.IGNORE_CASE)
    }
}
