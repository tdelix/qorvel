package io.github.zimbrel.qorvel.core.crypto

import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException.Check

/** Vault, ephemeral key and nonce of the host, then its keys. */
private const val RESPONSE_CONTENT_BYTES = Identifier.SIZE + KEY_BYTES + HOST_NONCE_BYTES + KEYS_BYTES
private const val RESPONSE_BYTES = 1 + NONCE_BYTES + RESPONSE_CONTENT_BYTES + TAG_BYTES
private const val CLEAR_RESPONSE_BYTES = 1 + RESPONSE_CONTENT_BYTES
private const val REVEAL_NONCE_AT = 1 + KEY_BYTES
private const val REVEAL_SEALED_AT = REVEAL_NONCE_AT + NONCE_BYTES

internal val REVEAL_BYTES =
    REVEAL_SEALED_AT + DESCRIPTION_BYTES.first + TAG_BYTES..REVEAL_SEALED_AT + DESCRIPTION_BYTES.last + TAG_BYTES

/** The version first, then the length: what is inside is looked at only after both. */
internal fun checkFormat(message: ByteArray, sizes: IntRange) {
    if (message.isEmpty()) throw RefusedBytesException(Check.LENGTH)
    if (message[0] != PAIRING_VERSION) throw RefusedBytesException(Check.VERSION)
    if (message.size !in sizes) throw RefusedBytesException(Check.LENGTH)
}

/** What binds the guest to [guestKey] and to what it says of itself, [described]. */
internal fun PairingPlace.commitmentTo(guestKey: ByteArray, described: ByteArray): ByteArray =
    sha256(pairingLabel("commit"), bytes, guestKey, described)

internal fun drawEphemeral(random: (Int) -> ByteArray): KeyPair {
    val privateKey = SecretBytes(random(KEY_BYTES))
    return KeyPair(x25519PublicKey(privateKey), privateKey)
}

/**
 * The secrets of one side for one attempt: its [ephemeral] pair and [shown], what the QR code gives, empty without one. Its steps are taken in
 * order, once each; one that fails wipes everything, and none follows.
 */
internal class PairingAttempt(val place: PairingPlace, val ephemeral: KeyPair, val shown: SecretBytes) : AutoCloseable {
    private var next = 0

    fun <T> step(number: Int, block: () -> T): T {
        check(next == number) { "a pairing takes each step once, in order" }
        next = CLOSED
        var isDone = false
        try {
            return block().also { isDone = true }
        } finally {
            if (isDone) next = number + 1 else wipe()
        }
    }

    /** Without a QR code, nothing secret is shared yet and [content] goes in clear: it holds nothing secret either. */
    fun sealResponse(content: ByteArray, commitment: ByteArray, random: (Int) -> ByteArray): ByteArray {
        if (place.case == PairingCase.SHORT_CODE) return byteArrayOf(PAIRING_VERSION) + content
        val nonce = random(NONCE_BYTES)
        return byteArrayOf(PAIRING_VERSION) + nonce + responseKey().use { aeadSeal(it, nonce, responseData(commitment), content) }
    }

    /**
     * What the host said. With a QR code, refused unless it saw [commitment] and knows the secret of the code. Without one, anyone could have
     * written it: the reveal then tells the host what was read, and the confirmation code tells the user the rest.
     */
    fun openResponse(message: ByteArray, commitment: ByteArray): ByteArray {
        if (place.case == PairingCase.SHORT_CODE) {
            checkFormat(message, CLEAR_RESPONSE_BYTES..CLEAR_RESPONSE_BYTES)
            return message.copyOfRange(1, message.size)
        }
        checkFormat(message, RESPONSE_BYTES..RESPONSE_BYTES)
        val nonce = message.copyOfRange(1, 1 + NONCE_BYTES)
        return responseKey().use { aeadOpen(it, nonce, responseData(commitment), message.copyOfRange(1 + NONCE_BYTES, message.size)) }
    }

    /** What both sides have once each has the ephemeral key of the other. */
    fun exchange(hostKey: ByteArray, guestKey: ByteArray): PairingExchange {
        val otherKey = if (ephemeral.publicKey.contentEquals(hostKey)) guestKey else hostKey
        val secret = x25519(ephemeral.privateKey, otherKey).use { shared -> shared.read { a -> shown.read { b -> SecretBytes(a + b) } } }
        return PairingExchange(place, secret, sha256(hostKey, guestKey))
    }

    private fun responseKey(): SecretBytes = hkdfSha256(shown, pairingLabel("response"), KEY_BYTES, salt = place.mailbox.toByteArray())

    private fun responseData(commitment: ByteArray): ByteArray = pairingLabel("response") + place.bytes + commitment

    /** The secrets are no longer needed, but a step may still follow. */
    fun wipe() {
        ephemeral.close()
        shown.close()
    }

    override fun close() {
        next = CLOSED
        wipe()
    }

    private companion object {
        const val CLOSED = -1
    }
}

/** The [secret] that both ephemeral keys give, tied to what the QR code showed. Closing it wipes it. */
internal class PairingExchange(private val place: PairingPlace, private val secret: SecretBytes, private val keysHash: ByteArray) : AutoCloseable {

    /** [described] is the guest as it presents itself; [response] is what it answers, to the last byte. */
    fun sealReveal(guestKey: ByteArray, described: ByteArray, commitment: ByteArray, response: ByteArray, nonce: ByteArray): ByteArray =
        byteArrayOf(PAIRING_VERSION) + guestKey + nonce +
            revealKey().use { aeadSeal(it, nonce, revealData(commitment, response), described) }

    fun openReveal(message: ByteArray, commitment: ByteArray, response: ByteArray): ByteArray {
        val nonce = message.copyOfRange(REVEAL_NONCE_AT, REVEAL_SEALED_AT)
        return revealKey().use { aeadOpen(it, nonce, revealData(commitment, response), message.copyOfRange(REVEAL_SEALED_AT, message.size)) }
    }

    /** What lets the guest get a token of its own from the storage. It travels nowhere: each side computes it. */
    fun enrolmentToken(transcript: PairingTranscript): SecretBytes =
        hkdfSha256(secret, pairingLabel("enrol"), KEY_BYTES, salt = sha256(transcript.bytes))

    override fun close() = secret.close()

    private fun revealKey(): SecretBytes = hkdfSha256(secret, pairingLabel("reveal"), KEY_BYTES, salt = keysHash)

    private fun revealData(commitment: ByteArray, response: ByteArray): ByteArray =
        pairingLabel("reveal") + place.bytes + commitment + sha256(response)
}

internal fun pairingLabel(use: String): ByteArray = "qorvel/v1/pair-$use".encodeToByteArray()
