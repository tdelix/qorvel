package io.github.zimbrel.qorvel.core.crypto

import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException.Check

/**
 * One attempt to add a device, on the side of a device of the vault: [answer] to the commitment of the guest, then [agree] on its reveal. Each
 * message is read once from the storage and given once here. A refusal ends the attempt, as [close] does: nothing of it serves again, and the
 * caller deletes the mailbox.
 */
internal class PairingHost private constructor(
    private val attempt: PairingAttempt,
    private val vault: Identifier,
    private val origin: StorageOrigin?,
    private val devices: List<KeyringDevice>,
    private val self: PairingKeys,
    /** From the QR code of the guest, null when it shows none. */
    private val shownKey: ByteArray?,
    private val random: (Int) -> ByteArray,
) : AutoCloseable {
    /** What tells the guest, over the local network, where the mailbox is. Null when that network is not to be used, or cannot carry it. */
    var lanMessage: ByteArray? = null
        private set
    private lateinit var commitment: ByteArray
    private lateinit var hostNonce: ByteArray
    private lateinit var response: ByteArray

    val mailbox: Identifier get() = attempt.place.mailbox

    /** Text of the QR code, null without one. It holds a secret: shown on the screen, and nowhere else. None once the attempt is over. */
    val link: String? get() = if (attempt.place.case == PairingCase.HOST_SHOWS_QR) linkText() else null

    /** The response to [message], the commitment of the guest. The nonce of the host is drawn now that the guest can change nothing. */
    fun answer(message: ByteArray): ByteArray = attempt.step(0) {
        checkFormat(message, COMMITMENT_BYTES..COMMITMENT_BYTES)
        commitment = message.copyOfRange(1, message.size)
        hostNonce = random(HOST_NONCE_BYTES)
        val content = vault.toByteArray() + attempt.ephemeral.publicKey + hostNonce + self.bytes
        response = attempt.sealResponse(content, commitment, random)
        response
    }

    /** What [message], the reveal of the guest, leads to. Nothing in the vault has changed yet. */
    fun agree(message: ByteArray): HostAgreement = attempt.step(1) {
        checkFormat(message, REVEAL_BYTES)
        val guestKey = message.copyOfRange(1, 1 + KEY_BYTES)
        if (shownKey != null && !guestKey.contentEquals(shownKey)) throw RefusedBytesException(Check.SHOWN_KEY)
        attempt.exchange(attempt.ephemeral.publicKey, guestKey).use { exchanged ->
            val described = exchanged.openReveal(message, commitment, response)
            if (!attempt.place.commitmentTo(guestKey, described).contentEquals(commitment)) throw RefusedBytesException(Check.COMMITMENT)
            val guest = PairingDevice.parse(described)
            // Revoked ones too: none comes back under what it had.
            if (devices.any { guest.keys.overlaps(it.identifier, it.sealingKey, it.signingKey) }) throw RefusedBytesException(Check.KNOWN)
            val transcript =
                PairingTranscript(attempt.place, vault, origin?.value.orEmpty(), attempt.ephemeral.publicKey, hostNonce, guestKey, self, guest)
            HostAgreement(transcript.code(), guest, self.identifier, exchanged.enrolmentToken(transcript).use { token -> token.read { sha256(it) } })
        }
    }.also { close() }

    override fun close() = attempt.close()

    private fun linkText(): String =
        attempt.shown.read { PairingLink(mailbox, attempt.ephemeral.publicKey, it, checkNotNull(origin)).toText() }

    override fun toString(): String = "PairingHost(hidden)"

    companion object {
        /**
         * Shows a QR code for the vault at [origin]. [self] is the active one of its [devices] that adds another. [random] is known only in a
         * test.
         */
        fun showingCode(
            vault: Identifier,
            origin: StorageOrigin,
            devices: List<KeyringDevice>,
            self: Identifier,
            random: (Int) -> ByteArray = ::randomBytes,
        ): PairingHost {
            val host = hostKeys(devices, self)
            val place = PairingPlace(PairingCase.HOST_SHOWS_QR, Identifier(random(Identifier.SIZE)))
            val ephemeral = drawEphemeral(random)
            val attempt = PairingAttempt(place, ephemeral, SecretBytes(random(PAIRING_SECRET_BYTES)))
            return PairingHost(attempt, vault, origin, devices, host, shownKey = null, random)
        }

        /**
         * Answers the QR code [read] on the guest, for the vault at [origin]: over the local network ([lanMessage]), or once the user has the guest know that origin when
         * [isAddressTyped]. The same code may be read again: each time has a key of its own.
         */
        fun answeringCode(
            read: ShownLink,
            isAddressTyped: Boolean,
            vault: Identifier,
            origin: StorageOrigin,
            devices: List<KeyringDevice>,
            self: Identifier,
            random: (Int) -> ByteArray = ::randomBytes,
        ): PairingHost {
            val host = hostKeys(devices, self)
            val secret = SecretBytes(read.secret.copyOf())
            val place = if (isAddressTyped) {
                PairingPlace(PairingCase.GUEST_SHOWS_QR_AND_ADDRESS_IS_TYPED, shownMailbox(secret, read.guestKey))
            } else {
                PairingPlace(PairingCase.GUEST_SHOWS_QR, Identifier(random(Identifier.SIZE)))
            }
            val attempt = PairingAttempt(place, drawEphemeral(random), secret)
            return PairingHost(attempt, vault, origin, devices, host, read.guestKey, random).apply {
                if (!isAddressTyped) lanMessage = LanMessage.seal(attempt, read.guestKey, origin, random)
            }
        }

        /** Shows [code], drawn for this attempt, which the user types on a device without a camera. A synced folder has no [origin]. */
        fun showingShortCode(
            code: ShortCode,
            vault: Identifier,
            origin: StorageOrigin?,
            devices: List<KeyringDevice>,
            self: Identifier,
            random: (Int) -> ByteArray = ::randomBytes,
        ): PairingHost {
            val host = hostKeys(devices, self)
            val attempt = PairingAttempt(PairingPlace(PairingCase.SHORT_CODE, code.mailbox()), drawEphemeral(random), SecretBytes(ByteArray(0)))
            return PairingHost(attempt, vault, origin, devices, host, shownKey = null, random)
        }

        private fun hostKeys(devices: List<KeyringDevice>, self: Identifier): PairingKeys {
            val host = devices.singleOrNull { it.identifier == self && it.isActive }
            require(host != null) { "only an active device of the vault adds another" }
            return PairingKeys(self, host.sealingKey, host.signingKey)
        }
    }
}

/** What the host shows: [code], and the name that the guest gives itself. The user says whether the guest shows the same code. */
internal class HostAgreement(val code: String, private val guest: PairingDevice, private val self: Identifier, private val tokenHash: ByteArray) {
    val guestName: String get() = guest.name

    /** Only once the user said that both codes are the same. */
    fun accept(): AcceptedGuest = AcceptedGuest(
        KeyringDevice(guest.keys.identifier, guest.name, guest.platform, guest.keys.sealingKey, guest.keys.signingKey, addedBy = self),
        tokenHash,
    )

    override fun toString(): String = "HostAgreement(hidden)"
}

/**
 * The [device] to add to the next keyring and, once that is done, the hash that lets it get a token from the storage. The storage learns
 * [enrolmentTokenHash] no sooner.
 */
internal class AcceptedGuest(val device: KeyringDevice, val enrolmentTokenHash: ByteArray) {
    override fun toString(): String = "AcceptedGuest(hidden)"
}
