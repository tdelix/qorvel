package io.github.zimbrel.qorvel.server.sync

import io.ktor.server.plugins.origin
import io.ktor.server.request.header
import io.ktor.server.routing.RoutingCall
import java.net.InetAddress

private const val FORWARDED_FOR = "X-Forwarded-For"
/** A shorter prefix is a good part of the Internet, not the network of a proxy: whoever is in it would choose the address it counts as. */
private const val SHORTEST_PREFIX = 8
private val IPV4 = Regex("^[0-9]{1,3}(\\.[0-9]{1,3}){3}$")
private val IPV6 = Regex("^[0-9A-Fa-f:.]+$")

/**
 * The addresses of the proxies in front of the server, which alone are believed when they say whose request they pass. None by default: a header
 * sent by a visitor who connects directly is then never read. An entry is an address or a range (`172.18.0.0/16`, `fd00::/8`); a name is refused,
 * since nothing here may ask a resolver.
 */
class TrustedProxies private constructor(private val ranges: List<Range>) {
    private class Range(val network: ByteArray, val bits: Int)

    val isEmpty: Boolean get() = ranges.isEmpty()

    fun contains(address: String): Boolean {
        val bytes = literal(address) ?: return false
        return ranges.any { it.network.size == bytes.size && matches(it, bytes) }
    }

    /**
     * The address a request counts as: [peer], the one the connection comes from, unless that is a declared proxy; then the last address of
     * [forwardedFor] (the values of the header, each a list) that is not itself a declared proxy, since each proxy appends the one it saw. What cannot
     * be read leaves [peer]: a wrong address is never made up.
     */
    fun clientOf(peer: String, forwardedFor: List<String>): String {
        val own = text(peer)
        if (ranges.isEmpty() || !contains(peer)) return own
        for (entry in forwardedFor.flatMap { it.split(',') }.map { it.trim() }.reversed()) {
            if (literal(entry) == null) return own
            if (!contains(entry)) return text(entry)
        }
        return own
    }

    private fun matches(range: Range, bytes: ByteArray): Boolean {
        val whole = range.bits / 8
        for (i in 0 until whole) if (range.network[i] != bytes[i]) return false
        val rest = range.bits % 8
        if (rest == 0) return true
        val mask = (0xFF shl (8 - rest)) and 0xFF
        return (range.network[whole].toInt() and mask) == (bytes[whole].toInt() and mask)
    }

    companion object {
        val NONE = TrustedProxies(emptyList())

        fun of(vararg entries: String): TrustedProxies = of(entries.toList())

        fun of(entries: List<String>): TrustedProxies = TrustedProxies(entries.map { entry ->
            val (address, prefix) = entry.trim().let { it.substringBefore('/') to it.substringAfter('/', "").ifEmpty { null } }
            val bytes = requireNotNull(literal(address)) { "not an address of a proxy" }
            val bits = prefix?.let { text -> requireNotNull(text.toIntOrNull()?.takeIf { it in SHORTEST_PREFIX..bytes.size * 8 }) { "not a length of a range" } } ?: (bytes.size * 8)
            Range(bytes, bits)
        })

        /** The entries of a list written `a, b`; none when it is empty or missing. */
        fun parse(list: String?): TrustedProxies = list?.takeIf { it.isNotBlank() }?.let { of(it.split(',')) } ?: NONE

        /** What an address is counted with: itself, and the first 64 bits of an IPv6 one, since a visitor has all those that follow. */
        fun networkOf(address: String): String {
            val bytes = literal(address)?.takeIf { it.size == 16 } ?: return address
            return "${InetAddress.getByAddress(bytes.copyOf(8).copyOf(16)).hostAddress}/64"
        }

        private fun literal(text: String): ByteArray? {
            val plain = text.trim()
            val isWritten = IPV4.matches(plain) || (plain.contains(':') && IPV6.matches(plain))
            return if (isWritten) runCatching { InetAddress.getByName(plain).address }.getOrNull() else null
        }

        /** The one way to write [address]: what is not an address stays as it is. */
        private fun text(address: String): String = literal(address)?.let { InetAddress.getByAddress(it).hostAddress } ?: address
    }
}

/** What the limits count this request with: the address of whoever sends it (see [TrustedProxies]), or its network. */
internal fun RoutingCall.clientAddress(service: SyncService): String =
    TrustedProxies.networkOf(service.proxies.clientOf(request.origin.remoteAddress, request.headers.getAll(FORWARDED_FOR).orEmpty()))
