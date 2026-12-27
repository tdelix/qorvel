package io.github.zimbrel.qorvel.core.epg

import io.github.zimbrel.qorvel.core.classify.ClassifyDictionaries
import io.github.zimbrel.qorvel.core.classify.NameScan
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel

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

/**
 * The rank a channel's name declares among the qualities of the channel, the best first: `UHD`, `4K` and `8K`, then `FHD`, `HD` (or `HQ`),
 * no mark, `SD` (or `LQ`), then a backup. `HEVC` (`H265`) comes right after the same definition without it, as fewer devices decode it.
 */
object VariantRank {
    private const val ULTRA = 0
    private const val FULL = 1
    private const val HIGH = 2
    private const val NONE = 3
    private const val STANDARD = 4
    private const val BACKUP = 5

    /** Behind every other one: the light level plays what is heavy to decode last. */
    private const val HEAVY_LAST = 100

    private val ULTRA_MARKS = setOf("UHD", "4K", "8K")
    private val HEAVY_CODECS = setOf("HEVC", "H265")
    private val DEFINITIONS = listOf("UHD", "4K", "8K", "FHD", "HD", "HQ", "SD", "LQ")

    /** From the quality marks of a name, in capitals. */
    fun of(marks: Set<String>, isBackup: Boolean): Int {
        val definition = when {
            isBackup -> BACKUP
            marks.any { it in ULTRA_MARKS } -> ULTRA
            "FHD" in marks -> FULL
            "HD" in marks || "HQ" in marks -> HIGH
            "SD" in marks || "LQ" in marks -> STANDARD
            else -> NONE
        }
        return definition * 2 + if (marks.any { it in HEAVY_CODECS }) 1 else 0
    }

    /** What is heavy to decode: an ultra definition, or a codec few devices of the light level have. */
    fun isHeavy(rank: Int): Boolean = rank / 2 == ULTRA || rank % 2 == 1

    /** Where [rank] comes in the order the qualities are played, the first first; the [isLight] level plays the heavy ones last. */
    fun playOrder(rank: Int, isLight: Boolean): Int = if (isLight && isHeavy(rank)) rank + HEAVY_LAST else rank

    /** The mark shown of a quality: its definition, then its codec when it is a heavy one (`HD HEVC`); null without either. */
    fun label(marks: Set<String>): String? =
        listOfNotNull(DEFINITIONS.firstOrNull { it in marks }, HEAVY_CODECS.firstOrNull { it in marks }).joinToString(" ").ifEmpty { null }
}

/** The mark of the quality a line plays first, read from the name its provider delivers where the lists part it from the name without a word; null without one. */
val EffectiveChannel.knownQuality: String? get() = quality ?: mark ?: VariantRank.label(NameScan.qualitiesOf((deliveredName ?: name).readable()))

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
