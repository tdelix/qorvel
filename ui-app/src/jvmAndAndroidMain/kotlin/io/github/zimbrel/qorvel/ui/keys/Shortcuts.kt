package io.github.zimbrel.qorvel.ui.keys

import io.github.zimbrel.qorvel.ui.live.MainEntry

/**
 * What a key asks for on any screen, by the character it gives: the same one is not under the same key of every keyboard. [character] is
 * null for those that give none. [place] is the only screen it works on, null for all of them. The one table there is, which [KeysPage] shows.
 */
enum class Shortcut(val character: Char?, val place: MainEntry? = null) {
    FULLSCREEN('f'), LIST('l'), NEXT(null), PREVIOUS(null), GUIDE('g'), SEARCH('/'), NOW('t', MainEntry.GUIDE), PAUSE(' '), MUTE('m'), HELP('?'), BACK(null),
}

/**
 * The shortcut of a key pressed on [place], null when it is none. While the viewer is typing, every key but Escape is a letter; with
 * [hasCommand], that of Ctrl, Alt or the system, it is for something else.
 */
fun shortcutOf(character: Char, isEscape: Boolean, hasCommand: Boolean, place: MainEntry, isTyping: Boolean): Shortcut? = when {
    isEscape -> Shortcut.BACK
    isTyping || hasCommand -> null
    else -> character.lowercaseChar().let { typed -> Shortcut.entries.firstOrNull { it.character == typed && (it.place == null || it.place == place) } }
}
