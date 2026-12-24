package io.github.zimbrel.qorvel.core.crypto

/**
 * The keyrings written after one that two devices have in common, by whoever did not know of the others: what tells which of two branches stays.
 *
 * @property author the signer of the first of them.
 * @property isByWords whether the 24 words signed any of them.
 * @property hasOtherWords whether the 24 words were changed there.
 * @property revoked those that had their place in the common one and lost it there.
 * @property last the one in force there, which the caller closes; null when the reader has no place in it.
 */
internal class KeyringBranch(
    val author: Identifier,
    val isByWords: Boolean,
    val hasOtherWords: Boolean,
    val revoked: Set<Identifier>,
    val firstHash: ByteArray,
    val last: Keyring?,
) : AutoCloseable {
    override fun close() {
        last?.close()
    }

    companion object {
        /**
         * The branch [chain], each one after the other, on top of [common]. Null when one of them does not follow or was signed by nobody who could. From the
         * first one in which [reader] has no place on, only who signed can be told, and who is left; of those after it, only what the words signed counts.
         */
        fun read(common: Keyring, chain: List<ByteArray>, reader: KeyringReader): KeyringBranch? {
            if (chain.isEmpty()) return null
            val active = common.body.devices.filter { it.isActive }.mapTo(HashSet()) { it.identifier }
            val signers = mutableListOf<Identifier?>()
            val revoked = HashSet<Identifier>()
            var hasOtherWords = false
            var held = common
            var hash = common.hash
            var version = common.version
            var isOut = false
            fun leave(next: Keyring) {
                if (held !== common) held.close()
                held = next
            }
            try {
                for (bytes in chain) {
                    val sealed = SealedKeyring(bytes)
                    val opened = if (isOut) null else held.openUnlessOut(bytes, reader)
                    if (opened == null) {
                        if (sealed.vault != common.vault || sealed.version != version + 1 || !sealed.previousHash.contentEquals(hash)) throw RefusedBytesException(RefusedBytesException.Check.CHAIN)
                        val signer = if (isOut) Identifier.RECOVERY.takeIf { sealed.isSignedByWordsOf(common) } else sealed.signerIn(held) ?: throw RefusedBytesException(RefusedBytesException.Check.SIGNATURE)
                        signers += signer
                        // Whoever can write to the storage could have made one that nobody known here signed.
                        if (signer != null) {
                            hasOtherWords = hasOtherWords || sealed.isSignedTwice
                            revoked += active - sealed.recipients.toSet()
                        }
                        isOut = true
                    } else {
                        leave(opened)
                        signers += opened.body.signer
                        hasOtherWords = hasOtherWords || !opened.body.recovery.sameAs(common.body.recovery)
                        opened.body.devices.filter { !it.isActive && it.identifier in active }.mapTo(revoked) { it.identifier }
                    }
                    hash = sha256(bytes)
                    version++
                }
            } catch (_: RefusedBytesException) {
                leave(common)
                return null
            }
            if (isOut) leave(common)
            return KeyringBranch(signers.first()!!, Identifier.RECOVERY in signers, hasOtherWords, revoked, sha256(chain.first()), held.takeIf { it !== common })
        }

        /** Null when all of it holds but that [reader] has no place in it. One that has an envelope there, sealed to others than those listed, is refused. */
        private fun Keyring.openUnlessOut(bytes: ByteArray, reader: KeyringReader): Keyring? = try {
            openNext(bytes, reader) ?: throw RefusedBytesException(RefusedBytesException.Check.FORK)
        } catch (e: RefusedBytesException) {
            if (e.check != RefusedBytesException.Check.RECIPIENTS || reader.identifier in SealedKeyring(bytes).recipients) throw e
            null
        }
    }
}

/** Which of two branches stays, by the rules of the format (§ 10). */
internal enum class ForkEnd {
    OURS,
    THEIRS,

    /** Nothing but the 24 words can tell: whoever stole a device, or the words of before, signs as well as the user. */
    WORDS_NEEDED,
}

internal fun endOfFork(ours: KeyringBranch, theirs: KeyringBranch): ForkEnd {
    if (ours.hasOtherWords || theirs.hasOtherWords) return ForkEnd.WORDS_NEEDED
    if (ours.isByWords != theirs.isByWords) return if (ours.isByWords) ForkEnd.OURS else ForkEnd.THEIRS
    if (!ours.isByWords) {
        val isOursOut = ours.author in theirs.revoked
        val isTheirsOut = theirs.author in ours.revoked
        if (isOursOut && isTheirsOut) return ForkEnd.WORDS_NEEDED
        if (isOursOut || isTheirsOut) return if (isOursOut) ForkEnd.THEIRS else ForkEnd.OURS
    }
    // In lowercase hexadecimal, the order of the bytes.
    return if (theirs.firstHash.toHexString() < ours.firstHash.toHexString()) ForkEnd.THEIRS else ForkEnd.OURS
}
