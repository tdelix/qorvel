package io.github.zimbrel.qorvel.core.classify

import io.github.zimbrel.qorvel.core.text.folded

/**
 * Whether the name of a channel or of a group says it is an adult one. Pure and without state: safe off the main thread.
 *
 * The name is read word by word, case and accents ignored. What is excepted is taken out first, then any word left that
 * is listed tells: "Adult Swim" is not an adult channel, "Adult Swim XXX" is one.
 *
 * @param words whole ones, or runs of them.
 * @param stems the beginnings of words.
 * @param exceptions runs of words.
 */
class AdultDetector(words: List<String>, private val stems: List<String>, exceptions: List<String>) {
    private val words = words.map { it.labelWords() }.byFirstWord()
    private val exceptions = exceptions.map { it.labelWords() }.byFirstWord()

    fun isAdult(label: String?): Boolean {
        val read = label?.labelWords() ?: return false
        var index = 0
        while (index < read.size) {
            // An exception stands between the words on each side of it: no run goes over one.
            val excepted = exceptions.lengthAt(read, index)
            if (excepted == 0 && (stems.any { read[index].startsWith(it) } || isListed(read, index))) return true
            index += maxOf(excepted, 1)
        }
        return false
    }

    /** Whether a run of [words] starts at [index], and ends before any exception. */
    private fun isListed(read: List<String>, index: Int): Boolean {
        val length = words.lengthAt(read, index)
        return length > 0 && (index + 1 until index + length).none { exceptions.lengthAt(read, it) > 0 }
    }

    private fun List<List<String>>.byFirstWord(): Map<String, List<List<String>>> =
        sortedByDescending { it.size }.groupBy { it.first() }

    /** How many words the longest of these runs takes of [read] at [index]; 0 when none is there. */
    private fun Map<String, List<List<String>>>.lengthAt(read: List<String>, index: Int): Int =
        this[read[index]]?.firstOrNull { run -> run.size <= read.size - index && run.indices.all { run[it] == read[index + it] } }?.size ?: 0
}

/**
 * The words of this label, folded: runs of letters, and runs of digits, which keep the sign of an age (`18+`, `+18`, `-18`).
 * A sign after a letter or between digits is none (`CANAL+18`, `18+1`, `1-18`), nor that of an hour or of a temperature
 * (`17h -18h`, `16:00 -18:00`, `-18°C`).
 */
fun String.labelWords(): List<String> {
    val text = folded()
    val words = mutableListOf<String>()
    var start = 0
    while (start < text.length) {
        val first = text[start]
        var end = start + 1
        when {
            first.isDigit() -> {
                while (end < text.length && text[end].isDigit()) end++
                val next = text.getOrNull(end)
                val isSigned = start > 0 && text[start - 1] in "+-" && (start == 1 || !text[start - 2].isLetterOrDigit()) &&
                    (next == null || !next.isLetter() && next !in ":°")
                val isOpen = next == '+' && text.getOrNull(end + 1)?.isDigit() != true
                words += text.substring(if (isSigned) start - 1 else start, if (isOpen) end + 1 else end)
            }
            first.isLetter() -> {
                while (end < text.length && text[end].isLetter()) end++
                words += text.substring(start, end)
            }
        }
        start = end
    }
    return words
}
