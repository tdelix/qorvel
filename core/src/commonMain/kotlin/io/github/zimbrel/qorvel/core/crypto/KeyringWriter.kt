package io.github.zimbrel.qorvel.core.crypto

import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException.Check

/** Who signs a keyring: a device, or the 24 words under [Identifier.RECOVERY]. [privateKey] stays the caller's to close. */
internal class KeyringSigner(val identifier: Identifier, val privateKey: SecretBytes)

/** The first keyring of [vault], with a new vault key, signed by [words], which add [devices]. [random] is known only in a test. */
internal fun firstKeyring(
    vault: Identifier,
    words: RecoveryKeys,
    devices: List<KeyringDevice>,
    random: (Int) -> ByteArray = ::randomBytes,
): ByteArray {
    val body = KeyringBody(Identifier.RECOVERY, devices, words.publicKeys(), oldKeys = emptyList())
    require(body.isSound() && devices.all { it.isActive && it.addedBy == Identifier.RECOVERY }) { "no vault starts with these devices" }
    return SecretBytes(random(KEY_BYTES)).use { vaultKey ->
        words.signingPair().use { sealKeyring(KeyringHead(vault, 1, 1, ByteArray(32)), body, vaultKey, it.privateKey, null, random) }
    }
}

/**
 * The keyring after this one, in which [devices] replace those of before. A new vault key is drawn when a device is revoked, when
 * [newWords] replace the 24 words, which only the words of before can sign, and when [isKeyDoubtful], for the words alone: whoever made this keyring may
 * have chosen its key. Refused as a reader would refuse it.
 */
internal fun Keyring.next(
    signer: KeyringSigner,
    devices: List<KeyringDevice> = body.devices,
    newWords: RecoveryKeys? = null,
    random: (Int) -> ByteArray = ::randomBytes,
    isKeyDoubtful: Boolean = false,
): ByteArray {
    val byWords = signer.identifier == Identifier.RECOVERY
    val signingKey = if (byWords) body.recovery.signingKey else signingKeyOf(signer.identifier).takeIf { newWords == null }
    if (!ed25519PublicKey(signer.privateKey).contentEquals(signingKey)) throw RefusedBytesException(Check.AUTHOR)

    val recovery = newWords?.publicKeys() ?: body.recovery
    require(newWords == null || !recovery.sameAs(body.recovery)) { "these words are in force already" }
    val draft = KeyringBody(signer.identifier, devices, recovery, body.oldKeys, body.later)
    if (!draft.isSound()) throw RefusedBytesException(Check.CONTENT)
    val isNewEpoch = isKeyDoubtful || draft.needsNewKey(body)
    draft.checkFollows(body, sameEpoch = !isNewEpoch)
    val head = KeyringHead(vault, version + 1, if (isNewEpoch) epoch + 1 else epoch, hash)
    val key = if (isNewEpoch) SecretBytes(random(KEY_BYTES)) else SecretBytes(vaultKey.read { it.copyOf() })
    return key.use {
        val last = if (isNewEpoch) listOf(wrapVaultKey(vaultKey, key, vault, head.epoch, random(NONCE_BYTES))) else emptyList()
        val written = KeyringBody(draft.signer, devices, recovery, last + body.oldKeys, body.later)
        val second = newWords?.signingPair()
        try {
            sealKeyring(head, written, key, signer.privateKey, second?.privateKey, random)
        } finally {
            second?.close()
        }
    }
}

internal fun RecoveryKeys.publicKeys(): RecoveryPublicKeys =
    sealingPair().use { sealing -> signingPair().use { RecoveryPublicKeys(sealing.publicKey, it.publicKey) } }

private class KeyringHead(val vault: Identifier, val version: Long, val epoch: Long, previousHash: ByteArray) {
    val bytes: ByteArray = byteArrayOf(SealedKeyring.KEYRING_VERSION) + vault.toByteArray() + u32(version) + u32(epoch) + previousHash
}

private fun sealKeyring(
    head: KeyringHead,
    body: KeyringBody,
    vaultKey: SecretBytes,
    signingKey: SecretBytes,
    secondKey: SecretBytes?,
    random: (Int) -> ByteArray,
): ByteArray {
    val recipients = body.recipients.entries.sortedBy { it.key.toString() }
    val envelopes = recipients.map { (recipient, publicKey) ->
        val ephemeralKey = random(KEY_BYTES)
        val nonce = random(NONCE_BYTES)
        recipient.toByteArray() + SecretBytes(ephemeralKey).use {
            sealEnvelope(vaultKey, publicKey, vaultKeyPurpose(head.vault, head.epoch, recipient), it, nonce)
        }
    }
    val nonce = random(NONCE_BYTES)
    val inside = aeadSeal(vaultKey, nonce, insideData(head.bytes), pad(body.toBytes(head.epoch), PaddingTiers.ENTRY))
    val unsigned = envelopes.fold(head.bytes + u16(recipients.size)) { all, envelope -> all + envelope } + nonce + u32(inside.size.toLong()) + inside
    val signed = unsigned + ed25519Sign(signingKey, KEYRING_LABEL.encodeToByteArray() + unsigned)
    return if (secondKey == null) signed else signed + ed25519Sign(secondKey, NEW_CODE_LABEL.encodeToByteArray() + signed)
}
