package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.StreamRef

/**
 * All that a provider gives of this channel but its rank, as one text: another channel, or another value, gives another text. It
 * holds credentials: only its digest is stored.
 *
 * Whatever a new version of the app stores besides is to be added here: the channels already stored are then written again.
 */
internal fun ReadChannel.toComparableText(): String = buildString {
    // Each with its length: what ends one value cannot begin the next.
    fun add(value: Any?) {
        val text = value?.toString()
        if (text == null) append('-') else append(text.length).append(':').append(text)
    }
    listOf(key, name, number, groupKey, logoUrl, tvgId, tvgCountry, tvgLanguage, adult).forEach(::add)
    add(catchup != null)
    listOf(catchup?.mode?.name, catchup?.days, catchup?.source).forEach(::add)
    add(headers.size)
    headers.entries.sortedBy { it.key }.forEach { (name, value) ->
        add(name)
        add(value)
    }
    when (val stream = stream) {
        is StreamRef.Address -> listOf("address", stream.url)
        is StreamRef.ProviderId -> listOf("id", stream.id)
    }.forEach(::add)
    add(section)
    add(isRadio)
}
