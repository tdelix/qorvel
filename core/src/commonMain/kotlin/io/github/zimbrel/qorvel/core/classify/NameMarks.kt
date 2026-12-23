package io.github.zimbrel.qorvel.core.classify

/**
 * What providers add to a name to tell its quality; `SD` is also Sudan, read as quality in a label. `HQ` and `LQ` are a high and a low
 * quality of the same stream.
 */
internal val QUALITY_MARKS = setOf("HD", "FHD", "UHD", "SD", "4K", "8K", "HEVC", "H264", "H265", "HQ", "LQ")

/**
 * The quality marks of a label, whole words only, but `HD+`, which names an offer (`RTL HD+` is not `RTL+`);
 * `HD+1` is a shifted `HD`.
 */
internal val QUALITY = Regex(
    """(?<![\p{L}\p{N}])(?:${QUALITY_MARKS.joinToString("|")})(?![\p{L}\p{N}])(?!\s*\+(?!\d))""",
    RegexOption.IGNORE_CASE,
)

/** The sound of a stream between parentheses: `(DD+ 5.1)`, `(AAC)`. */
internal const val SOUND_TAG = """\((?:dd\+?|aac|ac3|dolby|5\.1)[^)]*\)"""

/** Words of the picture of a stream, no names: `HDR`, `50FPS`. */
internal val STREAM_WORDS = Regex("""(?<![\p{L}\p{N}])(?:HDR10|HDR|\d*FPS)(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE)

/** A short prefix between bars at the start, a place or not: `|FR|`, `|TNT|`, `|EX-YU|`. */
internal val LEADING_DELIMITED = Regex("""^\s*\|[^|]{1,6}\|""")

/** The tags of a stream between brackets (`[M.TV]`, `[VOD]`), its sound and its feed between parentheses (`(DD+ 5.1)`, `(backup)`). */
private val STREAM_TAGS = Regex("""\[[^\]]*]|\((?:multi|backup)[^)]*\)|$SOUND_TAG""", RegexOption.IGNORE_CASE)

/** The language of the stream between parentheses: `(French)`, `(en Français)`, `(AR)`. */
private val LANGUAGE_MARKS = Regex(
    "\\((?:in |en )?(?:french|français|francais|english|arabic|arabe|deutsch|german|español|espanol|spanish|italiano|italian|[a-z]{2})\\)",
    RegexOption.IGNORE_CASE,
)

/** Which feed of a stream it is, which a list shows as it tells two of one channel apart: `RAW`, `BACKUP`. */
private val FEED_WORDS = Regex("""(?<![\p{L}\p{N}])(?:RAW|BACKUP)(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE)

/** [name] without what the provider adds for its stream or its language, nor its prefixes between bars. */
internal fun withoutStreamMarks(name: String): String {
    var text = name.replace(STREAM_TAGS, " ").replace(LANGUAGE_MARKS, " ").replace(STREAM_WORDS, " ").replace(FEED_WORDS, " ").trim()
    while (true) text = LEADING_DELIMITED.find(text)?.let { text.removeRange(it.range).trim() } ?: break
    return text
}
