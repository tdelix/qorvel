package io.github.zimbrel.qorvel.core.epg

import io.github.zimbrel.qorvel.core.db.ChannelLimits
import io.github.zimbrel.qorvel.core.sources.xmltv.XmltvChannel
import io.github.zimbrel.qorvel.core.sources.xmltv.XmltvProgramme
import io.github.zimbrel.qorvel.core.sources.xmltv.XmltvRating
import io.github.zimbrel.qorvel.core.sources.xmltv.XmltvText
import kotlin.time.Duration.Companion.days

/** A channel of a guide as its row holds it: [displayNames] one per line. */
internal class StoredGuideChannel(val xmltvId: String, val displayNames: String)

/** The texts of a programme in [lang], as the guide writes it, empty when it gives none. */
internal class StoredText(val lang: String, val title: String?, val subTitle: String?, val description: String?)

/** A programme as its rows hold it: [categories] and [ratings] one per line, a rating as its system, a tab, its value. */
internal class StoredProgramme(
    val start: Long,
    val stop: Long?,
    val categories: String?,
    val ratings: String?,
    val texts: List<StoredText>,
) {
    /** When it is over for sure. */
    val end: Long get() = stop ?: (start + LONGEST_WITHOUT_END)

    companion object {
        /** A programme without an end is taken as over after a day: the next one, which ends it, may not be read yet. */
        val LONGEST_WITHOUT_END = 1.days.inWholeMilliseconds
    }
}

/**
 * How much text a row of a guide may hold, in characters: far above any real guide, far under the 2 MB window
 * Android reads rows through ([ChannelLimits]).
 */
internal object GuideLimits {
    /** An identifier; a longer one cannot be cut without naming another channel. */
    const val MAX_ID_LENGTH = 1_000

    /** A title, a subtitle, a display name, a category, a rating, a language; cut past it. */
    const val MAX_LINE_LENGTH = 1_000

    /** A description, cut past it. */
    const val MAX_DESCRIPTION_LENGTH = 10_000

    /** The display names, categories or ratings of one element. */
    const val MAX_LINES = 20
}

/** This channel as it can be stored, null when its identifier is too long. */
internal fun XmltvChannel.storable(): StoredGuideChannel? =
    if (id.length > GuideLimits.MAX_ID_LENGTH) null else StoredGuideChannel(id, displayNames.map { it.text }.asLines().orEmpty())

/** This programme as it can be stored, its texts in the languages of [kept] only. */
internal fun XmltvProgramme.storable(kept: KeptLanguages) = StoredProgramme(
    start = startMillis,
    // An end that does not follow the start is none.
    stop = stopMillis?.takeIf { it > startMillis },
    categories = categories.map { it.text }.asLines(),
    ratings = ratings.map { it.asLine() }.filter { it.isNotEmpty() }.take(GuideLimits.MAX_LINES).joinedOrNull(),
    texts = textsByLanguage(kept),
)

/** The first title, subtitle and description of each kept language. */
private fun XmltvProgramme.textsByLanguage(kept: KeptLanguages): List<StoredText> {
    val (titles, subTitles, descriptions) = listOf(titles, subTitles, descriptions).map { texts ->
        texts.filter { it.lang in kept }.groupBy({ it.lang.orEmpty().asLine() }, { it.text })
    }
    return (titles.keys + subTitles.keys + descriptions.keys).map { lang ->
        StoredText(
            lang = lang,
            title = titles[lang]?.first()?.asLine(),
            subTitle = subTitles[lang]?.first()?.asLine(),
            description = descriptions[lang]?.first()?.take(GuideLimits.MAX_DESCRIPTION_LENGTH),
        )
    }
}

private fun XmltvRating.asLine(): String = value.asLine().let { if (it.isEmpty()) "" else "${system.orEmpty().asLine()}\t$it" }

private fun List<String>.asLines(): String? = map { it.asLine() }.filter { it.isNotEmpty() }.take(GuideLimits.MAX_LINES).joinedOrNull()

private fun List<String>.joinedOrNull(): String? = if (isEmpty()) null else joinToString("\n")

/** On one line, without any tab: both are separators of the columns. */
private fun String.asLine(): String = replace(BLANKS, " ").trim().take(GuideLimits.MAX_LINE_LENGTH)

private val BLANKS = Regex("\\s+")

/**
 * The languages an import keeps of the texts of a guide: [wanted], English, the first one the titles of the file
 * name, and a text that names none. Compared without region nor case: `fr-BE` is `fr`.
 */
internal class KeptLanguages(wanted: Set<String>) {
    private val kept = (wanted + ENGLISH).map { it.language() }.toMutableSet()
    private var firstSeen = false

    /** To be called with each programme of the file, in its order, whether it is kept or not. */
    fun see(titles: List<XmltvText>) {
        if (firstSeen) return
        val first = titles.firstNotNullOfOrNull { it.lang } ?: return
        kept += first.language()
        firstSeen = true
    }

    operator fun contains(lang: String?): Boolean = lang == null || lang.language() in kept

    private fun String.language(): String = trim().lowercase().substringBefore('-').substringBefore('_')

    private companion object {
        const val ENGLISH = "en"
    }
}
