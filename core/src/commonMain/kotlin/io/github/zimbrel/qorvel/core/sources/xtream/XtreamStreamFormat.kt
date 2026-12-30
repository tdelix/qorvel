package io.github.zimbrel.qorvel.core.sources.xtream

/**
 * The container a live address asks the provider for, as the extension of its last segment. Stored by
 * name: never rename an entry.
 */
enum class XtreamStreamFormat(val extension: String) {
    /** MPEG-TS, served by every panel. */
    TS("ts"),

    /** HLS playlist, when the account's `allowed_output_formats` lists it. */
    HLS("m3u8"),
    ;

    companion object {
        /** The format to ask for: the user's [override], else the [automatic] choice, else [TS]. */
        fun effective(override: XtreamStreamFormat?, automatic: XtreamStreamFormat?): XtreamStreamFormat =
            override ?: automatic ?: TS

        /** The format chosen among those the account has [announced]: [TS] when it is one of them or there is none. */
        fun automatic(announced: Set<XtreamStreamFormat>): XtreamStreamFormat =
            if (TS in announced || HLS !in announced) TS else HLS

        /** The format an account names [name], whatever its case; null for one not read here. */
        internal fun named(name: String): XtreamStreamFormat? =
            entries.firstOrNull { it.extension.equals(name.trim(), ignoreCase = true) }
    }
}
