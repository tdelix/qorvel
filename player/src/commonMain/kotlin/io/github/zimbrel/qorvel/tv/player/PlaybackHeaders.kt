package io.github.zimbrel.qorvel.tv.player

/**
 * The HTTP headers of a stream, from the channel's VLC options: `http-user-agent` and `http-referrer`
 * (`#EXTVLCOPT`, with or without the `vlc:` prefix of the parsed attributes, case ignored). Other options and
 * blank values are left out, and so is a value with a character HTTP refuses: OkHttp would
 * fail the stream with an exception quoting the value, possibly a token, which Media3 logs.
 */
fun playbackHeaders(options: Map<String, String>): Map<String, String> = buildMap {
    options.forEach { (key, value) ->
        val header = HEADERS[key.lowercase().removePrefix(VLC_PREFIX)] ?: return@forEach
        if (value.isNotBlank() && value.all(::isHeaderChar)) put(header, value)
    }
}

// What OkHttp accepts in a header value: printable ASCII and the tab.
private fun isHeaderChar(char: Char): Boolean = char == '\t' || char in ' '..'~'

private const val VLC_PREFIX = "vlc:"

private val HEADERS = mapOf(
    "http-user-agent" to "User-Agent",
    "http-referrer" to "Referer",
)
