package io.github.zimbrel.qorvel.core.epg

import io.github.zimbrel.qorvel.core.classify.ClassifyDictionaries

/**
 * What the name of a channel says of it as one quality of a channel: [key] is the same for the qualities of one channel in one
 * country, null for a name with no letter to compare; [rank] as [VariantRank.of]; [quality] the mark shown, null without one.
 * Stored with the channel, and made again whenever the rules of the classification change: it is no lasting format.
 */
internal data class VariantFacts(val key: String?, val rank: Int, val quality: String?)

/** Reads [VariantFacts] from names: `|FR| TF1 FHD`, `TF1 HD` and `TF1 (secours)` are one channel, `TF1 +1` and `TF1 Séries Films` others. */
internal class VariantNames(dictionaries: ClassifyDictionaries) {
    private val names = dictionaries.names

    /** [country] is the one found for the channel: the same name in two countries is two channels. */
    fun of(name: String, country: String?): VariantFacts {
        val compared = names.compared(name)
        val words = compared?.words.orEmpty()
        val kept = words.filterNot { it in BACKUP_WORDS }
        val key = if (kept.none { word -> word.any { it.isLetter() } }) null else "${country.orEmpty()} ${names.keyOf(kept)}"
        val qualities = compared?.qualities.orEmpty()
        return VariantFacts(key, VariantRank.of(qualities, isBackup = kept.size < words.size), VariantRank.label(qualities))
    }

    /** The part of the key that its country does not change. */
    fun nameOf(key: String): String = key.substringAfter(' ')

    private companion object {
        /** As [ChannelNames] folds them. */
        val BACKUP_WORDS = setOf("secours", "backup")
    }
}
