package io.github.zimbrel.qorvel.tv.rail

import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.rail_movies
import io.github.zimbrel.qorvel.resources.rail_profile
import io.github.zimbrel.qorvel.resources.rail_series
import io.github.zimbrel.qorvel.resources.rail_tv
import io.github.zimbrel.qorvel.resources.search_label
import io.github.zimbrel.qorvel.resources.settings_title
import org.jetbrains.compose.resources.StringResource

/** What the rail leads to, from the top. */
internal enum class RailEntry(val title: StringResource) {
    /** Not a screen: who watches, over the one that is there. */
    PROFILE(Res.string.rail_profile),

    /** The list of the channels; the guide is part of it. */
    TV(Res.string.rail_tv),
    MOVIES(Res.string.rail_movies),
    SERIES(Res.string.rail_series),
    SEARCH(Res.string.search_label),
    SETTINGS(Res.string.settings_title),
}

/**
 * The one of [entries] that is [offset] lines away. The rail goes round, for the last one to be a single press from the first; not under a key held down, which
 * stops at the end.
 */
internal fun RailEntry.next(offset: Int, isHeld: Boolean, entries: List<RailEntry> = RailEntry.entries): RailEntry {
    val wanted = entries.indexOf(this) + offset
    return if (isHeld) entries[wanted.coerceIn(entries.indices)] else entries[wanted.mod(entries.size)]
}
