package io.github.zimbrel.qorvel.ui

private const val FIRST_STRONG_ISOLATE = '⁨'
private const val POP_DIRECTIONAL_ISOLATE = '⁩'

/**
 * A name that comes from a provider (channel, group, programme) set inside a sentence: the name is isolated, so that its own
 * direction and its signs never reorder the words around it, nor the sentence its name ("Stade+" stays "Stade+" in a
 * right-to-left sentence). Use it on the name alone, before it is put in the text, never on the whole sentence.
 */
fun providerName(name: String): String =
    if (name.isEmpty()) name else "$FIRST_STRONG_ISOLATE$name$POP_DIRECTIONAL_ISOLATE"

/** The name of a channel after its [number], where the viewer wants it shown. One without a name is called by its number already. */
internal fun String.numbered(number: Int, isShown: Boolean): String = if (isShown && number > 0 && this != number.toString()) "$number · ${providerName(this)}" else this
