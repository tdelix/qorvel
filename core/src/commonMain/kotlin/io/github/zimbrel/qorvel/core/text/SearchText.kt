package io.github.zimbrel.qorvel.core.text

/**
 * The words of this text, [folded], a space between two of them: `L'Été à l’Opéra : n°2` reads `l ete a l opera n 2`. What is searched and what
 * is asked for are both written so, and hold nothing but letters, digits and the marks of the scripts that have some.
 */
internal fun String.searchable(): String = buildString(length) {
    var isCut = false
    this@searchable.folded().forEach { char ->
        if (char.isInAWord()) {
            if (isCut && isNotEmpty()) append(' ')
            isCut = false
            append(char)
        } else {
            isCut = true
        }
    }
}

private fun Char.isInAWord() = isLetterOrDigit() || category == CharCategory.NON_SPACING_MARK || category == CharCategory.COMBINING_SPACING_MARK
