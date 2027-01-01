package io.github.zimbrel.qorvel.core.crypto

/**
 * The recovery code of a vault: 32 random bytes written as 24 English words of BIP-39. The words carry the bytes themselves; the seed
 * that wallets derive from them is not used.
 *
 * The words are the secret: they are shown once, never stored nor logged. As texts, they cannot be wiped.
 */
internal class RecoveryCode private constructor(val words: List<String>) {

    override fun toString(): String = "RecoveryCode(hidden)"

    /** What [read] found. A refusal names a place or a number, never what was typed. */
    sealed interface Reading {
        /** The caller closes [entropy]. */
        class Valid(val entropy: SecretBytes) : Reading {
            override fun toString(): String = "Valid(hidden)"
        }

        data class WrongWordCount(val count: Int) : Reading

        /** [position] of the first word outside the list, from 1. */
        data class UnknownWord(val position: Int) : Reading

        /** Every word exists, but not together: one was taken for another, or two are swapped. */
        data object WrongChecksum : Reading
    }

    companion object {
        const val WORD_COUNT = 24
        private const val ENTROPY_BYTES = 32
        private const val BITS_PER_WORD = 11

        private val values: Map<String, Int> by lazy { BIP39_ENGLISH_WORDS.withIndex().associate { (value, word) -> word to value } }
        private val whiteSpace = Regex("[\\s\\u0085\\p{Z}]+")

        /** The words of [entropy], which stays the caller's to close. */
        fun of(entropy: SecretBytes): RecoveryCode {
            require(entropy.size == ENTROPY_BYTES) { "a recovery code holds $ENTROPY_BYTES bytes, not ${entropy.size}" }
            // The checksum of 256 bits is the first byte of their hash: 264 bits, 24 words of 11.
            val bits = entropy.read { it + checksum(it) }
            val words = List(WORD_COUNT) { word ->
                val value = (0 until BITS_PER_WORD).fold(0) { value, bit -> value shl 1 or bits.bit(word * BITS_PER_WORD + bit) }
                BIP39_ENGLISH_WORDS[value]
            }
            bits.fill(0)
            return RecoveryCode(words)
        }

        /** Reads a code as typed, in capitals or not, with any white space around the words. */
        fun read(typed: String): Reading {
            val words = typed.split(whiteSpace).filter { it.isNotEmpty() }
            if (words.size != WORD_COUNT) return Reading.WrongWordCount(words.size)
            val bits = ByteArray(ENTROPY_BYTES + 1)
            words.forEachIndexed { word, text ->
                val value = values[text.lowercase()]
                if (value == null) {
                    bits.fill(0)
                    return Reading.UnknownWord(word + 1)
                }
                repeat(BITS_PER_WORD) { bit ->
                    if (value shr (BITS_PER_WORD - 1 - bit) and 1 == 1) bits.setBit(word * BITS_PER_WORD + bit)
                }
            }
            val entropy = bits.copyOf(ENTROPY_BYTES)
            val matches = checksum(entropy) == bits.last()
            bits.fill(0)
            if (matches) return Reading.Valid(SecretBytes(entropy))
            entropy.fill(0)
            return Reading.WrongChecksum
        }

        /** The words that start with [typed], in alphabetical order; four letters leave one. None as long as nothing is typed. */
        fun complete(typed: String): List<String> {
            val start = typed.trim().lowercase()
            return if (start.isEmpty()) emptyList() else BIP39_ENGLISH_WORDS.filter { it.startsWith(start) }
        }

        /** Whether [text], in lower case, is one of the list. */
        fun isWord(text: String): Boolean = text in values

        private fun checksum(entropy: ByteArray): Byte = sha256(entropy).first()

        private fun ByteArray.bit(index: Int): Int = this[index / 8].toInt() shr (7 - index % 8) and 1

        private fun ByteArray.setBit(index: Int) {
            this[index / 8] = (this[index / 8].toInt() or (1 shl (7 - index % 8))).toByte()
        }
    }
}
