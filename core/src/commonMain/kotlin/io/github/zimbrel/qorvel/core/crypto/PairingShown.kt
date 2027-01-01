package io.github.zimbrel.qorvel.core.crypto

import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException.Check

// The pairing by a QR code that the guest shows: the code, then the one message that goes over the local network.

/** Where the guest listens. */
internal class LanPlace(val address: ByteArray, val port: Int) {
    init {
        require(port in PORTS && isAddressAtHome(address)) { "not a place of a local network" }
    }

    override fun toString(): String = "LanPlace(hidden)"

    companion object {
        /** Those that a system gives by itself. */
        val PORTS = 32768..60999
    }
}

/** What the QR code of the guest holds. [at] is null when nothing reaches it on its network. Closing it wipes the [secret]. */
internal class ShownLink(val guestKey: ByteArray, val secret: ByteArray, val at: LanPlace?) : AutoCloseable {
    override fun close() = secret.fill(0)

    fun toText(): String {
        val bytes = byteArrayOf(PAIRING_VERSION, PairingCase.GUEST_SHOWS_QR.byte) + guestKey + secret + u16(at?.port ?: 0) + (at?.address ?: ByteArray(0))
        return QrText.of(bytes).also { bytes.fill(0) }
    }

    override fun toString(): String = "ShownLink(hidden)"

    companion object {
        private const val CASE_AT = 1
        private const val KEY_AT = CASE_AT + 1
        private const val SECRET_AT = KEY_AT + KEY_BYTES
        private const val PORT_AT = SECRET_AT + PAIRING_SECRET_BYTES
        private const val ADDRESS_AT = PORT_AT + LENGTH_BYTES
        private val SIZES = listOf(0, IPV4_BYTES, IPV6_BYTES).map { ADDRESS_AT + it }

        /** Refused unless [text] is what [toText] gives: any QR code can come here. */
        fun parse(text: String): ShownLink {
            val bytes = QrText.read(text) ?: throw RefusedBytesException(Check.CONTENT)
            try {
                return parse(bytes)
            } finally {
                bytes.fill(0)
            }
        }

        private fun parse(bytes: ByteArray): ShownLink {
            if (bytes.isEmpty()) throw RefusedBytesException(Check.LENGTH)
            if (bytes[0] != PAIRING_VERSION) throw RefusedBytesException(Check.VERSION)
            if (bytes.size > CASE_AT && bytes[CASE_AT] != PairingCase.GUEST_SHOWS_QR.byte) {
                throw RefusedBytesException(if (bytes[CASE_AT] == PairingCase.HOST_SHOWS_QR.byte) Check.CASE else Check.CONTENT)
            }
            if (bytes.size !in SIZES) throw RefusedBytesException(Check.LENGTH)
            val port = readU16(bytes, PORT_AT)
            val address = bytes.copyOfRange(ADDRESS_AT, bytes.size)
            val isPortRight = if (address.isEmpty()) port == 0 else port in LanPlace.PORTS
            if (!isPortRight) throw RefusedBytesException(Check.PORT)
            if (address.isNotEmpty() && !isAddressAtHome(address)) throw RefusedBytesException(Check.ADDRESS)
            val guestKey = bytes.copyOfRange(KEY_AT, SECRET_AT)
            if (isLowOrder(guestKey)) throw RefusedBytesException(Check.PUBLIC_KEY)
            return ShownLink(guestKey, bytes.copyOfRange(SECRET_AT, PORT_AT), if (port == 0) null else LanPlace(address, port))
        }
    }
}

/** The mailbox of an attempt by that code once the address of the storage is typed: the code alone names it. */
internal fun shownMailbox(secret: SecretBytes, guestKey: ByteArray): Identifier =
    hkdfSha256(secret, pairingLabel("box-shown"), Identifier.SIZE, salt = sha256(guestKey)).use { id -> id.read { Identifier(it) } }

/** What the host says to the guest over the local network: where the mailbox is. */
internal class LanMessage(val hostKey: ByteArray, val mailbox: Identifier, val origin: StorageOrigin) {
    override fun toString(): String = "LanMessage(hidden)"

    companion object {
        private const val NONCE_AT = 1 + KEY_BYTES
        private const val SEALED_AT = NONCE_AT + NONCE_BYTES

        /** What one datagram carries everywhere without being cut. */
        const val LONGEST = 1200
        private val SIZES = SEALED_AT + Identifier.SIZE + LENGTH_BYTES + 1 + TAG_BYTES..LONGEST

        /** Null for an [origin] that the guest would refuse, or that does not go in one datagram. */
        fun seal(attempt: PairingAttempt, guestKey: ByteArray, origin: StorageOrigin, random: (Int) -> ByteArray): ByteArray? {
            if (!origin.isElsewhere()) return null
            val hostKey = attempt.ephemeral.publicKey
            val nonce = random(NONCE_BYTES)
            val content = attempt.place.mailbox.toByteArray() + withLength(origin.value.encodeToByteArray())
            val sealed = keyOf(attempt.ephemeral.privateKey, guestKey, attempt.shown, hostKey, guestKey).use { aeadSeal(it, nonce, data(hostKey, guestKey), content) }
            return (byteArrayOf(PAIRING_VERSION) + hostKey + nonce + sealed).takeIf { it.size in SIZES }
        }

        /** Refused unless whoever sent [message] saw the code of [guest] and its [secret]. */
        fun open(message: ByteArray, guest: KeyPair, secret: SecretBytes): LanMessage {
            checkFormat(message, SIZES)
            val hostKey = message.copyOfRange(1, NONCE_AT)
            val content = keyOf(guest.privateKey, hostKey, secret, hostKey, guest.publicKey).use {
                aeadOpen(it, message.copyOfRange(NONCE_AT, SEALED_AT), data(hostKey, guest.publicKey), message.copyOfRange(SEALED_AT, message.size))
            }
            val originAt = Identifier.SIZE + LENGTH_BYTES
            val isWhole = content.size == originAt + readU16(content, Identifier.SIZE)
            val origin = if (isWhole) originOf(content.copyOfRange(originAt, content.size))?.takeIf { it.isElsewhere() } else null
            return LanMessage(hostKey, Identifier(content.copyOfRange(0, Identifier.SIZE)), origin ?: throw RefusedBytesException(Check.CONTENT))
        }

        private fun keyOf(own: SecretBytes, other: ByteArray, shown: SecretBytes, hostKey: ByteArray, guestKey: ByteArray): SecretBytes =
            x25519(own, other).use { shared -> shared.read { a -> shown.read { b -> SecretBytes(a + b) } } }
                .use { hkdfSha256(it, pairingLabel("lan"), KEY_BYTES, salt = sha256(hostKey, guestKey)) }

        private fun data(hostKey: ByteArray, guestKey: ByteArray): ByteArray = pairingLabel("lan") + PAIRING_VERSION + PairingCase.GUEST_SHOWS_QR.byte + hostKey + guestKey
    }
}

private const val IPV4_BYTES = 4
private const val IPV6_BYTES = 16

/** Whether [address], of 4 or 16 bytes, is of a network at home: private or link-local in IPv4, unique local in IPv6. */
fun isAddressAtHome(address: ByteArray): Boolean {
    fun at(index: Int) = address[index].toInt() and 0xff
    return when (address.size) {
        IPV4_BYTES -> at(0) == 10 || at(0) == 172 && at(1) in 16..31 || at(0) == 192 && at(1) == 168 || at(0) == 169 && at(1) == 254
        IPV6_BYTES -> at(0) and 0xfe == 0xfc
        else -> false
    }
}

/** Whether it can be that of a storage for another device: over a safe connection, and not the device that reads it. */
internal fun StorageOrigin.isElsewhere(): Boolean {
    val host = value.removePrefix("https://").takeIf { it != value } ?: return false
    if (host.startsWith("[")) return host.substring(1, host.indexOf(']')).let { it != "::" && it != "::1" && !it.startsWith("::ffff:") }
    val name = host.substringBefore(':')
    return name != "localhost" && !name.endsWith(".localhost") && !IPV4_OF_THE_READER.matches(name)
}

/** A name can begin by these digits too. */
private val IPV4_OF_THE_READER = Regex("(127|0)(\\.[0-9]+){3}")
