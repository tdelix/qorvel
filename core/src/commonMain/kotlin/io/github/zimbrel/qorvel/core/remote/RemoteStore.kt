package io.github.zimbrel.qorvel.core.remote

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore

/**
 * What this device keeps of its remote: the mapping, and how long a second press is waited for. Neither is synchronised. Every call
 * blocks on the database.
 */
class RemoteStore(private val settings: DeviceSettingStore) {

    /** Null as long as nothing was ever set. */
    fun mapping(): MappingImport? = settings.get(MAPPING_KEY)?.let(RemoteMappingFile::restore)

    fun save(mapping: RemoteMapping) = settings.put(MAPPING_KEY, RemoteMappingFile.encode(mapping))

    /** What [mapping] could not take back, all of it or the bindings left out; null for nothing, or once [told] of it. */
    fun trouble(): MappingImport? = settings.get(MAPPING_KEY)?.let { stored ->
        RemoteMappingFile.restore(stored).takeIf { (it is MappingImport.Refused || it is MappingImport.Accepted && it.dropped.isNotEmpty()) && settings.get(TOLD_KEY) != mark(stored) }
    }

    /** The viewer knows of the [trouble] of what is stored now. It stays stored: another version of the app may read it. */
    fun told() {
        settings.get(MAPPING_KEY)?.let { settings.put(TOLD_KEY, mark(it)) }
    }

    private fun mark(stored: String) = stored.hashCode().toString()

    /** Always within [DOUBLE_PRESS_RANGE]. */
    fun doublePressMillis(): Long = settings.get(DOUBLE_PRESS_KEY)?.toLongOrNull()?.coerceIn(DOUBLE_PRESS_RANGE) ?: DEFAULT_DOUBLE_PRESS_MILLIS

    fun saveDoublePress(millis: Long) = settings.put(DOUBLE_PRESS_KEY, millis.coerceIn(DOUBLE_PRESS_RANGE).toString())

    companion object {
        /** Keys in `device_setting`: never rename one. */
        const val MAPPING_KEY = "remote_mapping"
        const val DOUBLE_PRESS_KEY = "double_press_millis"
        private const val TOLD_KEY = "remote_mapping_told"

        const val DEFAULT_DOUBLE_PRESS_MILLIS = 300L

        /** Shorter, nobody presses twice in time; longer, the short press of the key seems not to work. */
        val DOUBLE_PRESS_RANGE = 200L..600L
    }
}
