package io.github.zimbrel.qorvel.core.crypto

/** Sealed bytes a reader does not take, or data a writer cannot seal. Its text names the check alone: no key, no decrypted value. */
internal class RefusedBytesException(val check: Check) : Exception("refused: $check") {

    enum class Check {
        /** The first byte names a format this code does not know. */
        VERSION,

        /** Shorter, longer or cut elsewhere than the format allows. */
        LENGTH,

        /** An X25519 key of low order: the shared secret would be zero, known to everyone. */
        PUBLIC_KEY,

        /** Changed, sealed under another key, or moved from where it was sealed for. */
        DECRYPTION,

        /** Padded in another way than the one there is for its length. */
        PADDING,

        /** More than the largest tier of padding holds. */
        TOO_LARGE,

        /** Decrypted, but not what should be inside. */
        CONTENT,

        /** Written by a device that the keyring does not know, or that has no right to write it. */
        AUTHOR,

        /** Not signed by its author, or signed for another place. */
        SIGNATURE,

        /** Other bytes than those the signed reference names, though they decrypt. */
        HASH,

        /** A keyring of another vault. */
        VAULT,

        /** A keyring older than the one held: the storage, or whoever writes to it, goes back in time. */
        ROLLBACK,

        /** Another keyring of the version held: two branches, of which only their signers or the user can tell the right one. */
        FORK,

        /** A keyring of a later version: those in between have to be read first. */
        GAP,

        /** A keyring that does not follow the one held. */
        CHAIN,

        /** A keyring whose epoch goes back, jumps, or stays when it had to rise. */
        EPOCH,

        /** A keyring that is not sealed to this reader, who may have been revoked, or sealed to others than those it lists. */
        RECIPIENTS,

        /** A keyring in which a revoked device is active again. */
        RETURNED,

        /** A new device that is not the one whose hash came first. */
        COMMITMENT,

        /** The QR code of a device that is in a vault already, where that of a new one is read. */
        CASE,

        /** The QR code of a new device that says where it listens, but not as one does. */
        PORT,

        /** The address in it is not one of a network at home. */
        ADDRESS,

        /** A new device that has not the key of the QR code that was read. */
        SHOWN_KEY,

        /** A new device with the identifier or a key of one that the keyring already has. */
        KNOWN,
    }
}
