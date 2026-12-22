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

        /** Written by a device that the keyring does not know. */
        AUTHOR,

        /** Not signed by its author, or signed for another place. */
        SIGNATURE,

        /** Other bytes than those the signed reference names, though they decrypt. */
        HASH,
    }
}
