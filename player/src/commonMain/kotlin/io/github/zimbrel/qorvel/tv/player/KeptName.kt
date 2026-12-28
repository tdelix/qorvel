package io.github.zimbrel.qorvel.tv.player

/**
 * Which film the opening kept of it belongs to: the title [title] of the source [source], or, for one in several parts, its [part]. Never the
 * address, which may carry the account.
 */
class KeptName(val source: String, val title: String, val part: String? = null) {
    override fun equals(other: Any?): Boolean = other is KeptName && source == other.source && title == other.title && part == other.part

    override fun hashCode(): Int = listOf(source, title, part).hashCode()

    override fun toString(): String = "KeptName"
}
