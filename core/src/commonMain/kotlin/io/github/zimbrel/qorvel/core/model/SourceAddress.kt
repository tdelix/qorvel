package io.github.zimbrel.qorvel.core.model

/**
 * Where a source lives, without any credential: [scheme] (`http` or `https`), [host] (name or IP
 * address, with an optional port) and [basePath], empty or made of plain segments (an Xtream prefix such
 * as `/panel`, the API path of a Stalker portal).
 *
 * Anything else fails with [IllegalArgumentException]: a user, a query or an encoded segment may carry a
 * credential, which belongs in the vault. The messages never quote the value.
 */
data class SourceAddress(val host: String, val scheme: String = HTTP, val basePath: String = "") {

    init {
        require(scheme == HTTP || scheme == HTTPS) { "scheme must be http or https" }
        require(isHost(host)) { "host must be a bare host name or IP address, with an optional port" }
        require(basePath.isEmpty() || BASE_PATH.matches(basePath) && segments.none { it == "." || it == ".." }) {
            "base path must be plain segments"
        }
    }

    /** The segments of [basePath], none when it is empty. */
    val segments: List<String> get() = if (basePath.isEmpty()) emptyList() else basePath.drop(1).split('/')

    /** The whole address, without a trailing slash: what the Xtream and Stalker readers are given. */
    val url: String get() = "$scheme://$host$basePath"

    /** [host] without its port. */
    val hostName: String get() = hostNameOf(host)

    // The host only: a path prefix or a port may identify the account on the panel.
    override fun toString(): String = "SourceAddress(host=$hostName)"

    companion object {
        /** [host] as it may show, without its port. */
        fun hostNameOf(host: String): String = host.replace(PORT, "")

        private const val HTTP = "http"
        private const val HTTPS = "https"
        private const val MAX_PORT = 65_535

        private val PORT = Regex(":[0-9]{1,5}$")

        // Labels are never empty. The bracketed IPv6 literal holds two colons and a digit at least.
        // Every bracket is escaped: the regular expressions of Android read a bare one otherwise than the JVM.
        private const val NAME = "[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)*"
        private const val IPV6 = "\\[(?=[^\\]]*:[^\\]]*:)(?=[^\\]]*[0-9A-Fa-f])[0-9A-Fa-f:.]+\\]"
        private val HOST = Regex("(?:$NAME|$IPV6)(?::([0-9]{1,5}))?")
        private val BASE_PATH = Regex("(/[A-Za-z0-9._~-]+)+")
        private val URL = Regex("(https?)://([^/]*)(/.*)?")

        private fun isHost(text: String): Boolean {
            val port = (HOST.matchEntire(text) ?: return false).groupValues.last()
            return port.isEmpty() || port.toInt() in 1..MAX_PORT
        }

        /** The address written [url], as [SourceAddress.url] gives it; null when it holds anything else. */
        fun parse(url: String): SourceAddress? {
            val (scheme, host, basePath) = (URL.matchEntire(url) ?: return null).destructured
            return try {
                SourceAddress(host, scheme, basePath)
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }
}
