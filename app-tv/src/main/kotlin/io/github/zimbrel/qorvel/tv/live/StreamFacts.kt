package io.github.zimbrel.qorvel.tv.live

import io.github.zimbrel.qorvel.tv.player.VideoSize

/** The definition of a picture, under the names providers and TVs give it, the same in every language. */
enum class Definition(val label: String, private val minLines: Int) {
    UHD("4K", minLines = 2000),
    FHD("FHD", minLines = 1000),
    HD("HD", minLines = 700),
    SD("SD", minLines = 0),
    ;

    companion object {
        /** By its lines, those a wide film does without counted in: 1920 × 800 is FHD. */
        fun of(size: VideoSize): Definition {
            val lines = maxOf(size.height, size.width * 9 / 16)
            return entries.first { lines >= it.minLines }
        }
    }
}
