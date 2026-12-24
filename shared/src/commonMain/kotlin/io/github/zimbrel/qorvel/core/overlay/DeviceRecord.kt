package io.github.zimbrel.qorvel.core.overlay

/**
 * The fields of a [SharedRecord.Device]: what holds on that device alone, which the others keep without using it. Nothing takes effect from here by
 * itself. `SettingRegistry.isPublishable` tells which of them may go from one device to another.
 */
sealed interface DeviceField {
    /** The sources and the profiles it is about, with which it goes. */
    val sources: List<String> get() = emptyList()
    val profiles: List<String> get() = emptyList()

    fun encode(): String

    /** The setting that the device keeps under [key], as that key is written there: `engine.channel/S/K` is about a channel. */
    data class Setting(val key: String) : DeviceField {
        override val sources get() = listOfNotNull((ListItem.decode(key.substringAfter('.', "")) as? ProviderItem)?.sourceId)

        override fun encode() = "$SET/$key"
    }

    /** The value of its own that the device keeps of the field [name] of [recordId], which is shared otherwise. */
    data class Own(val recordId: String, val name: String) : DeviceField {
        override val sources get() = sourcesOf(recordId, name)
        override val profiles get() = listOfNotNull(profileOf(recordId))

        // The record is encoded already: its parts follow.
        override fun encode() = "$OWN/$recordId/" + OverlayPath.encode(name)
    }

    /** What the device says of itself, under [name]; what it measures is under the key of the setting. */
    data class About(val name: String) : DeviceField {
        override fun encode() = OverlayPath.encode(ABOUT, name)
    }

    /** What became of the last write of [answered] that the device treated: a [DeviceAnswer]. */
    data class Answer(val answered: DeviceField) : DeviceField {
        override val sources get() = answered.sources
        override val profiles get() = answered.profiles

        override fun encode() = "$ACK/" + answered.encode()
    }

    companion object {
        /** The field [encode] wrote, or `null` if [text] is none, as that of a later version. */
        fun decode(text: String): DeviceField? {
            val rest = text.substringAfter('/', "")
            if (rest.isEmpty()) return null
            val field = when (text.substringBefore('/')) {
                SET -> Setting(rest)
                OWN -> rest.substringBeforeLast('/', "").takeIf { it.isNotEmpty() }?.let { Own(it, OverlayPath.decode(rest.substringAfterLast('/')).single()) }
                ABOUT -> OverlayPath.decode(rest).singleOrNull()?.let(::About)
                ACK -> decode(rest)?.takeIf { it is Setting || it is Own }?.let(::Answer)
                else -> null
            }
            return field?.takeIf { it.encode() == text }
        }

        private const val SET = "set"
        private const val OWN = "own"
        private const val ABOUT = "about"
        private const val ACK = "ack"
    }
}

/** That the device treated the write of a field made at [clock], and whether it applied it. One value, so that the answer never goes with another write. */
data class DeviceAnswer(val clock: Hlc, val isApplied: Boolean) {
    fun encode(): String = OverlayPath.encode(clock.encode(), if (isApplied) APPLIED else REFUSED)

    companion object {
        private const val APPLIED = "applied"
        private const val REFUSED = "refused"

        /** The answer [encode] wrote, or `null` if [text] is none. */
        fun decode(text: String): DeviceAnswer? {
            val parts = OverlayPath.decode(text)
            if (parts.size != 2) return null
            val isApplied = when (parts[1]) {
                APPLIED -> true
                REFUSED -> false
                else -> return null
            }
            return Hlc.decode(parts[0])?.let { DeviceAnswer(it, isApplied) }?.takeIf { it.encode() == text }
        }
    }
}
