package io.github.zimbrel.qorvel.core.device

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ListItem

/** What reads the stream of a channel. */
enum class EngineChoice {
    /** Media3, libVLC being proposed where it cannot read the stream. */
    AUTOMATIC,
    MEDIA3,
    LIBVLC,
}

/** What reads the [line], given with all its qualities: they were chosen for together, but one may have joined it since. */
fun Map<Channel, EngineChoice>.ofLine(line: List<Channel>): EngineChoice = line.firstNotNullOfOrNull(::get) ?: EngineChoice.AUTOMATIC

/**
 * What reads each channel on this device, kept in `device_setting`: what one device cannot read another may, so it is never synchronised,
 * and it holds in every profile. Every call blocks on the database.
 */
class EngineChoiceStore(private val settings: DeviceSettingStore) {
    /** The channels something else than [EngineChoice.AUTOMATIC] was chosen for; an unreadable choice is none. */
    fun all(): Map<Channel, EngineChoice> = buildMap {
        for ((key, value) in settings.startingWith(PREFIX)) {
            val channel = ListItem.decode(key.removePrefix(PREFIX)) as? Channel ?: continue
            VALUES[value]?.let { put(channel, it) }
        }
    }

    /** Has [choice] read all of [channels], the qualities of a line. */
    fun save(channels: Collection<Channel>, choice: EngineChoice) {
        val value = VALUES.entries.firstOrNull { it.value == choice }?.key
        settings.putAll(channels.associate { PREFIX + it.encode() to value })
    }

    /**
     * Gives the channels of source [keptId] what was chosen for the same ones of source [goneId], merged into it, but where something is chosen already. The
     * choices keep their dates. In a transaction.
     */
    internal fun moveSource(goneId: String, keptId: String) {
        for (key in settings.startingWith(keysOf(goneId)).keys) {
            val channel = ListItem.decode(key.removePrefix(PREFIX)) as? Channel ?: continue
            settings.move(from = key, to = PREFIX + Channel(keptId, channel.key).encode())
        }
    }

    internal companion object {
        private const val PREFIX = "engine."
        private val VALUES = mapOf("media3" to EngineChoice.MEDIA3, "libvlc" to EngineChoice.LIBVLC)

        /** What the keys of the channels of [sourceId] start with. */
        fun keysOf(sourceId: String): String = PREFIX + Channel(sourceId, "").encode()
    }
}
