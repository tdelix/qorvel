package io.github.zimbrel.qorvel.tv.logo

import io.github.zimbrel.qorvel.core.db.ChannelLimits
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okio.ByteString.Companion.encodeUtf8

/**
 * The logo of a channel, or the poster of a movie, as its list gives it. A panel may serve it under the account of the user: [address] is for the
 * request only, [toString] and [key] do not show it.
 */
class Logo private constructor(internal val address: String) {

    /** Names the logo in the caches. */
    internal val key: String by lazy(LazyThreadSafetyMode.PUBLICATION) { address.encodeUtf8().sha256().hex() }

    /** Host and port, as the requests are paced: a server gives one picture at a time. */
    internal val server: String by lazy(LazyThreadSafetyMode.PUBLICATION) { address.toHttpUrl().run { "$host:$port" } }

    override fun equals(other: Any?): Boolean = other is Logo && other.address == address

    override fun hashCode(): Int = address.hashCode()

    override fun toString(): String = "Logo"

    companion object {
        /** The colon of a port has digits after it. */
        private val SCHEME = Regex("^[A-Za-z][A-Za-z0-9+.-]*:(?![0-9])")

        /** Null for anything but a web address: a list must not have the app open a file of the device. */
        fun of(address: String?): Logo? = address?.toHttpUrlOrNull()?.let { Logo(it.toString()) }

        /**
         * As [of], for an address a user typed: `http` stands for a missing scheme, as for a source. Null also without
         * anything after the host, where no image is, and for an address too long to be kept.
         */
        fun typed(text: String): Logo? {
            val typed = text.trim()
            if (typed.startsWith("/")) return null
            val hasScheme = SCHEME.containsMatchIn(typed)
            val url = (if (hasScheme) typed else "http://$typed").toHttpUrlOrNull() ?: return null
            // Without a scheme, an empty first segment is what follows one typed without its colon.
            val hasPath = if (hasScheme) url.pathSegments.any(String::isNotEmpty) else url.pathSegments.first().isNotEmpty()
            return url.takeIf { hasPath || it.encodedPath == "/" && it.query != null }?.toString()
                ?.takeIf { it.length <= ChannelLimits.MAX_ADDRESS_LENGTH }?.let(::Logo)
        }
    }
}
