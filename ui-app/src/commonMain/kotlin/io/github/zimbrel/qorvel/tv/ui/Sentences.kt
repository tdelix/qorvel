package io.github.zimbrel.qorvel.tv.ui

/** [texts] one after the other, a stop between two for the voice to rest where the first has none of its own. */
fun sentences(texts: List<String>): String = texts.reduceOrNull { said, text -> said + (if (said.isEmpty() || said.last() in STOPS) " " else ". ") + text }.orEmpty()

private const val STOPS = ".?!…:"
