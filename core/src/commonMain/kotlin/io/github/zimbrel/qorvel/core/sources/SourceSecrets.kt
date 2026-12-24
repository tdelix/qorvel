package io.github.zimbrel.qorvel.core.sources

import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.secret.SecretKey

/**
 * The secrets of one source, read from the vault by the caller and handed to the reader per call.
 * [toString] names the kind only: no value may reach a log.
 */
sealed interface SourceSecrets {

    /** The type of the source these secrets open. */
    val type: SourceType

    /** Every value, by the field it is stored under. */
    fun fields(): Map<SecretField, String>

    companion object {
        /** The secrets of a source of [type] from the [fields] of the vault; null when one is missing. */
        fun of(type: SourceType, fields: Map<SecretField, String>): SourceSecrets? = when (type) {
            SourceType.M3U -> M3u(fields[SecretField.LIST_URL] ?: return null)
            SourceType.XTREAM -> Xtream(fields[SecretField.USERNAME] ?: return null, fields[SecretField.PASSWORD] ?: return null)
            SourceType.STALKER -> Stalker(fields[SecretField.MAC] ?: return null, fields[SecretField.SERIAL_NUMBER] ?: return null)
        }
    }

    /** The full list address: it may carry the provider's credentials. */
    class M3u(val listUrl: String) : SourceSecrets {
        override val type get() = SourceType.M3U
        override fun fields() = mapOf(SecretField.LIST_URL to listUrl)
        override fun toString(): String = "SourceSecrets.M3u"
    }

    /** A list that came as a file: nothing opens it but the vault of the household, and no provider is asked for it. [attachment] tells one file from another. */
    class ListFile(val sourceId: String, val attachment: String) : SourceSecrets {
        override val type get() = SourceType.M3U
        override fun fields() = emptyMap<SecretField, String>()
        override fun toString(): String = "SourceSecrets.ListFile"
    }

    class Xtream(val username: String, val password: String) : SourceSecrets {
        override val type get() = SourceType.XTREAM
        override fun fields() = mapOf(SecretField.USERNAME to username, SecretField.PASSWORD to password)
        override fun toString(): String = "SourceSecrets.Xtream"
    }

    class Stalker(val mac: String, val serialNumber: String) : SourceSecrets {
        override val type get() = SourceType.STALKER
        override fun fields() = mapOf(SecretField.MAC to mac, SecretField.SERIAL_NUMBER to serialNumber)
        override fun toString(): String = "SourceSecrets.Stalker"
    }
}

/**
 * The vault field each value of a [SourceSecrets] goes under, one per value. [fieldName] is stored
 * on the devices: never rename one.
 */
enum class SecretField(val fieldName: String) {
    LIST_URL("list_url"),
    USERNAME("username"),
    PASSWORD("password"),
    MAC("mac"),
    SERIAL_NUMBER("serial_number"),
    ;

    /** The vault key of this field of source [sourceId]. */
    fun keyOf(sourceId: String): String = SecretKey.of(sourceId, fieldName)
}
