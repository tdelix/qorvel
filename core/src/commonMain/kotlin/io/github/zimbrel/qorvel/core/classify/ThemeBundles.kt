package io.github.zimbrel.qorvel.core.classify

import io.github.zimbrel.qorvel.core.text.folded

/** What a name, the label it is delivered under or the identifier of its guide tells of the bundle a channel is part of. */
internal object ThemeBundles {
    const val RADIO = "radio"
    const val SPORT = "sport"
    private const val KIDS = "kids"
    const val ENTERTAINMENT = "entertainment"

    /** A slot a provider fills with one event at a time: `(only events)`, `Event`, `PPV`, a guide `…_onair3`. */
    private val EVENT = Regex("\\((?:only )?events?\\)|(?<![\\p{L}\\p{N}])(?:events?|ppv)(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
    private val EVENT_GUIDE = Regex("_onair\\d+$", RegexOption.IGNORE_CASE)

    /**
     * A channel of a catch-up or FAST bundle: a tag between brackets of a service (`[X+]`), or a guide identifier of one
     * (`…plus_…`). Each shows one programme or one kind of them all day long.
     */
    private val BUNDLE_TAG = Regex("\\[(?:[A-Z0-9]{1,4}\\+|[A-Z]\\.TV)]", RegexOption.IGNORE_CASE)
    private val BUNDLE_GUIDE = Regex("^(?:pluto|samsungtv|molotov|rakuten|[a-z0-9]{1,6}plus)_", RegexOption.IGNORE_CASE)

    /**
     * A free platform. [mark] is the tag between brackets providers give its channels, [head] then [end] its name in full, [guide] the
     * beginning of its guide identifiers, null when real channels have it too.
     */
    private class Platform(val theme: String, mark: String, private val head: String, end: String, val guide: String?) {
        private val title = head + end
        val tag = "[$mark]"
        private val inLabel = Regex("(?<![\\p{L}\\p{N}])$title", RegexOption.IGNORE_CASE)
        private val atHead = Regex("^$title[^\\p{L}\\p{N}]*[\\p{L}\\p{N}]", RegexOption.IGNORE_CASE)

        fun isIn(label: String): Boolean = NameScan.mayHold(label, head) && inLabel.containsMatchIn(label)

        fun isAtHeadOf(name: String): Boolean = NameScan.mayBeginWith(name, head) && atHead.containsMatchIn(name)
    }

    /** The end of a name in full: a word of its own. */
    private const val END = "(?![\\p{L}\\p{N}])"

    /** A `+` that names an offer, and no later schedule (`X+1`, `X +1`). */
    private const val OFFER = "\\+(?!\\s*\\d{1,2}$END)$END"

    private val PLATFORMS = ThemeDictionary.PLATFORMS.zip(
        listOf<(String) -> Platform>(
            { Platform(it, "P.TV", "pluto", "\\s?tv$END", "pluto_") },
            { Platform(it, "S.TV", "samsung", "\\s?tv\\s?(?:plus$END|\\+)", "samsungtv_") },
            { Platform(it, "R.TV", "rakuten", "\\s?tv$END", "rakuten_") },
            { Platform(it, "TF1+", "tf1", OFFER, null) },
            { Platform(it, "M.TV", "molotov", "(?:\\s?tv)?+$END", null) },
            { Platform(it, "M6+", "m6", OFFER, null) },
        ),
    ) { theme, platform -> platform(theme) }

    private val VOD_TAG = Regex("\\[VOD]", RegexOption.IGNORE_CASE)
    private val VOD_LABEL = Regex("(?<![\\p{L}\\p{N}])(?:VOD|24/7)$END", RegexOption.IGNORE_CASE)

    /** The platform a channel says it is of: by the tag of its name, by the platform at the head of [shownName], or by its guide. */
    fun platformOf(name: String, shownName: String, guideId: String?): String? {
        val isTagged = '[' in name
        return PLATFORMS.firstOrNull { platform ->
            (isTagged && name.contains(platform.tag, ignoreCase = true)) || platform.isAtHeadOf(shownName) ||
                platform.guide?.let { guideId?.startsWith(it, ignoreCase = true) } == true
        }?.theme
    }

    /** The platform a section or a group is named after; null for one that names two. */
    fun platformOfLabel(label: String): String? = PLATFORMS.filter { it.isIn(label) }.singleOrNull()?.theme

    fun isMarkedVod(name: String): Boolean = '[' in name && VOD_TAG.containsMatchIn(name)

    fun isVodLabel(label: String): Boolean = (NameScan.mayHold(label, "VOD") || "24/7" in label) && VOD_LABEL.containsMatchIn(label)

    /** The theme of a video on demand whose own theme is [theme]. */
    fun vod(theme: String?): String = if (theme == KIDS) ThemeDictionary.VOD_KIDS else ThemeDictionary.VOD_ENTERTAINMENT

    fun isEventSlot(name: String, guideId: String?): Boolean =
        ((NameScan.mayHold(name, "event") || NameScan.mayHold(name, "ppv")) && EVENT.containsMatchIn(name)) || guideId?.let { '_' in it && EVENT_GUIDE.containsMatchIn(it) } == true

    fun isCatchUpBundle(name: String, guideId: String?): Boolean =
        ('[' in name && BUNDLE_TAG.containsMatchIn(name)) || guideId?.let { '_' in it && BUNDLE_GUIDE.containsMatchIn(it) } == true
}

/**
 * Whether the name of a channel says it is a radio: the word `radio` (`rádio`, `radyo`) or `FM`, unless it also says television
 * (`Radio Télé…`), as some televisions are named after the radio they came from.
 */
internal class RadioNames {
    fun isRadio(name: String): Boolean {
        val text = name.folded()
        // Most names have none of them, not even inside a word.
        if (RADIO.none { it in text }) return false
        val words = text.split(NOT_LETTERS).filter { it.isNotEmpty() }
        return words.any { it in RADIO } && words.none { it in TELEVISION }
    }

    private companion object {
        val NOT_LETTERS = Regex("[^\\p{L}\\p{N}]+")
        val RADIO = setOf("radio", "radyo", "fm")
        val TELEVISION = setOf("tv", "tele", "television", "canada")
    }
}
