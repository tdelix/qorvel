package io.github.zimbrel.qorvel.core.sources

import kotlin.time.Instant

/** A programme as a provider tells it for one channel, outside any guide. The texts are on one line. */
data class ShortProgramme(val start: Instant, val stop: Instant, val title: String?, val summary: String?) {

    internal companion object {
        /** Programmes asked of a provider at a time: the current one, and a few hours after it. */
        const val ASKED = 4

        private const val MAX_TEXT_LENGTH = 1_000
        private val BLANKS = Regex("\\s+")

        /** From its times in seconds; null without both, or when it ends before it starts. */
        fun of(start: Long?, stop: Long?, title: String?, summary: String?): ShortProgramme? {
            if (start == null || stop == null || stop <= start) return null
            return ShortProgramme(Instant.fromEpochSeconds(start), Instant.fromEpochSeconds(stop), title.onOneLine(), summary.onOneLine())
        }

        private fun String?.onOneLine(): String? = this?.replace(BLANKS, " ")?.trim()?.take(MAX_TEXT_LENGTH)?.takeIf { it.isNotEmpty() }
    }
}
