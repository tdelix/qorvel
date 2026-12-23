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
 * Empty secrets are ignored.
 */
class SecretRedactor(private val secrets: () -> Collection<String>) {

    fun redact(message: String): String {
        val ranges = secrets().filter { it.isNotEmpty() }.flatMap { message.occurrencesOf(it) }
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

    companion object {
        /** Replaces every masked run of text. */
        const val TOKEN = "***"

        /** Below this length, a secret is masked only where no letter or digit touches it. */
        const val MIN_ANYWHERE_LENGTH = 3
    }
}
