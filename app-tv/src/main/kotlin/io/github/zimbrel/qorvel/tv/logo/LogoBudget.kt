package io.github.zimbrel.qorvel.tv.logo

import io.github.zimbrel.qorvel.core.device.RenderLevel

/**
 * What the logos, or the posters, may take at a render level.
 *
 * @property decodePx the side of the square a logo is decoded to fit in, at most.
 * @property memoryBytes of the decoded logos kept in memory.
 * @property diskBytes of the files kept as received.
 * @property downloads at once. OkHttp runs 5 requests at a time to one host, which may be the provider's: never all of
 *   them, the channel played and the imports need theirs.
 * @property inHalf a picture that hides all that is behind it takes half the memory, with fewer colours.
 */
data class LogoBudget(val decodePx: Int, val memoryBytes: Long, val diskBytes: Long, val downloads: Int, val inHalf: Boolean = false) {

    companion object {
        private const val MIB = 1024L * 1024

        fun of(level: RenderLevel): LogoBudget = when (level) {
            RenderLevel.LIGHT -> LogoBudget(decodePx = 64, memoryBytes = 2 * MIB, diskBytes = 16 * MIB, downloads = 2)
            RenderLevel.STANDARD -> LogoBudget(decodePx = 128, memoryBytes = 8 * MIB, diskBytes = 48 * MIB, downloads = 3)
            RenderLevel.RICH -> LogoBudget(decodePx = 256, memoryBytes = 32 * MIB, diskBytes = 128 * MIB, downloads = 3)
        }
    }
}
