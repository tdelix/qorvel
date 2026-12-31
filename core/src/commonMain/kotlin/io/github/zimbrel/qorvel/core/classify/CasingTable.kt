package io.github.zimbrel.qorvel.core.classify

/**
 * How the copy of the iptv-org database writes the words of the names of its channels, made with the copy and carried beside it
 * ([FILE]): counted once on the development machine rather than on tens of thousands of names at each start of the app.
 *
 * One form per line, each the one the names and other names of the database write a word in at least four times in five (`XAB`, `de`,
 * `OmegaTV`); a word written otherwise more often is left to the rules, as are the words the rules write the same way
 * ([TitleCase.ofUnknown]). Sorted, so that the same copy always gives the same table.
 */
object CasingTable {
    const val FILE = "casing.tsv"

    private const val HEADER = "# How the copy of the database writes its words. Made with it, never by hand."
    private const val MAJORITY_PERCENT = 80

    /** The table of [channels], the copy as [ChannelDatabaseReduction] writes it. */
    fun of(channels: String): String {
        val forms = HashMap<String, HashMap<String, Int>>()
        fun count(word: String) {
            val key = word.uppercase()
            // A form whose capitals have other letters (ß) cannot be found by them.
            if (key.length != word.length || word.none { it.isLetter() }) return
            val ofWord = forms.getOrPut(key) { HashMap(2) }
            ofWord[word] = (ofWord[word] ?: 0) + 1
        }
        Csv.records(channels).drop(1).forEach { fields ->
            val names = listOf(fields.getOrElse(1) { "" }) + fields.getOrElse(2) { "" }.split(';')
            names.forEach { name -> TitleCase.WORD.findAll(name).forEach { count(it.value.trimEnd('+')) } }
        }
        val kept = forms.mapNotNull { (key, counts) ->
            val total = counts.values.sum()
            val (form, times) = counts.entries.maxWith(compareBy<Map.Entry<String, Int>> { it.value }.thenByDescending { it.key })
            // A word of several parts is read part by part without its own form: it is never left to the rules.
            val ruled = key.none { it in TitleCase.COMPOUND } && form == TitleCase.ofUnknown(key)
            form.takeIf { times * 100 >= total * MAJORITY_PERCENT && !ruled }
        }
        return buildString {
            append(HEADER).append('\n')
            kept.sorted().forEach { append(it).append('\n') }
        }
    }

    /** Upper-case word → form, from a table [of] made. */
    fun read(text: String): Map<String, String> {
        val table = HashMap<String, String>()
        text.lineSequence().filter { it.isNotEmpty() && !it.startsWith('#') }.forEach { table[it.uppercase()] = it }
        return table
    }
}
