package io.github.zimbrel.qorvel.tv.settings

import org.jetbrains.compose.resources.StringResource

/** What the settings call [title], kept under [keys]; [isOwn] when this device keeps a value of its own of one of them. */
internal class OwnLine(val title: StringResource, val keys: Set<String>, val isOwn: Boolean)

/** None shows yet. */
internal val OWN_LINES: Map<StringResource, Set<String>> = emptyMap()

internal fun ownLines(areOwn: Map<String, Boolean>): List<OwnLine> = OWN_LINES.map { (title, keys) -> OwnLine(title, keys, keys.any { areOwn[it] == true }) }

internal const val OWN_SETTINGS_TAG = "own-settings"
