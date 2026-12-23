package io.github.zimbrel.qorvel.core.crypto

import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException.Check
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

private const val RECOVERY = "recovery"
private const val ACTIVE = "active"
private const val REVOKED = "revoked"

/** The counters of an author that the one who revoked it had seen: from 1 to [max], but those of [gaps]. No other counts from then on. */
internal class SeenCounters(val max: Long, val gaps: List<LongRange> = emptyList()) {
    init {
        require(max in 0..MAX_INTEGER) { "no entry has the number $max" }
        // In order and never touching: some counters have one text. The highest was seen.
        val edges = gaps.flatMap { listOf(it.first, it.last) }
        require(gaps.none { it.isEmpty() } && edges.all { it in 1..<max } && gaps.zipWithNext().all { (a, b) -> b.first > a.last + 1 }) {
            "gaps are given in order, under the highest counter"
        }
    }

    override fun equals(other: Any?): Boolean = other is SeenCounters && max == other.max && gaps == other.gaps

    override fun hashCode(): Int = max.hashCode()
}

/** A device of the vault. [addedBy] is [Identifier.RECOVERY] when the 24 words did. [seen] is what makes it revoked. */
internal class KeyringDevice(
    val identifier: Identifier,
    val name: String,
    val platform: String,
    val sealingKey: ByteArray,
    val signingKey: ByteArray,
    val addedBy: Identifier,
    val seen: SeenCounters? = null,
) {
    val isActive: Boolean get() = seen == null

    fun revoked(seen: SeenCounters) = KeyringDevice(identifier, name, platform, sealingKey, signingKey, addedBy, seen)

    override fun toString(): String = "KeyringDevice($identifier)"
}

/** The public keys of the 24 words. */
internal class RecoveryPublicKeys(val sealingKey: ByteArray, val signingKey: ByteArray) {
    fun sameAs(other: RecoveryPublicKeys) = sealingKey.contentEquals(other.sealingKey) && signingKey.contentEquals(other.signingKey)
}

/** The private part of a keyring. [oldKeys] holds every earlier vault key, the latest first, each wrapped under the next one. */
internal class KeyringBody(
    val signer: Identifier,
    val devices: List<KeyringDevice>,
    val recovery: RecoveryPublicKeys,
    val oldKeys: List<ByteArray>,
) {
    /** The devices that open it, and the 24 words. */
    val recipients: Map<Identifier, ByteArray> =
        devices.filter { it.isActive }.associate { it.identifier to it.sealingKey } + (Identifier.RECOVERY to recovery.sealingKey)

    /** What holds for a keyring on its own. A key to which nothing can be sealed would stop whoever writes the next one. */
    fun isSound(): Boolean {
        val keys = devices.map { it.sealingKey.toHexString() } + devices.map { it.signingKey.toHexString() }
        return devices.any { it.isActive } && devices.none { it.identifier == Identifier.RECOVERY } &&
            devices.distinctBy { it.identifier }.size == devices.size && keys.distinct().size == keys.size &&
            (devices.map { it.sealingKey } + recovery.sealingKey).none(::isLowOrder)
    }

    fun toBytes(epoch: Long): ByteArray = buildJsonObject {
        put("signer", signer.orRecovery())
        put("devices", JsonArray(devices.map { it.toJson() }))
        putJsonObject("recovery") {
            put("x25519", recovery.sealingKey.toJson())
            put("ed25519", recovery.signingKey.toJson())
        }
        put("oldKeys", JsonArray(oldKeys.mapIndexed { index, wrapped ->
            buildJsonObject {
                put("epoch", epoch - 1 - index)
                put("wrapped", wrapped.toJson())
            }
        }))
    }.toString().encodeToByteArray()

    companion object {
        /** Refused unless [bytes] are the private part of a keyring of [epoch], whoever wrote it. */
        fun parse(bytes: ByteArray, epoch: Long): KeyringBody =
            signedJson(bytes)?.toBody(epoch)?.takeIf { it.isSound() } ?: throw RefusedBytesException(Check.CONTENT)
    }
}

private fun Identifier.orRecovery(): String = if (this == Identifier.RECOVERY) RECOVERY else toString()

/** 16 zero bytes are never written: the word stands for them. */
private fun JsonElement?.asDeviceOrRecovery(): Identifier? =
    if (asText() == RECOVERY) Identifier.RECOVERY else asIdentifier()?.takeIf { it != Identifier.RECOVERY }

private fun KeyringDevice.toJson(): JsonObject = buildJsonObject {
    put("id", identifier.toString())
    put("name", name)
    put("platform", platform)
    put("x25519", sealingKey.toJson())
    put("ed25519", signingKey.toJson())
    put("state", if (isActive) ACTIVE else REVOKED)
    put("addedBy", addedBy.orRecovery())
    seen?.let { put("seen", it.toJson()) }
}

internal fun SeenCounters.toJson(): JsonObject = buildJsonObject {
    put("max", max)
    put("gaps", buildJsonArray { gaps.forEach { add(JsonArray(listOf(JsonPrimitive(it.first), JsonPrimitive(it.last)))) } })
}

private fun JsonObject.toBody(epoch: Long): KeyringBody? {
    val recovery = this["recovery"] as? JsonObject
    val devices = (this["devices"] as? JsonArray)?.map { (it as? JsonObject)?.toDevice() ?: return null }
    val oldKeys = (this["oldKeys"] as? JsonArray)?.map { it as? JsonObject ?: return null } ?: return null
    // From the epoch before down to 1. The list is as long as it says before anything counts on it.
    if (oldKeys.size.toLong() != epoch - 1 || oldKeys.indices.any { oldKeys[it]["epoch"].asInteger() != epoch - 1 - it }) return null
    return KeyringBody(
        signer = this["signer"].asDeviceOrRecovery() ?: return null,
        devices = devices ?: return null,
        recovery = RecoveryPublicKeys(
            recovery?.get("x25519").asBytes(KEY_BYTES) ?: return null,
            recovery?.get("ed25519").asBytes(KEY_BYTES) ?: return null,
        ),
        oldKeys = oldKeys.map { it["wrapped"].asBytes(WRAPPED_KEY_BYTES) ?: return null },
    )
}

private fun JsonObject.toDevice(): KeyringDevice? {
    val seen = this["seen"]
    val counters = when (this["state"].asText()) {
        ACTIVE -> if (seen == null) null else return null
        REVOKED -> (seen as? JsonObject)?.toCounters() ?: return null
        else -> return null
    }
    return KeyringDevice(
        identifier = this["id"].asIdentifier() ?: return null,
        name = this["name"].asText() ?: return null,
        platform = this["platform"].asText() ?: return null,
        sealingKey = this["x25519"].asBytes(KEY_BYTES) ?: return null,
        signingKey = this["ed25519"].asBytes(KEY_BYTES) ?: return null,
        addedBy = this["addedBy"].asDeviceOrRecovery() ?: return null,
        seen = counters,
    )
}

internal fun JsonObject.toCounters(): SeenCounters? {
    val gaps = (this["gaps"] as? JsonArray)?.map { gap ->
        val ends = (gap as? JsonArray)?.takeIf { it.size == 2 }?.map { it.asInteger() ?: return null } ?: return null
        ends[0]..ends[1]
    }
    return try {
        SeenCounters(this["max"].asInteger() ?: return null, gaps ?: return null)
    } catch (_: IllegalArgumentException) {
        null
    }
}

/** The counters seen of each author. */
internal fun Map<Identifier, SeenCounters>.toJson() = JsonObject(entries.associate { (device, seen) -> device.toString() to seen.toJson() })

internal fun JsonObject.toCovered(): Map<Identifier, SeenCounters>? = entries.associate { (device, seen) ->
    val identifier = Identifier.parse(device)?.takeIf { it != Identifier.RECOVERY } ?: return null
    identifier to ((seen as? JsonObject)?.toCounters() ?: return null)
}

/** The identifier of a device, null for anything else. */
internal fun JsonElement?.asDevice(): Identifier? = asIdentifier()?.takeIf { it != Identifier.RECOVERY }
