package io.github.zimbrel.qorvel.core.crypto

/**
 * What the host shows and the user types on a device without a camera: 10 characters, 50 random bits, none that is taken for another. It names
 * the mailbox. Whoever guesses it can spoil the attempt, not pass for a device: that is for the commitment and the confirmation code.
 */
internal class ShortCode private constructor(private val characters: String) {
    /** In two groups of five. */
    val shown: String get() = characters.chunked(GROUP).joinToString(" ")

    fun mailbox(): Identifier = SecretBytes(characters.encodeToByteArray()).use { code ->
        hkdfSha256(code, pairingLabel("box"), Identifier.SIZE).use { id -> id.read { Identifier(it) } }
    }

    override fun toString(): String = "ShortCode(hidden)"

    companion object {
        private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        private const val LENGTH = 10
        private const val GROUP = 5
        private val leftOut = Regex("[-\\s\\u0085\\p{Z}]")

        fun draw(random: (Int) -> ByteArray = ::randomBytes): ShortCode =
            // 32 characters: the last five bits of a byte are one of them, each as likely as another.
            ShortCode(random(LENGTH).joinToString("") { ALPHABET[it.toInt() and ALPHABET.length - 1].toString() })

        /** The code [typed], in capitals or not, with any white space or hyphen. Null when it is none. */
        fun read(typed: String): ShortCode? {
            // Letters of ASCII alone: elsewhere, some small letters have one of these as their capital.
            val characters = typed.replace(leftOut, "").map { if (it in 'a'..'z') it - ('a' - 'A') else it }
            return if (characters.size == LENGTH && characters.all { it in ALPHABET }) ShortCode(characters.joinToString("")) else null
        }
    }
}
