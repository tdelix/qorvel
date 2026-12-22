package io.github.zimbrel.qorvel.core.classify

import io.github.zimbrel.qorvel.core.text.folded

/**
 * Where a detected theme comes from; shown on the Groups screen. Stored by name: values are added, never renamed.
 * [IPTV_ORG] is the first category of the channel database that has a theme, [QORVEL_LIST] the app's own list,
 * [GENERALIST_LIST] the list of large general channels, [GUIDE_MIX] a guide of programmes of all kinds. [PROVIDER_SECTION] is the label
 * of the part of its group the provider put the channel in; [IPTV_ORG_NEAR] the channel database found by a wider search, in the
 * country of the channel; [IPTV_ORG_OTHER_COUNTRY] the same name in other countries only; [IPTV_ORG_NETWORK] the network the name
 * begins with; [VARIANT] the other qualities of the channel; [FAMILY] the numbered channels of the same name; [GUIDE_TEXT] the genre
 * the texts of its programmes begin with; [RADIO] a radio, whatever else it is; [EVENT_SLOT] a slot of events, sport by its name or the
 * identifier of its guide; [CATCH_UP_BUNDLE] a channel of a catch-up or FAST bundle, entertainment for want of anything else;
 * [PLATFORM] a channel of a free platform, which has a theme of its own; [VOD] a video on demand.
 */
enum class ThemeOrigin {
    GROUP_OR_NAME, GUIDE_CATEGORY, UNDETERMINED, IPTV_ORG, QORVEL_LIST, GENERALIST_LIST, GUIDE_MIX,
    PROVIDER_SECTION, IPTV_ORG_NEAR, IPTV_ORG_OTHER_COUNTRY, IPTV_ORG_NETWORK, VARIANT, FAMILY, GUIDE_TEXT, RADIO,
    EVENT_SLOT, CATCH_UP_BUNDLE, PLATFORM, VOD,
}

/** The detected theme, a key of `themes.json` (`sport`, `news`…) or null, and where it was read. */
data class ThemeDetection(val theme: String?, val origin: ThemeOrigin)

/**
 * Detects a channel's theme: multilingual keywords on the section of the provider, then the group, then the name, otherwise the guide
 * categories, otherwise undetermined. A keyword is read at the start of a word (`Sportschau`, not `Transport`), and a short one is a
 * whole word (`doc`, not `doctor`), case and accents ignored. One inside a longer keyword found at the same place is not one (`jeu` in
 * `jeunesse`). The guides have words of their own, which no name is read with (`série`, a football league in a name). Pure and
 * without state: safe off the main thread.
 */
class ThemeDetector(dictionaries: ClassifyDictionaries) {
    /** Folded keyword → theme, in dictionary order: the first theme listing a keyword keeps it. */
    private val ofNames: List<Pair<String, String>> = table(dictionaries.themes.themes.mapValues { (_, byLanguage) -> byLanguage.values.flatten() })
    private val keywords = Keywords(ofNames)

    /** Those of the names, then those of the guides only. */
    private val guideKeywords = Keywords((ofNames + table(dictionaries.themes.guide)).distinctBy { (keyword, _) -> keyword })

    private fun table(words: Map<String, List<String>>): List<Pair<String, String>> =
        words.flatMap { (theme, list) -> list.map { it.folded() to theme } }.distinctBy { (keyword, _) -> keyword }

    /** [section] is the label of the part of its group the provider put the channel in, read before its group. */
    fun detect(section: String?, group: String?, name: String?, guideCategories: List<String>): ThemeDetection =
        ofSection(section)?.let { ThemeDetection(it, ThemeOrigin.PROVIDER_SECTION) } ?: detect(group, name, guideCategories)

    /** [guideCategories] are the XMLTV categories of the channel's programmes, most relevant first. */
    fun detect(group: String?, name: String?, guideCategories: List<String>): ThemeDetection =
        ofGroupOrName(group, name)?.let { ThemeDetection(it, ThemeOrigin.GROUP_OR_NAME) }
            ?: guideCategories.firstNotNullOfOrNull { ofCategory(it) }?.let { ThemeDetection(it, ThemeOrigin.GUIDE_CATEGORY) }
            ?: UNDETERMINED

    /** The theme of the group, otherwise of the name; null when neither has a keyword. */
    fun ofGroupOrName(group: String?, name: String?): String? = themeOf(group, keywords) ?: themeOf(name, keywords)

    /**
     * The theme a label of a section names, read without its delimited countries (`|FR|`) nor its qualities; none for one that names
     * two (`SPORT & CINÉMA`), or a country or a bouquet.
     */
    fun ofSection(label: String?): String? {
        if (label == null) return null
        val text = if ('|' in label || '[' in label) label.replace(DELIMITED, " ") else label
        return keywords.hits(NameScan.withoutQualities(text)).map { it.theme }.distinct().singleOrNull()
    }

    /** The theme of a category of a guide, each of its pieces tried in turn (`Movie / Drama`, `Série - Policier`). */
    fun ofCategory(category: String): String? =
        category.split(*CATEGORY_PIECES).firstNotNullOfOrNull { themeOf(it, guideKeywords) }

    /**
     * The genre a text of a programme begins with: a keyword, alone before a separator (`Documentaire - …`,
     * `Série : …`). A sentence that only begins with one (`Film de Noël…`) is none.
     */
    fun genreOfText(text: String?): String? {
        val head = text?.trimStart()?.take(MAX_HEAD) ?: return null
        val end = head.indexOfFirst { it in HEAD_ENDS }.takeIf { it > 0 } ?: return null
        val genre = head.substring(0, end).trim()
        if (genre.split(' ').size > MAX_HEAD_WORDS) return null
        // The keyword is the whole head: `Film de Noël. …` is a sentence.
        val length = genre.folded().length
        return guideKeywords.hits(genre).firstOrNull { it.position == 0 && it.length == length }?.theme
    }

    /** The theme of the leftmost keyword of [label]; ties go to dictionary order. */
    private fun themeOf(label: String?, table: Keywords): String? =
        label?.let { table.hits(it) }?.minByOrNull { it.position }?.theme

    private class Hit(val rank: Int, val position: Int, val length: Int, val theme: String)

    /** Folded keyword → theme in dictionary order, looked for by their first letter: every label of a list is read with hundreds of them. */
    private class Keywords(table: List<Pair<String, String>>) {
        private class Keyword(val rank: Int, val text: String, val theme: String)

        private val byFirst: Map<Char, List<Keyword>> =
            table.mapIndexed { rank, (text, theme) -> Keyword(rank, text, theme) }.filter { it.text.isNotEmpty() }.groupBy { it.text.first() }

        /** The keywords [label] has, each where it is first, in dictionary order; but those inside a longer one found at the same place. */
        fun hits(label: String): List<Hit> {
            val text = label.folded().takeIf { it.isNotBlank() } ?: return emptyList()
            val all = ArrayList<Hit>()
            for (position in text.indices) {
                if (position > 0 && text[position - 1].isLetterOrDigit()) continue
                byFirst[text[position]]?.forEach { keyword ->
                    if (text.hasWordAt(position, keyword.text) && all.none { it.rank == keyword.rank }) all += Hit(keyword.rank, position, keyword.text.length, keyword.theme)
                }
            }
            if (all.size < 2) return all
            return all.filter { hit -> all.none { it.position == hit.position && it.length > hit.length } }.sortedBy { it.rank }
        }

        /** Whether the word that starts at [position] starts with [keyword], or is it when it is short. */
        private fun String.hasWordAt(position: Int, keyword: String): Boolean {
            val end = position + keyword.length
            return startsWith(keyword, position) && (keyword.length > SHORT || end == length || !this[end].isLetterOrDigit())
        }
    }

    private companion object {
        val UNDETERMINED = ThemeDetection(null, ThemeOrigin.UNDETERMINED)

        /** A keyword this short is a whole word. */
        const val SHORT = 3

        /** A country or a region between two bars, a tag between brackets: no theme. */
        val DELIMITED = Regex("\\|[^|\\s]{1,8}\\||\\[[^\\]]{1,12}]")

        val CATEGORY_PIECES = arrayOf("/", ",", " - ")

        /** Where the genre a text begins with ends. */
        const val HEAD_ENDS = "-:.,–—"
        const val MAX_HEAD = 40
        const val MAX_HEAD_WORDS = 3
    }
}
