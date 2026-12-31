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

    /** Puts under key [to] what is under [from], with the time it was written, unless something is there already; [from] is forgotten either way. In a transaction. */
    internal fun move(from: String, to: String) {
        val moved = queries.selectByKey(from).executeAsOneOrNull() ?: return
        if (get(to) == null) queries.replace(to, moved.value_, moved.updated_at)
        remove(from)
    }

    /** The settings whose key starts with [prefix], by key. */
    internal fun startingWith(prefix: String): Map<String, String> =
        queries.selectBetween(prefix, afterAll(prefix)).executeAsList().associate { it.key to it.value_ }

    /** [startingWith] now, then each time it changes. */
    internal fun followAll(prefix: String): Flow<Map<String, String>> =
        queries.selectBetween(prefix, afterAll(prefix)).changes().map { startingWith(prefix) }.distinctUntilChanged()

    /** Writes [values] together, by key; null removes one. */
    internal fun putAll(values: Map<String, String?>) = queries.transaction {
        for ((key, value) in values) if (value == null) queries.deleteByKey(key) else put(key, value)
    }

    internal companion object {
        /** What comes after every key that starts with [prefix]. */
        fun afterAll(prefix: String): String = prefix.dropLast(1) + (prefix.last() + 1)
    }
}
