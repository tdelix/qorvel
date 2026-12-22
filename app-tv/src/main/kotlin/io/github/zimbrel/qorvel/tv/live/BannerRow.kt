package io.github.zimbrel.qorvel.tv.live

/** What the remote acts on in the banner opened in full; [DETAILS] only where the summary is cut short, and opens the sheet of the programme. The other signs of the stream, the replay among them, only say what they say. */
enum class BannerItem { QUALITIES, SOUND, SUBTITLES, DETAILS }

/** Whether it is drawn over the line of the qualities. */
private val BannerItem.isAbove: Boolean get() = this == BannerItem.SOUND || this == BannerItem.SUBTITLES

/** The [items] that act, from the start of the banner to its end, the remote on [focused]: the last one [chosen] while it is there, else the first. */
data class BannerRow<T : Any>(val items: List<T>, private val chosen: T? = null) {
    val focused: T? get() = chosen?.takeIf { it in items } ?: items.firstOrNull()

    /** The remote on the next item, or on the one before; at either end, it stays there. */
    fun step(forward: Boolean): BannerRow<T> {
        val at = items.indexOf(focused) + if (forward) 1 else -1
        return copy(chosen = items.getOrNull(at) ?: focused)
    }
}

/** The remote on what is drawn above the item it is on, or under it, the first of them; it stays where there is nothing that way. */
fun BannerRow<BannerItem>.climb(up: Boolean): BannerRow<BannerItem> {
    val from = focused ?: return this
    return copy(chosen = items.firstOrNull { from.isAbove != up && it.isAbove == up } ?: from)
}
