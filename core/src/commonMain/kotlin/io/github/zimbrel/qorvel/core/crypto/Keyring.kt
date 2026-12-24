package io.github.zimbrel.qorvel.core.crypto

import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException.Check

private const val INSIDE_LABEL = "qorvel/v1/inside-keyring"
internal const val KEYRING_LABEL = "qorvel/v1/keyring"
internal const val NEW_CODE_LABEL = "qorvel/v1/new-code"

/** Who opens a keyring: a device, or the 24 words under [Identifier.RECOVERY]. [privateKey] stays the caller's to close. */
internal class KeyringReader(val identifier: Identifier, val privateKey: SecretBytes)

/**
 * The keyring of a vault, checked: its devices, the public keys of the 24 words, and the vault keys, wiped by [close].
 *
 * There is no way to one but [openNext], [openWithWords], [openFromBackup], [openFromHost] and [reopen]. Whoever keeps one keeps its [bytes] and its [hash] too.
 */
internal class Keyring private constructor(val bytes: ByteArray, private val sealed: SealedKeyring, inside: OpenedKeyring) : AutoCloseable {
    val vault: Identifier get() = sealed.vault
    val version: Long get() = sealed.version
    val epoch: Long get() = sealed.epoch
    val hash: ByteArray = sha256(bytes)
    val body: KeyringBody = inside.body
    val vaultKey: SecretBytes = inside.vaultKey

    /** The vault key of [epoch], this one or an earlier one, which the caller closes; null for one that is not known yet. */
    fun vaultKeyOf(epoch: Long): SecretBytes? {
        if (epoch !in 1..this.epoch) return null
        var key = SecretBytes(vaultKey.read { it.copyOf() })
        body.oldKeys.take((this.epoch - epoch).toInt()).forEachIndexed { index, wrapped ->
            key = key.use { unwrapVaultKey(wrapped, it, vault, this.epoch - index) }
        }
        return key
    }

    /** The key that proves what [author] signs, null for whoever has no right to write: an unknown device or a revoked one. */
    fun signingKeyOf(author: Identifier): ByteArray? = body.devices.find { it.identifier == author && it.isActive }?.signingKey

    /**
     * Reads the keyring that comes after this one, null when [bytes] are this one again. Everything is checked against what this one says:
     * who may sign, what may change. An older one, another one of this version or one that does not follow is refused.
     */
    fun openNext(bytes: ByteArray, reader: KeyringReader): Keyring? {
        val next = SealedKeyring(bytes)
        next.checkVault(vault)
        when {
            next.version < version -> throw RefusedBytesException(Check.ROLLBACK)
            next.version == version -> return if (bytes.contentEquals(this.bytes)) null else throw RefusedBytesException(Check.FORK)
            next.version > version + 1 -> throw RefusedBytesException(Check.GAP)
            !next.previousHash.contentEquals(hash) -> throw RefusedBytesException(Check.CHAIN)
            next.epoch !in epoch..epoch + 1 -> throw RefusedBytesException(Check.EPOCH)
        }
        return opened(bytes, next, reader) { inside ->
            next.checkSignatures(inside.body, this)
            inside.body.checkFollows(body, sameEpoch = next.epoch == epoch)
            val before = if (next.epoch == epoch) null else vaultKeyBefore(next, inside)
            val kept = if (before == null) inside.vaultKey.sameAs(vaultKey) else before.use { it.sameAs(vaultKey) && !inside.vaultKey.sameAs(vaultKey) }
            val older = inside.body.oldKeys.takeLast(body.oldKeys.size)
            val same = older.indices.all { older[it].contentEquals(body.oldKeys[it]) }
            if (!kept || !same) throw RefusedBytesException(Check.CONTENT)
        }
    }

    override fun close() = vaultKey.close()

    override fun toString(): String = "Keyring($vault, version $version)"

    companion object {
        /**
         * Where a device that holds nothing yet starts from: a keyring that [words] signed, the first one or one of theirs since. What
         * comes after it is read by [openNext]. Any device knows the public keys of the words and could make a later one to deceive:
         * only a signature of the words counts here.
         */
        fun openWithWords(bytes: ByteArray, vault: Identifier, words: RecoveryKeys): Keyring {
            return openedByWords(bytes, vault, words) { sealed, inside, signingKey ->
                if (inside.body.signer != Identifier.RECOVERY) throw RefusedBytesException(Check.AUTHOR)
                sealed.checkFromWords(signingKey)
            }
        }

        /**
         * The keyring that a backup carries, opened with the [words] it was made for. Nothing before it vouches for it: when a device signed it, that
         * device was of the vault at some time, and nothing says that it still is.
         */
        fun openFromBackup(bytes: ByteArray, vault: Identifier, words: RecoveryKeys): Keyring =
            openedByWords(bytes, vault, words) { sealed, inside, signingKey ->
                if (inside.body.signer == Identifier.RECOVERY) sealed.checkFromWords(signingKey) else sealed.checkFromDevice(inside.body)
            }

        /**
         * Where a device let in by [host] starts from: a keyring that [host] signed, where both have their place under the keys that they showed one
         * another. Nothing before it vouches for it. [Check.AUTHOR] when another one signed it, which is no fault: that of [host] came before.
         */
        fun openFromHost(bytes: ByteArray, vault: Identifier, host: PairingKeys, guest: PairingKeys, reader: KeyringReader): Keyring {
            val sealed = SealedKeyring(bytes)
            sealed.checkVault(vault)
            return opened(bytes, sealed, reader) { inside ->
                if (inside.body.signer != host.identifier) throw RefusedBytesException(Check.AUTHOR)
                val isAsShown = listOf(host, guest).all { shown -> inside.body.devices.any { it.isActive && it.hasKeysOf(shown) } }
                if (!isAsShown) throw RefusedBytesException(Check.CONTENT)
                sealed.checkFromDevice(inside.body)
                checkOldKeys(sealed, inside)
            }
        }

        /** Opens the keyring of these [words], of which [checkSigner] is given the public key that signs. */
        private fun openedByWords(
            bytes: ByteArray,
            vault: Identifier,
            words: RecoveryKeys,
            checkSigner: (SealedKeyring, OpenedKeyring, signingKey: ByteArray) -> Unit,
        ): Keyring {
            val sealed = SealedKeyring(bytes)
            sealed.checkVault(vault)
            return words.sealingPair().use { sealingPair ->
                words.signingPair().use { signingPair ->
                    opened(bytes, sealed, KeyringReader(Identifier.RECOVERY, sealingPair.privateKey)) { inside ->
                        val own = RecoveryPublicKeys(sealingPair.publicKey, signingPair.publicKey)
                        if (!inside.body.recovery.sameAs(own)) throw RefusedBytesException(Check.AUTHOR)
                        checkSigner(sealed, inside, own.signingKey)
                        if (sealed.version == 1L) sealed.checkFirst(inside.body)
                        checkOldKeys(sealed, inside)
                    }
                }
            }
        }

        /** Reads again the keyring this device had accepted and whose [hash] it kept. */
        fun reopen(bytes: ByteArray, hash: ByteArray, vault: Identifier, reader: KeyringReader): Keyring {
            if (!sha256(bytes).contentEquals(hash)) throw RefusedBytesException(Check.HASH)
            val sealed = SealedKeyring(bytes)
            sealed.checkVault(vault)
            return opened(bytes, sealed, reader) { }
        }

        /** Opens [sealed] and gives it to [check]: no keyring comes out, and no vault key stays, unless it says nothing. */
        private fun opened(bytes: ByteArray, sealed: SealedKeyring, reader: KeyringReader, check: (OpenedKeyring) -> Unit): Keyring {
            val inside = sealed.open(reader)
            try {
                check(inside)
            } catch (e: Throwable) {
                inside.vaultKey.close()
                throw e
            }
            return Keyring(bytes.copyOf(), sealed, inside)
        }

        /** Every old key opens. */
        private fun checkOldKeys(sealed: SealedKeyring, inside: OpenedKeyring) {
            var key = SecretBytes(inside.vaultKey.read { it.copyOf() })
            inside.body.oldKeys.forEachIndexed { index, wrapped -> key = key.use { oldKey(wrapped, it, sealed.vault, sealed.epoch - index) } }
            key.close()
        }

        private fun vaultKeyBefore(sealed: SealedKeyring, inside: OpenedKeyring): SecretBytes =
            oldKey(inside.body.oldKeys.first(), inside.vaultKey, sealed.vault, sealed.epoch)

        private fun oldKey(wrapped: ByteArray, key: SecretBytes, vault: Identifier, epoch: Long): SecretBytes = try {
            unwrapVaultKey(wrapped, key, vault, epoch)
        } catch (_: RefusedBytesException) {
            throw RefusedBytesException(Check.CONTENT)
        }
    }
}

/** What an envelope and the private part of a keyring give before anything vouches for them. */
internal class OpenedKeyring(val body: KeyringBody, val vaultKey: SecretBytes)

/** Whether [keyring] says by its first byte, which a storage of today takes in one value alone, that a later version of the app wrote it. */
internal fun isOfLaterFormat(keyring: ByteArray): Boolean = keyring.isNotEmpty() && (keyring[0].toInt() and 0xff) > SealedKeyring.KEYRING_VERSION

/** Whom [keyring] is sealed to as the storage reads it, who gives them its trust, be it one that no device takes. */
internal fun recipientsInClear(keyring: ByteArray): Set<Identifier> {
    if (keyring.size < SealedKeyring.ENVELOPES_AT) return emptySet()
    val starts = (0 until readU16(keyring, SealedKeyring.COUNT_AT)).map { SealedKeyring.ENVELOPES_AT + it * SealedKeyring.RECIPIENT_BYTES }
    return starts.filter { it + Identifier.SIZE <= keyring.size }.mapTo(LinkedHashSet()) { Identifier(keyring.copyOfRange(it, it + Identifier.SIZE)) }
}

/** What a keyring shows to the storage, well formed but not proved. */
internal class SealedKeyring(private val bytes: ByteArray) {
    private val envelopeCount: Int
    private val nonceAt: Int
    private val insideAt: Int
    private val signatureAt: Int
    val isSignedTwice: Boolean

    init {
        if (bytes.isEmpty()) refuse(Check.LENGTH)
        if (bytes[0] != KEYRING_VERSION) refuse(Check.VERSION)
        if (bytes.size < ENVELOPES_AT) refuse(Check.LENGTH)
        envelopeCount = readU16(bytes, COUNT_AT)
        nonceAt = ENVELOPES_AT + envelopeCount * RECIPIENT_BYTES
        insideAt = nonceAt + NONCE_BYTES + Int.SIZE_BYTES
        if (envelopeCount == 0 || bytes.size < insideAt) refuse(Check.LENGTH)
        val insideSize = readU32(bytes, insideAt - Int.SIZE_BYTES)
        val signaturesSize = bytes.size - insideAt - insideSize
        if (signaturesSize != SIGNATURE_BYTES.toLong() && signaturesSize != 2L * SIGNATURE_BYTES) refuse(Check.LENGTH)
        if (insideSize.toInt() - TAG_BYTES !in PaddingTiers.ENTRY) refuse(Check.LENGTH)
        signatureAt = insideAt + insideSize.toInt()
        isSignedTwice = signaturesSize != SIGNATURE_BYTES.toLong()
    }

    val vault = Identifier(bytes.copyOfRange(VAULT_AT, VERSION_AT))
    val version = readU32(bytes, VERSION_AT)
    val epoch = readU32(bytes, EPOCH_AT)
    val previousHash = bytes.copyOfRange(HASH_AT, COUNT_AT)
    val recipients = List(envelopeCount) { index ->
        val at = ENVELOPES_AT + index * RECIPIENT_BYTES
        Identifier(bytes.copyOfRange(at, at + Identifier.SIZE))
    }

    init {
        if (recipients.indices.any { envelope(it)[0] != KEYRING_VERSION }) refuse(Check.VERSION)
        val inOrder = recipients.map { it.toString() }.zipWithNext().all { (a, b) -> a < b }
        val isFirst = previousHash.all { it == 0.toByte() }
        if (!inOrder || version == 0L || epoch == 0L || isFirst != (version == 1L)) refuse(Check.CONTENT)
    }

    fun checkVault(expected: Identifier) {
        if (vault != expected) refuse(Check.VAULT)
    }

    fun open(reader: KeyringReader): OpenedKeyring {
        val index = recipients.indexOf(reader.identifier)
        if (index < 0) refuse(Check.RECIPIENTS)
        val vaultKey = openEnvelope(envelope(index), reader.privateKey, vaultKeyPurpose(vault, epoch, reader.identifier))
        try {
            val nonce = bytes.copyOfRange(nonceAt, nonceAt + NONCE_BYTES)
            val padded = aeadOpen(vaultKey, nonce, insideData(bytes.copyOf(COUNT_AT)), bytes.copyOfRange(insideAt, signatureAt))
            val body = KeyringBody.parse(unpad(padded, PaddingTiers.ENTRY), epoch)
            if (body.recipients.keys != recipients.toSet()) refuse(Check.RECIPIENTS)
            return OpenedKeyring(body, vaultKey)
        } catch (e: Throwable) {
            vaultKey.close()
            throw e
        }
    }

    /**
     * Signed by an active device of [previous], or by its words, under the key that [previous] gives for it. Only the words change the words:
     * the new ones then sign on top, to show that whoever holds them agrees and to give them a keyring to start from.
     */
    fun checkSignatures(body: KeyringBody, previous: Keyring) {
        val recovery = previous.body.recovery
        val byWords = body.signer == Identifier.RECOVERY
        val signer = (if (byWords) recovery.signingKey else previous.signingKeyOf(body.signer)) ?: refuse(Check.AUTHOR)
        val changesCode = !body.recovery.sameAs(recovery)
        if (changesCode && !byWords) refuse(Check.AUTHOR)
        if (isSignedTwice != changesCode || !isSignedBy(signer)) refuse(Check.SIGNATURE)
        if (changesCode && !isSignedAgainBy(body.recovery.signingKey)) refuse(Check.SIGNATURE)
    }

    /** Signed by the words of [signingKey]: alone, or on top of the earlier ones that they replaced. Nothing replaces any in version 1. */
    fun checkFromWords(signingKey: ByteArray) {
        val signed = if (isSignedTwice) version > 1 && isSignedAgainBy(signingKey) else isSignedBy(signingKey)
        if (!signed) refuse(Check.SIGNATURE)
    }

    /** Signed by the device that [body] names, under the key that [body] gives for it. The first keyring is never one of these. */
    fun checkFromDevice(body: KeyringBody) {
        val signer = body.devices.find { it.identifier == body.signer && it.isActive }
        if (signer == null || version == 1L) refuse(Check.AUTHOR)
        if (isSignedTwice || !isSignedBy(signer.signingKey)) refuse(Check.SIGNATURE)
    }

    /** The active device of [previous], or its words, that signed this, found without opening it; null when none of them did. */
    fun signerIn(previous: Keyring): Identifier? = when {
        isSignedByWordsOf(previous) -> Identifier.RECOVERY
        isSignedTwice -> null
        else -> previous.body.devices.find { it.isActive && isSignedBy(it.signingKey) }?.identifier
    }

    fun isSignedByWordsOf(keyring: Keyring): Boolean = isSignedBy(keyring.body.recovery.signingKey)

    fun checkFirst(body: KeyringBody) {
        if (epoch != 1L || body.devices.any { !it.isActive || it.addedBy != Identifier.RECOVERY }) refuse(Check.CONTENT)
    }

    private fun isSignedBy(key: ByteArray) =
        ed25519Verify(key, KEYRING_LABEL.encodeToByteArray() + bytes.copyOf(signatureAt), signature(signatureAt))

    private fun isSignedAgainBy(key: ByteArray): Boolean {
        val at = signatureAt + SIGNATURE_BYTES
        return ed25519Verify(key, NEW_CODE_LABEL.encodeToByteArray() + bytes.copyOf(at), signature(at))
    }

    private fun signature(at: Int) = bytes.copyOfRange(at, at + SIGNATURE_BYTES)

    private fun envelope(index: Int): ByteArray {
        val at = ENVELOPES_AT + index * RECIPIENT_BYTES + Identifier.SIZE
        return bytes.copyOfRange(at, at + ENVELOPE_BYTES)
    }

    companion object {
        const val KEYRING_VERSION: Byte = 1
        private const val VAULT_AT = 1
        private const val VERSION_AT = VAULT_AT + Identifier.SIZE
        private const val EPOCH_AT = VERSION_AT + Int.SIZE_BYTES
        private const val HASH_AT = EPOCH_AT + Int.SIZE_BYTES
        const val COUNT_AT = HASH_AT + 32
        const val ENVELOPES_AT = COUNT_AT + Short.SIZE_BYTES
        const val RECIPIENT_BYTES = Identifier.SIZE + ENVELOPE_BYTES

        private fun refuse(check: Check): Nothing = throw RefusedBytesException(check)
    }
}

/** What the private part is bound to: [head] is all that comes before the envelopes. */
internal fun insideData(head: ByteArray): ByteArray = INSIDE_LABEL.encodeToByteArray() + head

internal fun vaultKeyPurpose(vault: Identifier, epoch: Long, recipient: Identifier): EnvelopePurpose =
    if (recipient == Identifier.RECOVERY) EnvelopePurpose.vaultKeyToRecovery(vault, epoch) else EnvelopePurpose.vaultKeyToDevice(vault, epoch, recipient)

/** Refuses what no signer may do to [previous], the list of before. The writer obeys the same rules. */
internal fun KeyringBody.checkFollows(previous: KeyringBody, sameEpoch: Boolean) {
    val before = previous.devices.associateBy { it.identifier }
    val now = devices.associateBy { it.identifier }
    if (before.values.any { !it.isActive && now[it.identifier]?.isActive == true }) throw RefusedBytesException(Check.RETURNED)
    val allFollow = before.values.all { old -> now[old.identifier]?.let { it.hasKeysOf(old) && (old.isActive || it.seen == old.seen) } == true }
    val allAdded = devices.filter { it.identifier !in before }.all { it.isActive && it.addedBy == signer }
    val signerStays = signer == Identifier.RECOVERY || now[signer]?.isActive == true
    val byWords = signer == Identifier.RECOVERY
    val hasRoom = byWords || devices.size <= maxOf(MAX_DEVICES_BY_DEVICE, previous.devices.size)
    if (!allFollow || !allAdded || !signerStays || !hasRoom) throw RefusedBytesException(Check.CONTENT)
    // Each key stays in the keyring for good. A device that could draw them at will would fill it.
    val isEpochDue = if (sameEpoch) !needsNewKey(previous) else byWords || needsNewKey(previous)
    if (!isEpochDue) throw RefusedBytesException(Check.EPOCH)
}

/** Whoever loses its place must not read what comes next. */
internal fun KeyringBody.needsNewKey(previous: KeyringBody): Boolean =
    !recovery.sameAs(previous.recovery) || devices.count { !it.isActive } > previous.devices.count { !it.isActive }

private fun KeyringDevice.hasKeysOf(other: KeyringDevice) =
    sealingKey.contentEquals(other.sealingKey) && signingKey.contentEquals(other.signingKey) && addedBy == other.addedBy

private fun KeyringDevice.hasKeysOf(shown: PairingKeys) =
    identifier == shown.identifier && sealingKey.contentEquals(shown.sealingKey) && signingKey.contentEquals(shown.signingKey)

/** Two secrets are compared by their hash: the time it takes tells nothing of either. */
private fun SecretBytes.sameAs(other: SecretBytes): Boolean = read { sha256(it) }.contentEquals(other.read { sha256(it) })
