package io.github.zimbrel.qorvel.core.crypto

import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException.Check
import kotlin.io.encoding.Base64

// What both sides of a pairing have in common. The host is the device of the vault that adds another, the guest is the one that is added.

internal const val PAIRING_VERSION: Byte = 1
private const val HASH_BYTES = 32
internal const val COMMITMENT_BYTES = 1 + HASH_BYTES
internal const val PAIRING_SECRET_BYTES = 16
internal const val HOST_NONCE_BYTES = 32
internal const val KEYS_BYTES = Identifier.SIZE + 2 * KEY_BYTES
private const val MAX_TEXT_BYTES = 64
internal const val LENGTH_BYTES = 2

/** What the guest says of itself: its keys, then two texts of 1 to 64 bytes, each after its length. */
internal val DESCRIPTION_BYTES = KEYS_BYTES + 2 * (LENGTH_BYTES + 1)..KEYS_BYTES + 2 * (LENGTH_BYTES + MAX_TEXT_BYTES)

/** Who shows what. No message of one is good in another. */
internal enum class PairingCase(val byte: Byte) {
    /** The host shows a QR code that the guest reads. */
    HOST_SHOWS_QR(1),

    /** The guest shows a QR code that the host reads, and learns the mailbox by the local network. */
    GUEST_SHOWS_QR(2),

    /** No camera: the user types on the guest the short code that the host shows. It names the mailbox and nothing more. */
    SHORT_CODE(3),

    /** The guest shows the QR code of [GUEST_SHOWS_QR], and the user types there the address of the storage. The code names the mailbox. */
    GUEST_SHOWS_QR_AND_ADDRESS_IS_TYPED(4),
}

/** The one attempt that a message belongs to. */
internal class PairingPlace(val case: PairingCase, val mailbox: Identifier) {
    val bytes: ByteArray get() = byteArrayOf(case.byte) + mailbox.toByteArray()
}

/** The public part of a device: what its peer needs to seal to it and to know its signature. */
internal class PairingKeys(val identifier: Identifier, val sealingKey: ByteArray, val signingKey: ByteArray) {
    init {
        require(identifier != Identifier.RECOVERY) { "this identifier is not that of a device" }
        require(sealingKey.size == KEY_BYTES && signingKey.size == KEY_BYTES) { "a public key holds $KEY_BYTES bytes" }
        require(!isLowOrder(sealingKey)) { "nothing can be sealed to this key" }
        require(!sealingKey.contentEquals(signingKey)) { "a key serves for one thing" }
    }

    val bytes: ByteArray get() = identifier.toByteArray() + sealingKey + signingKey

    /** Whether they have anything in common, a key of one use for the other included: two devices of a vault have nothing. */
    fun overlaps(identifier: Identifier, sealingKey: ByteArray, signingKey: ByteArray): Boolean =
        this.identifier == identifier ||
            listOf(this.sealingKey, this.signingKey).any { it.contentEquals(sealingKey) || it.contentEquals(signingKey) }

    override fun toString(): String = "PairingKeys($identifier)"

    companion object {
        /** Null for what no keyring takes: the identifier of the recovery keys, a key to which nothing can be sealed, one key for both uses. */
        fun read(bytes: ByteArray, at: Int): PairingKeys? {
            val sealingKeyAt = at + Identifier.SIZE
            val signingKeyAt = sealingKeyAt + KEY_BYTES
            val identifier = Identifier(bytes.copyOfRange(at, sealingKeyAt)).takeIf { it != Identifier.RECOVERY } ?: return null
            val sealingKey = bytes.copyOfRange(sealingKeyAt, signingKeyAt)
            val signingKey = bytes.copyOfRange(signingKeyAt, signingKeyAt + KEY_BYTES)
            return if (isLowOrder(sealingKey) || sealingKey.contentEquals(signingKey)) null else PairingKeys(identifier, sealingKey, signingKey)
        }
    }
}

/** The guest as it presents itself. [name] and [platform] are short texts of one line, for the host shows them before the user says yes. */
internal class PairingDevice(val keys: PairingKeys, val name: String, val platform: String) {
    init {
        require(isShown(name) && isShown(platform)) { "a name has 1 to $MAX_TEXT_BYTES bytes, on one line" }
    }

    val bytes: ByteArray get() = keys.bytes + withLength(name.encodeToByteArray()) + withLength(platform.encodeToByteArray())

    override fun toString(): String = "PairingDevice(${keys.identifier})"

    companion object {
        /** Refused unless [bytes] are those of a device, to the last one. */
        fun parse(bytes: ByteArray): PairingDevice {
            val keys = if (bytes.size < KEYS_BYTES) null else PairingKeys.read(bytes, 0)
            val name = textAt(bytes, KEYS_BYTES)
            val platform = name?.let { textAt(bytes, it.end) }
            if (keys == null || platform == null || platform.end != bytes.size) throw RefusedBytesException(Check.CONTENT)
            return PairingDevice(keys, name.value, platform.value)
        }

        /** What of [text] a device can call itself: without what a reader refuses, and as long as it takes. Null when that shows nothing. */
        fun shownOf(text: String): String? {
            // Half of a character becomes a sign of its own.
            val whole = text.encodeToByteArray().decodeToString()
            val kept = whole.filterIndexed { at, _ -> !whole.isHiddenAt(at) }
            var end = kept.length
            while (end > 0 && (kept[end - 1].isHighSurrogate() || kept.substring(0, end).encodeToByteArray().size > MAX_TEXT_BYTES)) end--
            val short = kept.substring(0, end)
            // What stood beside a joiner may be gone.
            return short.takeIf(::isShown) ?: short.filter { it != JOINER }.takeIf(::isShown)
        }

        private class Text(val value: String, val end: Int)

        private fun textAt(bytes: ByteArray, at: Int): Text? {
            if (at + LENGTH_BYTES > bytes.size) return null
            val start = at + LENGTH_BYTES
            val end = start + readU16(bytes, at)
            if (end > bytes.size) return null
            return try {
                Text(bytes.decodeToString(start, end, throwOnInvalidSequence = true), end).takeIf { isShown(it.value) }
            } catch (_: CharacterCodingException) {
                null
            }
        }

        /** Whether [text] is one that a reader takes, in a pairing and in a keyring. */
        fun isShown(text: String): Boolean {
            val size = try {
                text.encodeToByteArray(throwOnInvalidSequence = true).size
            } catch (_: CharacterCodingException) {
                return false
            }
            return size in 1..MAX_TEXT_BYTES && text.any { !it.isEmptySpace() } && text.indices.none { text.isHiddenAt(it) }
        }

        /** True for what a name would show nothing of, or that would have it show as something else. */
        private fun String.isHiddenAt(at: Int): Boolean = when (val char = this[at]) {
            JOINER -> !(at > 0 && this[at - 1].isInEmoji() && at < lastIndex && this[at + 1].isInEmoji())
            else -> char.isISOControl() || char in HIDDEN || HIDDEN_RANGES.any { char in it }
        }

        /** What stands on either side of a [JOINER] in an emoji made of several: a symbol, half of a character past U+FFFF, or what asks for a picture. */
        private fun Char.isInEmoji() = this in '\u2190'..'\u2bff' || isSurrogate() || this == '\ufe0f'

        private fun Char.isEmptySpace() = this in SPACES || this in '\u2000'..'\u200a' || this in '\ufe00'..'\ufe0f'

        /** Puts emojis together, and shows nothing anywhere else. */
        private const val JOINER = '\u200d'

        /** The soft hyphen, the Arabic mark of direction, and the mark of the order of the bytes. */
        private const val HIDDEN = "\u00ad\u061c\ufeff"

        /** Of no width, or marks of direction; ends of lines, then what turns the direction of a text; of no width again, isolates included. */
        private val HIDDEN_RANGES = listOf('\u200b'..'\u200f', '\u2028'..'\u202e', '\u2060'..'\u206f')
        private const val SPACES = " \u00a0\u202f\u205f\u3000"
    }
}

/** What the QR code of the host holds. Whoever sees it can take the place of the guest: only the confirmation code then tells. */
internal class PairingLink(val mailbox: Identifier, val hostKey: ByteArray, val secret: ByteArray, val origin: StorageOrigin) {

    fun toText(): String {
        val bytes = byteArrayOf(PAIRING_VERSION) + PairingPlace(PairingCase.HOST_SHOWS_QR, mailbox).bytes + hostKey + secret +
            withLength(origin.value.encodeToByteArray())
        return QrText.of(bytes).also { bytes.fill(0) }
    }

    override fun toString(): String = "PairingLink(hidden)"

    companion object {
        private const val CASE_AT = 1
        private const val MAILBOX_AT = CASE_AT + 1
        private const val HOST_KEY_AT = MAILBOX_AT + Identifier.SIZE
        private const val SECRET_AT = HOST_KEY_AT + KEY_BYTES
        private const val LENGTH_AT = SECRET_AT + PAIRING_SECRET_BYTES
        private const val ORIGIN_AT = LENGTH_AT + LENGTH_BYTES

        /** Refused unless [text] is what [toText] gives: any QR code can come here. */
        fun parse(text: String): PairingLink {
            val bytes = QrText.read(text) ?: throw RefusedBytesException(Check.CONTENT)
            try {
                return parse(bytes)
            } finally {
                bytes.fill(0)
            }
        }

        private fun parse(bytes: ByteArray): PairingLink {
            if (bytes.isEmpty()) throw RefusedBytesException(Check.LENGTH)
            if (bytes[0] != PAIRING_VERSION) throw RefusedBytesException(Check.VERSION)
            if (bytes.size > CASE_AT && bytes[CASE_AT] != PairingCase.HOST_SHOWS_QR.byte) throw RefusedBytesException(Check.CONTENT)
            if (bytes.size < ORIGIN_AT || bytes.size != ORIGIN_AT + readU16(bytes, LENGTH_AT)) throw RefusedBytesException(Check.LENGTH)
            val origin = originOf(bytes.copyOfRange(ORIGIN_AT, bytes.size)) ?: throw RefusedBytesException(Check.CONTENT)
            val hostKey = bytes.copyOfRange(HOST_KEY_AT, SECRET_AT)
            if (isLowOrder(hostKey)) throw RefusedBytesException(Check.PUBLIC_KEY)
            return PairingLink(Identifier(bytes.copyOfRange(MAILBOX_AT, HOST_KEY_AT)), hostKey, bytes.copyOfRange(SECRET_AT, LENGTH_AT), origin)
        }
    }
}

/** What the QR codes of a pairing write: one text for the same bytes, and no other. */
internal object QrText {
    private const val PREFIX = "QORVEL:"
    private val base64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)

    fun of(bytes: ByteArray): String = PREFIX + base64.encode(bytes)

    /** Null for a text that [of] does not give. */
    fun read(text: String): ByteArray? {
        if (!text.startsWith(PREFIX)) return null
        val written = text.substring(PREFIX.length)
        return try {
            base64.decode(written).takeIf { base64.encode(it) == written }
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}

/** A byte that is no text becomes a character that no origin has. */
internal fun originOf(bytes: ByteArray): StorageOrigin? = try {
    StorageOrigin(bytes.decodeToString())
} catch (_: IllegalArgumentException) {
    null
}

/** Everything both sides have to agree on. [origin] is empty for a storage that has none. */
internal class PairingTranscript(
    place: PairingPlace,
    vault: Identifier,
    origin: String,
    hostKey: ByteArray,
    hostNonce: ByteArray,
    guestKey: ByteArray,
    host: PairingKeys,
    guest: PairingDevice,
) {
    val bytes: ByteArray = pairingLabel("transcript") + place.case.byte + vault.toByteArray() + withLength(origin.encodeToByteArray()) +
        place.mailbox.toByteArray() + hostKey + hostNonce + guestKey + host.bytes + guest.bytes

    /** Six digits that the user compares on both screens. Never typed, sent nor logged. */
    fun code(): String = SecretBytes(bytes.copyOf()).use { all ->
        hkdfSha256(all, CODE_LABEL.encodeToByteArray(), ULong.SIZE_BYTES).use { drawn ->
            val number = drawn.read { it.fold(0uL) { value, byte -> value shl 8 or byte.toUByte().toULong() } }
            (number % CODES).toString().padStart(CODE_DIGITS, '0')
        }
    }

    override fun toString(): String = "PairingTranscript(hidden)"

    private companion object {
        const val CODE_LABEL = "qorvel/v1/sas"
        const val CODES = 1_000_000uL
        const val CODE_DIGITS = 6
    }
}

internal fun withLength(bytes: ByteArray): ByteArray = u16(bytes.size) + bytes
