package io.github.zimbrel.qorvel.ui.keys

/** Where the focus of the keys is to go in a list, once its lines are there. */
internal sealed interface LineAim {
    /** The line of the channel that plays, or else the first one. */
    data object Playing : LineAim
    data object First : LineAim
    data object Last : LineAim
    data class Line(val key: String) : LineAim
}

/**
 * The line that takes the place of [gone] in [now], which was one of [before]: the next one that is still there, else the one above it. Null
 * when nothing is left, or when [gone] was not there.
 */
internal fun lineAfter(before: List<String>, now: List<String>, gone: String): String? {
    val index = before.indexOf(gone).takeIf { it >= 0 } ?: return null
    val left = now.toHashSet()
    return before.drop(index + 1).firstOrNull { it in left } ?: before.take(index).lastOrNull { it in left }
}
