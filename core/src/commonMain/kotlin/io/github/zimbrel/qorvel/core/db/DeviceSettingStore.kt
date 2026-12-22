package io.github.zimbrel.qorvel.core.db

import kotlin.time.Clock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Settings of this device, by key; the code that stores a setting names its key. Times are UTC
 * milliseconds from [clock]. Every call blocks on the database: callers run it on their injected
 * I/O dispatcher, never on the main thread.
 */
class DeviceSettingStore(database: QorvelDatabase, private val clock: Clock) {
    private val queries = database.deviceSettingQueries

    fun get(key: String): String? = queries.selectByKey(key).executeAsOneOrNull()?.value_

    /** The value of [key] now, then each time it changes. */
    fun follow(key: String): Flow<String?> = queries.selectByKey(key).changes().map { get(key) }.distinctUntilChanged()

    fun put(key: String, value: String) {
        queries.replace(key, value, clock.now().toEpochMilliseconds())
    }

    /** Forgets [key]: whoever reads it finds nothing. */
    fun remove(key: String) {
        queries.deleteByKey(key)
    }
}
