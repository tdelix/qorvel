package io.github.zimbrel.qorvel.core.classify

/**
 * The app's own list of channels for the countries it is made for first, drawn from the iptv-org database and read
 * again by hand: the country, the theme and the adult flag it gives a channel, and the names the database lacks.
 * Only those columns are carried; the others serve whoever reads the list again.
 */
object QorvelChannelList {
    val HEADER = listOf("id", "country", "theme", "adult", "names")

    /** The list as it is written to be read again (`id`, `pays_propose`, `theme_propose`, `adulte`, `noms_ajoutes` among its columns) → the carried one. */
    fun reduce(text: String): String {
        val records = Csv.records(text)
        val header = records.firstOrNull() ?: throw DictionaryException("channel list: empty")
        fun column(name: String) = header.indexOf(name).takeIf { it >= 0 } ?: throw DictionaryException("channel list: no column '$name'")
        val columns = listOf(column("id"), column("pays_propose"), column("theme_propose"), column("adulte"), column("noms_ajoutes"))
        return buildString {
            append(Csv.line(HEADER))
            records.drop(1).map { record -> columns.map { record.getOrElse(it) { "" }.trim() } }
                .sortedBy { it[0] }
                .forEach { (id, country, theme, adult, names) ->
                    append(Csv.line(listOf(id, country, theme, if (adult == "oui") ChannelDatabaseReduction.ADULT else "", names)))
                }
        }
    }

    internal fun read(text: String): List<ListedChannel> = Csv.records(text).drop(1).map { fields ->
        ListedChannel(
            id = fields[0], country = fields[1], theme = fields[2], isAdult = fields.getOrElse(3) { "" } == ChannelDatabaseReduction.ADULT,
            names = fields.getOrElse(4) { "" }.split(';').filter { it.isNotBlank() },
        )
    }
}
