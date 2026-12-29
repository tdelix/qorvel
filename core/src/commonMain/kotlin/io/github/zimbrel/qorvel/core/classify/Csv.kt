package io.github.zimbrel.qorvel.core.classify

/** Comma-separated values as RFC 4180 writes them: a field with a comma, a quote or a line break is quoted, quotes doubled. */
internal object Csv {
    /** The records of [text], header included; a blank line is no record. */
    fun records(text: String): List<List<String>> {
        val records = ArrayList<List<String>>()
        var fields = ArrayList<String>()
        val field = StringBuilder()
        var quoted = false
        var index = 0
        fun endRecord() {
            fields.add(field.toString())
            field.clear()
            if (fields.size > 1 || fields[0].isNotEmpty()) records.add(fields)
            fields = ArrayList()
        }
        while (index < text.length) {
            val char = text[index]
            when {
                quoted && char == '"' && text.getOrNull(index + 1) == '"' -> { field.append('"'); index++ }
                char == '"' && (quoted || field.isEmpty()) -> quoted = !quoted
                quoted -> field.append(char)
                char == ',' -> { fields.add(field.toString()); field.clear() }
                char == '\n' -> endRecord()
                char == '\r' -> Unit
                else -> field.append(char)
            }
            index++
        }
        if (field.isNotEmpty() || fields.isNotEmpty()) endRecord()
        return records
    }

    /** One record and its line break. */
    fun line(fields: List<String>): String = fields.joinToString(",", postfix = "\n") { field ->
        if (field.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"${field.replace("\"", "\"\"")}\"" else field
    }
}
