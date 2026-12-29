package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.StreamRef

/**
 * How much text one cached row may hold, in characters. Android reads rows through a window of 2 MB: a
 * larger one cannot be read at all, and makes its whole group unreadable. The bounds are
 * far above any real list, and far under that window together.
 */
object ChannelLimits {
    /** A stream address, a `catchup-source` template, a logo address or a guide address. */
    const val MAX_ADDRESS_LENGTH = 8 * 1024

    /** The names and values of a channel's HTTP headers together. */
    const val MAX_HEADERS_LENGTH = 16 * 1024

    /** The key, name, group, guide identifier, country and language of a channel together. */
    const val MAX_OTHER_LENGTH = 16 * 1024

    /** A group name, cut past it. */
    const val MAX_GROUP_NAME_LENGTH = 1_000
}

/** This channel as it can be stored, without a logo past the bound; null when it holds too much text. */
fun ReadChannel.storable(): ReadChannel? {
    val addresses = listOfNotNull((stream as? StreamRef.Address)?.url, catchup?.source)
    val others = listOfNotNull(key, name, groupKey, tvgId, tvgCountry, tvgLanguage, (stream as? StreamRef.ProviderId)?.id)
    return when {
        addresses.any { it.length > ChannelLimits.MAX_ADDRESS_LENGTH } -> null
        headers.entries.sumOf { it.key.length + it.value.length } > ChannelLimits.MAX_HEADERS_LENGTH -> null
        others.sumOf { it.length } > ChannelLimits.MAX_OTHER_LENGTH -> null
        (logoUrl?.length ?: 0) > ChannelLimits.MAX_ADDRESS_LENGTH -> copy(logoUrl = null)
        else -> this
    }
}

/** This group as it can be stored, its name cut to the bound; null when no storable channel can name its key. */
fun ReadCategory.storable(): ReadCategory? =
    takeIf { key.length <= ChannelLimits.MAX_OTHER_LENGTH }?.copy(name = name.take(ChannelLimits.MAX_GROUP_NAME_LENGTH))
