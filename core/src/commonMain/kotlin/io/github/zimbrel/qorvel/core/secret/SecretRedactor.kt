package io.github.zimbrel.qorvel.core.secret

/**
 * Masks the vault's values in a log message by equality, never by the shape of an address:
 * a `/live/<user>/<pass>/` path is masked only when its segments are values of the vault.
 *
 * - Matching ignores case: a MAC address or a host is often logged in another case.
 * - A secret of at least [MIN_ANYWHERE_LENGTH] characters is masked wherever it occurs.
 * - A shorter one is masked only where no letter or digit touches it on either side, so that a
 *   one-letter password does not erase every "a" of the text.
 * - Every occurrence is found in the original message, then overlapping or touching ones are
 *   merged into a single [TOKEN]: a full M3U address that contains a username becomes one token,
 *   and two overlapping secrets leave no clear remainder.
 *
 * - A secret is also found where the message spells it percent-encoded, as a web address does (`p@ss` as `p%40ss`), whatever the case
 *   of the hex digits and whichever of its characters are encoded: the message is read decoded too, and what matches there masks
 *   the encoded run it comes from. A space may also be written `+`.
 *
 * Empty secrets are ignored.
 */
class SecretRedactor(private val secrets: () -> Collection<String>) {

    fun redact(message: String): String {
        val known = secrets().filter { it.isNotEmpty() }
        if (known.isEmpty()) return message
        val decoded = if (message.indexOf('%') >= 0) Decoded.of(message) else null
        val ranges = known.flatMap { secret ->
            message.occurrencesOf(secret) + decoded?.let { it.occurrencesOf(secret) }.orEmpty()
        }
        if (ranges.isEmpty()) return message
        val out = StringBuilder(message.length)
        var copied = 0
        var maskEnd = -1
        for (range in ranges.sortedBy { it.first }) {
            if (range.first > maskEnd) {
                if (maskEnd >= 0) copied = maskEnd
                out.append(message, copied, range.first).append(TOKEN)
            }
            maskEnd = maxOf(maskEnd, range.last + 1)
        }
        return out.append(message, maskEnd, message.length).toString()
    }

    private fun Decoded.occurrencesOf(secret: String): List<IntRange> {
        val needles = if (' ' in secret) listOf(secret, secret.replace(' ', '+')) else listOf(secret)
        return needles.flatMap { text.occurrencesOf(it) }
            // What is seen in the original is the whole run each decoded character comes from.
            .map { from[it.first] until to[it.last] }
    }

    private fun String.occurrencesOf(secret: String): List<IntRange> {
        val anywhere = secret.length >= MIN_ANYWHERE_LENGTH
        val found = mutableListOf<IntRange>()
        var hit = indexOf(secret, ignoreCase = true)
        while (hit >= 0) {
            val end = hit + secret.length
            if (anywhere || (isBoundary(hit - 1) && isBoundary(end))) found += hit until end
            hit = indexOf(secret, hit + 1, ignoreCase = true)
        }
        return found
    }

    private fun String.isBoundary(index: Int): Boolean = index !in indices || !this[index].isLetterOrDigit()

    /** A message with its `%XX` runs decoded; [from] and [to] give, for each character of [text], the span it takes in the original. */
    private class Decoded(val text: String, val from: IntArray, val to: IntArray) {
        companion object {
            fun of(message: String): Decoded {
                val text = StringBuilder(message.length)
                val from = ArrayList<Int>(message.length)
                val to = ArrayList<Int>(message.length)
                var i = 0
                while (i < message.length) {
                    if (message.isEscapeAt(i)) {
                        val start = i
                        val bytes = ArrayList<Byte>()
                        while (message.isEscapeAt(i)) {
                            bytes += message.substring(i + 1, i + 3).toInt(16).toByte()
                            i += 3
                        }
                        val decoded = bytes.toByteArray().decodeToString()
                        text.append(decoded)
                        repeat(decoded.length) {
                            from += start
                            to += i
                        }
                    } else {
                        text.append(message[i])
                        from += i
                        to += i + 1
                        i++
                    }
                }
                return Decoded(text.toString(), from.toIntArray(), to.toIntArray())
            }

            private fun String.isEscapeAt(i: Int): Boolean =
                i + 2 < length && this[i] == '%' && this[i + 1].isHex() && this[i + 2].isHex()

            private fun Char.isHex(): Boolean = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'
        }
    }

    companion object {
        /** Replaces every masked run of text. */
        const val TOKEN = "***"

        /** Below this length, a secret is masked only where no letter or digit touches it. */
        const val MIN_ANYWHERE_LENGTH = 3
    }
}
