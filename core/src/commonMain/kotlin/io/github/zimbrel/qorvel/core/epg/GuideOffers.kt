package io.github.zimbrel.qorvel.core.epg

import io.github.zimbrel.qorvel.core.db.GuideOffer
import io.github.zimbrel.qorvel.core.search.SearchQuery
import io.github.zimbrel.qorvel.core.text.searchable

/** These, those whose names share the most words with [name] first, then by name. */
fun List<GuideOffer>.lookingLike(name: String): List<GuideOffer> {
    val wanted = name.words()
    return map { offer -> Triple(offer, offer.names.maxOfOrNull { own -> own.words().count { it in wanted } } ?: 0, offer.names.firstOrNull().orEmpty().searchable()) }
        .sortedWith(compareByDescending<Triple<GuideOffer, Int, String>> { it.second }.thenBy { it.third }).map { it.first }
}

/** Those with each word of [text] at the start of one of theirs, all of them when it has none. */
fun List<GuideOffer>.named(text: String): List<GuideOffer> {
    val wanted = SearchQuery.of(text)?.words ?: return this
    return filter { offer ->
        val words = (offer.names + offer.channel.xmltvId).flatMap { it.words() }
        wanted.all { start -> words.any { it.startsWith(start) } }
    }
}

private fun String.words(): Set<String> = searchable().split(' ').filterTo(HashSet()) { it.isNotEmpty() }
