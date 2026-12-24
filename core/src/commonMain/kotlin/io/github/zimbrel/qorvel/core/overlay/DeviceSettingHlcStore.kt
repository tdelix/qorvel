package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * The last issued clock value, kept in `device_setting` under [KEY]; database calls run on [ioDispatcher].
 * An unreadable stored value fails [load] rather than reading as absent: restarting from the device
 * time could issue a value smaller than one already written.
 */
class DeviceSettingHlcStore(
    private val settings: DeviceSettingStore,
    private val ioDispatcher: CoroutineDispatcher,
) : LastHlcStore {
    /** @throws IllegalStateException if the stored value is not one [Hlc.encode] wrote. */
    override suspend fun load(): Hlc? = withContext(ioDispatcher) {
        settings.get(KEY)?.let { checkNotNull(Hlc.decode(it)) { "Unreadable last HLC in device_setting" } }
    }

    override suspend fun save(hlc: Hlc) = withContext(ioDispatcher) { settings.put(KEY, hlc.encode()) }

    companion object {
        const val KEY = "hlc_last"
    }
}
