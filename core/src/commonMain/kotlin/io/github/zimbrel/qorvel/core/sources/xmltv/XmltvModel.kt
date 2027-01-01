package io.github.zimbrel.qorvel.core.sources.xmltv

/** A text of a guide in one language; [lang] is the `lang` attribute as written, null when absent. */
data class XmltvText(val text: String, val lang: String? = null)

/** A `<rating>`: [system] as written (`CSA`, `FSK`, `MPAA`…), null when absent, and its `<value>`. */
data class XmltvRating(val system: String?, val value: String)

/** A `<channel>` or a `<programme>`: the elements a guide is read as. */
sealed interface XmltvElement

/**
 * A `<channel>` of a guide. [toString] leaves the icon address out: it may carry the provider's
 * credentials.
 */
data class XmltvChannel(
    val id: String,
    val displayNames: List<XmltvText>,
    val iconUrl: String? = null,
) : XmltvElement {
    override fun toString(): String = "XmltvChannel(id=$id, displayNames=$displayNames, icon=${iconUrl != null})"
}

/**
 * A `<programme>` of a guide, times in UTC milliseconds; [stopMillis] is null when absent or
 * unreadable. [toString] leaves the icon address out.
 */
data class XmltvProgramme(
    val channelId: String,
    val startMillis: Long,
    val stopMillis: Long? = null,
    val titles: List<XmltvText> = emptyList(),
    val subTitles: List<XmltvText> = emptyList(),
    val descriptions: List<XmltvText> = emptyList(),
    val categories: List<XmltvText> = emptyList(),
    val ratings: List<XmltvRating> = emptyList(),
    val iconUrl: String? = null,
) : XmltvElement {
    override fun toString(): String =
        "XmltvProgramme(channelId=$channelId, startMillis=$startMillis, stopMillis=$stopMillis, titles=$titles, " +
            "subTitles=$subTitles, descriptions=${descriptions.size}, categories=$categories, ratings=$ratings, " +
            "icon=${iconUrl != null})"
}

/** Counts of one read: elements emitted, and elements skipped as malformed or too large. */
data class XmltvReadSummary(val channels: Int, val programmes: Int, val skipped: Int)
