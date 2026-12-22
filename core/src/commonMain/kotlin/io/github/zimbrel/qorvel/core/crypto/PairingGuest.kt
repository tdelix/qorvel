package io.github.zimbrel.qorvel.core.crypto

import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException.Check

/**
 * One attempt to join a vault, on the side of the new device: it leaves its [commitment], answers the response of the host by a [reveal], then
 * shows the code of [agree]. The response is read once from the storage and given once here. A refusal ends the attempt, as [close] does.
 */
internal class PairingGuest private constructor(
    private val attempt: PairingAttempt,
    /** From the QR code, null without one. */
    private val shownKey: ByteArray?,
    /** Null for a synced folder. */
    val origin: StorageOrigin?,
    private val self: PairingDevice,
    private val random: (Int) -> ByteArray,
) : AutoCloseable {
    private val committed = attempt.place.commitmentTo(attempt.ephemeral.publicKey, self.bytes)
    private var agreement: GuestAgreement? = null

    val mailbox: Identifier get() = attempt.place.mailbox

    /** The first message. It binds this device to its keys and its name, and tells nothing of them. */
    val commitment: ByteArray get() = byteArrayOf(PAIRING_VERSION) + committed

    /** The last message, once [response] is there. With a QR code, it has to come from someone who saw it. */
    fun reveal(response: ByteArray): ByteArray = attempt.step(0) {
        val content = attempt.openResponse(response, committed)
        val nonceAt = HOST_KEY_AT + KEY_BYTES
        val keysAt = nonceAt + HOST_NONCE_BYTES
        val host = PairingKeys.read(content, keysAt)
        val hostKey = content.copyOfRange(HOST_KEY_AT, nonceAt)
        val isOther = host != null && !self.keys.overlaps(host.identifier, host.sealingKey, host.signingKey)
        if (host == null || !isOther || (shownKey != null && !hostKey.contentEquals(shownKey))) {
            throw RefusedBytesException(Check.CONTENT)
        }
        val vault = Identifier(content.copyOfRange(0, HOST_KEY_AT))
        val guestKey = attempt.ephemeral.publicKey
        attempt.exchange(hostKey, guestKey).use { exchanged ->
            val transcript =
                PairingTranscript(attempt.place, vault, origin?.value.orEmpty(), hostKey, content.copyOfRange(nonceAt, keysAt), guestKey, host, self)
            val message = exchanged.sealReveal(guestKey, self.bytes, committed, response, random(NONCE_BYTES))
            val asksUser = attempt.place.case != PairingCase.HOST_SHOWS_QR
            agreement = GuestAgreement(transcript.code(), asksUser, JoinedVault(vault, host, exchanged.enrolmentToken(transcript)))
            message
        }
    }.also { attempt.wipe() }

    /** Once the storage has taken the reveal, and not before: until then, the code could still help someone choose their keys. */
    fun agree(): GuestAgreement = attempt.step(1) { checkNotNull(agreement).also { agreement = null } }.also { close() }

    override fun close() {
        attempt.close()
        agreement?.close()
    }

    override fun toString(): String = "PairingGuest(hidden)"

    companion object {
        private const val HOST_KEY_AT = Identifier.SIZE

        /** From the text of a QR code, refused unless a device of a vault shows it. [self] was drawn before. */
        fun scan(link: String, self: PairingDevice, random: (Int) -> ByteArray = ::randomBytes): PairingGuest {
            val read = PairingLink.parse(link)
            val attempt = PairingAttempt(PairingPlace(PairingCase.HOST_SHOWS_QR, read.mailbox), drawEphemeral(random), SecretBytes(read.secret))
            return PairingGuest(attempt, read.hostKey, read.origin, self, random)
        }

        /** From the short [code] typed by the user, on the storage chosen and signed in to on this device; a synced folder has no [origin]. */
        fun typing(code: ShortCode, origin: StorageOrigin?, self: PairingDevice, random: (Int) -> ByteArray = ::randomBytes): PairingGuest {
            val attempt = PairingAttempt(PairingPlace(PairingCase.SHORT_CODE, code.mailbox()), drawEphemeral(random), SecretBytes(ByteArray(0)))
            return PairingGuest(attempt, shownKey = null, origin, self, random)
        }
    }
}

/**
 * What the new device shows, for the user to compare on the host. When [asksUser], the user has to say on this device too that both codes are
 * the same: without a QR code, anyone can take the place of the host and offer a vault of their own.
 */
internal class GuestAgreement(val code: String, val asksUser: Boolean, private val vault: JoinedVault) : AutoCloseable {
    /**
     * The vault to join: it is good only once its keyring, signed by the host, holds this device. Until the user said yes when [asksUser],
     * there is none: no token is exchanged and nothing is sent.
     */
    fun join(userSaidYes: Boolean = false): JoinedVault {
        check(userSaidYes || !asksUser) { "the user has not said yes on this device" }
        return vault
    }

    override fun close() = vault.close()

    override fun toString(): String = "GuestAgreement(hidden)"
}

/** The [vault], the [host] whose signature its keyring has to bear, and the token that the storage exchanges once for that of this device. */
internal class JoinedVault(val vault: Identifier, val host: PairingKeys, val enrolmentToken: SecretBytes) : AutoCloseable {
    override fun close() = enrolmentToken.close()

    override fun toString(): String = "JoinedVault(hidden)"
}
