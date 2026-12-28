package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.newRecordId
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/**
 * The identifier of this device, author of its records: a random UUID kept in `device_setting` under [KEY], created the
 * first time. It says nothing of the device. A database started over is another device, its clock being lost too.
 */
class DeviceIdStore(
    private val settings: DeviceSettingStore,
    private val ioContext: CoroutineContext,
    private val newId: () -> String = ::newRecordId,
) {
    /** Not to be called twice at once on a new database: the app calls it once, and gives what it returns to all that names this device. */
    suspend fun loadOrCreate(): DeviceIdentity = withContext(ioContext) {
        DeviceIdentity(settings.get(KEY) ?: newId().also { settings.put(KEY, it) })
    }

    companion object {
        const val KEY = "device_id"
    }
}
