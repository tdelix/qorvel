package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.classify.ThemeDictionary

/**
 * The positions of what the user never moved: keys of [FractionalIndex], in the default order, so that one write puts an item
 * between two of them. They are always the same for the same delivery, whatever is hidden and in every profile. An import that moves a
 * channel in its provider's list moves its default position as well, hence what was put beside it may then be a little further.
 *
 * Each is made of parts of a fixed width, which compare one after the other, then of [END].
 */
internal object DefaultPosition {
    private const val DIGITS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"

    /** Never a zero, which no key ends with; the middle digit leaves as much room on both sides. */
    private const val END = "V"

    private const val TIME_WIDTH = 8
    private const val ORDER_WIDTH = 4
    private const val RANK_WIDTH = 3

    private const val FIRST = "1"
    private const val SECOND = "2"
    private const val LAST = "3"

    /** Where a channel comes in what the providers deliver: by the time its source was added, then by its rank there. */
    fun delivery(sourceCreatedAt: Long, order: Long): String = digits(sourceCreatedAt, TIME_WIDTH) + digits(order, ORDER_WIDTH)

    fun channel(delivery: String): String = delivery + END

    /** One added by the user, to the favourites or to a personal group: the last one added at the end. */
    fun added(at: Hlc?, delivery: String): String =
        digits(at?.physicalMillis ?: 0L, TIME_WIDTH) + digits(at?.counter?.toLong() ?: 0L, ORDER_WIDTH) + delivery + END

    /** After every [added] of the last addition, made [at] that time. */
    fun lastAdded(at: Hlc?): String = added(at, DIGITS.last().toString().repeat(TIME_WIDTH + ORDER_WIDTH))

    /** [order] is the rank of the group in its source, null when the source did not deliver it: after those it did, by its [first] channel. */
    fun providerGroup(sourceCreatedAt: Long, order: Long?, first: Long, isNone: Boolean): String {
        val (kind, rank) = when {
            isNone -> LAST to 0L
            order == null -> SECOND to first
            else -> FIRST to order
        }
        return digits(sourceCreatedAt, TIME_WIDTH) + kind + digits(rank, ORDER_WIDTH) + END
    }

    /** A category of movies or of series, [order] being its rank in its source: only those of one source are ever listed together. */
    fun category(order: Int): String = digits(order.toLong(), ORDER_WIDTH) + END

    /**
     * The part of a country or of a theme, [delivery] being that of its first channel: the [preferred] ones come first, by
     * rank, and the channels where nothing was found last.
     */
    fun detected(isKnown: Boolean, delivery: String, preferred: Int? = null): String = when {
        preferred != null -> FIRST + digits(preferred.toLong(), RANK_WIDTH)
        isKnown -> SECOND + delivery
        else -> LAST
    }

    /**
     * The part of a theme, [delivery] being that of its first channel: after the genres, those of [AFTER_GENRES] in their order, then
     * the radios, and the channels of no theme ([OTHER]) last.
     */
    fun theme(theme: String, delivery: String): String = when (theme) {
        OTHER -> LAST
        RADIO -> RADIOS
        else -> AFTER_GENRES.indexOf(theme).let { if (it < 0) SECOND + delivery else PAST_DELIVERIES + AFTER_END[it] }
    }

    /** Where the channels whose theme was not found are, with those their hints put there. */
    const val OTHER = "other"
    const val RADIO = "radio"

    /** The regional channels, the videos on demand, then the platforms. */
    private val AFTER_GENRES = listOf(ThemeDictionary.REGIONAL, ThemeDictionary.VOD_ENTERTAINMENT, ThemeDictionary.VOD_KIDS) + ThemeDictionary.PLATFORMS

    /** The last delivery; what follows it with a digit after [END] comes after every channel. */
    private val PAST_DELIVERIES = SECOND + DIGITS.last().toString().repeat(TIME_WIDTH + ORDER_WIDTH)
    private val AFTER_END = DIGITS.substringAfter(END)
    private val RADIOS = PAST_DELIVERIES + DIGITS.last()

    fun group(vararg parts: String): String = parts.joinToString("") + END

    private fun digits(value: Long, width: Int): String {
        val text = CharArray(width)
        var rest = value.coerceAtLeast(0L)
        for (index in width - 1 downTo 0) {
            text[index] = DIGITS[(rest % DIGITS.length).toInt()]
            rest /= DIGITS.length
        }
        // Too large for its width: as the largest one, rather than a small one.
        return if (rest > 0L) "${DIGITS.last()}".repeat(width) else text.concatToString()
    }
}
