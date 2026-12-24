package io.github.zimbrel.qorvel.core.classify

/**
 * Turns `data/channels.csv` of the open iptv-org database into the copy the app carries: channels still on air, the six
 * columns the classification reads, sorted by id. Countries are those of `countries.json` (`UK` becomes `GB`), an unknown
 * one is left empty; `is_nsfw` becomes a flag. Names the repository's publication check refuses are left out.
 */
object ChannelDatabaseReduction {
    val HEADER = listOf(ID, NAME, ALT_NAMES, COUNTRY, CATEGORIES, IS_NSFW)

    fun reduce(text: String, countries: CountryDictionary): String {
        val records = Csv.records(text)
        val header = records.firstOrNull() ?: throw DictionaryException("channels.csv: empty")
        fun column(name: String) = header.indexOf(name).takeIf { it >= 0 } ?: throw DictionaryException("channels.csv: no column '$name'")
        val columns = HEADER.associateWith { column(it) }
        val closed = column(CLOSED)
        val codes = countries.codes.toSet()
        return buildString {
            append(Csv.line(HEADER))
            records.drop(1)
                .filter { it.getOrElse(closed) { "" }.isBlank() }
                .filterNot { record -> UNPUBLISHABLE.containsMatchIn(record.getOrElse(columns.getValue(NAME)) { "" }) }
                .map { record -> HEADER.map { record.getOrElse(columns.getValue(it)) { "" }.trim() } }
                .sortedBy { it[0] }
                .forEach { (id, name, altNames, country, categories, nsfw) ->
                    val code = (countries.aliases[country] ?: country).takeIf { it in codes }.orEmpty()
                    val flag = if (nsfw.equals("true", ignoreCase = true)) ADULT else ""
                    append(Csv.line(listOf(id, name, altNames, code, categories, flag)))
                }
        }
    }

    private operator fun <T> List<T>.component6(): T = this[5]

    const val ID = "id"
    const val NAME = "name"
    const val ALT_NAMES = "alt_names"
    const val COUNTRY = "country"
    const val CATEGORIES = "categories"
    const val IS_NSFW = "is_nsfw"
    private const val CLOSED = "closed"

    /** What the publication check of the repository refuses in a file. */
    private val UNPUBLISHABLE = Regex("""\bCT 1\d{2}\b""")

    /** The adult flag as the copy writes it. */
    const val ADULT = "1"
}
