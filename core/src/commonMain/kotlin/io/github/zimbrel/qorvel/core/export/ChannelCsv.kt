package io.github.zimbrel.qorvel.core.export

/** The lines of the file of the channel list, comma-separated values a spreadsheet opens. */
object ChannelCsv {
    val HEADER = listOf(
        "source", "channel", "group", "number", "tvg_id", "country", "country_origin", "theme", "theme_origin", "adult", "hidden",
        "guide", "programmes", "programmes_with_category", "guide_category", "radio", "shown_name",
    )

    /** [values] in one line, null ones empty. */
    fun line(values: List<String?>): String = values.joinToString(",") { field(it.orEmpty()) }

    /** What a provider named may begin as a formula would: a spreadsheet is told it is text. */
    private fun field(value: String): String {
        val text = if (value.firstOrNull() in FORMULA_STARTS) "'$value" else value
        return if (text.any { it in QUOTED }) "\"${text.replace("\"", "\"\"")}\"" else text
    }

    private val FORMULA_STARTS = setOf('=', '+', '-', '@')
    private val QUOTED = setOf(',', '"', '\n', '\r')
}
