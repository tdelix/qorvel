package io.github.zimbrel.qorvel.core.epg

import io.github.zimbrel.qorvel.core.classify.ClassifyDictionaries
import io.github.zimbrel.qorvel.core.classify.NameScan
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.Variant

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

/** The mark of the quality a line plays first, read from the name its provider delivers where the lists part it from the name without a word; null without one. */
val EffectiveChannel.knownQuality: String? get() = quality ?: mark ?: VariantRank.label(NameScan.qualitiesOf((deliveredName ?: name).readable()))

/**
 * The name the provider delivers for each of [variants], where these names tell them apart beyond their marks: one put with the others by
 * mistake is then known by it. All null where the marks say as much.
 */
fun receivedNames(variants: List<Variant>): List<String?> {
    val received = variants.map { (it.deliveredName ?: it.name).readable().trim() }
    val withoutMarks = received.mapTo(HashSet()) { NameScan.singleSpaced(NameScan.withoutQualities(it)).trim().lowercase() }
    return if (withoutMarks.size > 1) received else received.map { null }
}

/**
 * The lines [items] make, in their order, of two qualities or more: those with the same [key], parted by the identifiers their guide
 * gives them when two differ, those without one then making a line of their own. A guide that names regional channels alike does not
 * make them one; that it names them apart does.
 */
internal fun <T> variantLines(items: List<T>, key: (T) -> String?, tvgId: (T) -> String?): List<List<T>> {
    val byKey = LinkedHashMap<String, ArrayList<T>>()
    items.forEach { item -> key(item)?.let { byKey.getOrPut(it) { ArrayList(2) } += item } }
    return byKey.values.flatMap { same ->
        when {
            same.size < 2 -> emptyList()
            same.mapNotNullTo(HashSet()) { tvgId(it)?.ifEmpty { null } }.size < 2 -> listOf(same)
            else -> same.groupBy { tvgId(it).orEmpty() }.values.filter { it.size > 1 }
        }
    }
}
