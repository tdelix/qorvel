package io.github.zimbrel.qorvel.core.sources.xtream

import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.appendPathSegments
import io.ktor.http.parseUrl

/**
 * An Xtream account read from a pasted `get.php?username=…&password=…` link: the provider's
 * [baseUrl] (scheme, host, port, path prefix) and its credentials, which go to the vault.
 * [toString] names the host only.
 */
class XtreamLink(val baseUrl: String, val username: String, val password: String) {

    // The host only: a path prefix or a port may identify the account on the panel.
    override fun toString(): String = "XtreamLink(host=${parseUrl(baseUrl)?.host})"

    companion object {
        private const val SCRIPT = "get.php"

        /**
         * The Xtream account of [text] when it is an `http` or `https` link to `get.php` carrying a
         * non-empty `username` and `password`, in any order; null for anything else, an ordinary M3U
         * address included. Never throws: a parser's message would quote the link.
         */
        fun parse(text: String): XtreamLink? {
            // parseUrl, never Url(): it refuses a link without a scheme instead of guessing
            // `http://localhost/…`, and returns null where Url() throws a message quoting the link.
            val url = parseUrl(text.trim()) ?: return null
            if (url.protocol != URLProtocol.HTTP && url.protocol != URLProtocol.HTTPS) return null
            val segments = url.segments
            if (!segments.lastOrNull().equals(SCRIPT, ignoreCase = true)) return null
            // Decoded like PHP's $_GET on the panel, `+` as a space included.
            val username = url.parameters["username"]?.takeIf { it.isNotEmpty() } ?: return null
            val password = url.parameters["password"]?.takeIf { it.isNotEmpty() } ?: return null
            return XtreamLink(baseUrl(url, segments.dropLast(1)), username, password)
        }

        private fun baseUrl(url: Url, prefix: List<String>): String =
            URLBuilder(url.protocol, url.host, url.specifiedPort).appendPathSegments(prefix, encodeSlash = true).buildString()
    }
}
