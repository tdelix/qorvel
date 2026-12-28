package io.github.zimbrel.qorvel.core.sources

import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.sources.stalker.stalkerApiUrls
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamLink
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.hostWithPortIfSpecified
import io.ktor.http.parseUrl

/** Why an entry cannot be used. */
enum class EntryError { MISSING, ADDRESS, MAC, CREDENTIAL_IN_ADDRESS }

/** An entry refused before any request; the message quotes no value. */
class InvalidEntry(val error: EntryError) : Exception("entry refused: $error")

/** An entry ready to be tried: [addresses], in the order to try them, and the [secrets] that open them. */
class ResolvedEntry(
    val addresses: List<SourceAddress>,
    val secrets: SourceSecrets,
    /** The pasted `get.php` link these Xtream credentials come from: also a list, for a provider without the Xtream API. */
    val listUrl: String? = null,
) {
    override fun toString(): String = "ResolvedEntry($secrets)"
}

/** What the user typed to add a source. [toString] names the kind only. */
sealed interface SourceEntry {

    /** Checks what was typed and splits it into addresses and secrets; fails with [InvalidEntry]. */
    fun resolve(): ResolvedEntry

    /** The host the typed address names, without its port, path or credential; null while none reads. Needs no secret. */
    val typedHostName: String?

    /** The address of a list, or a `get.php` link, which [resolve] reads as an Xtream account. */
    class M3u(val url: String) : SourceEntry {
        override fun resolve(): ResolvedEntry {
            val typed = url.typedAddress()
            return xtreamOf(typed) ?: listAt(typed)
        }

        /** As [resolve], but a `get.php` link stays a list. */
        fun resolveAsList(): ResolvedEntry = listAt(url.typedAddress())

        override val typedHostName: String? get() = hostNameOf(url)

        override fun toString(): String = "SourceEntry.M3u"
    }

    /** [server] may also be a pasted `get.php` link, whose credentials then win. */
    class Xtream(val server: String, val username: String, val password: String) : SourceEntry {
        override fun resolve(): ResolvedEntry {
            val typed = server.typedAddress()
            xtreamOf(typed)?.let { return it }
            val address = SourceAddress.parse(typed.trimEnd('/')) ?: throw InvalidEntry(EntryError.ADDRESS)
            return checked(listOf(address), SourceSecrets.Xtream(username.trim().required(), password.trim().required()))
        }

        override val typedHostName: String? get() = hostNameOf(server)

        override fun toString(): String = "SourceEntry.Xtream"
    }

    /** [portal] is the address of the interface or of the API; [serialNumber] may be empty. */
    class Stalker(val portal: String, val mac: String, val serialNumber: String) : SourceEntry {
        override fun resolve(): ResolvedEntry {
            val addresses = stalkerApiUrls(portal.typedAddress()).mapNotNull(SourceAddress::parse)
            if (addresses.isEmpty()) throw InvalidEntry(EntryError.ADDRESS)
            return checked(addresses, SourceSecrets.Stalker(normalizedMac(mac.trim().required()), serialNumber.trim()))
        }

        override val typedHostName: String? get() = hostNameOf(portal)

        override fun toString(): String = "SourceEntry.Stalker"
    }
}

private val SCHEME = Regex("^[A-Za-z][A-Za-z0-9+.-]*://")
private val MAC_DIGITS = Regex("[0-9A-F]{12}")

private fun String.required(): String = ifEmpty { throw InvalidEntry(EntryError.MISSING) }

/** A typed address, its scheme in lower case (TV keyboards capitalize it) and `http` when there is none. */
internal fun String.typedAddress(): String {
    val typed = trim().required()
    val scheme = SCHEME.find(typed)?.value ?: return "http://$typed"
    return scheme.lowercase() + typed.drop(scheme.length)
}

private fun normalizedMac(typed: String): String {
    val digits = typed.uppercase().filterNot { it == ':' || it == '-' }
    if (!MAC_DIGITS.matches(digits)) throw InvalidEntry(EntryError.MAC)
    return digits.chunked(2).joinToString(":")
}

private fun xtreamOf(url: String): ResolvedEntry? {
    val link = XtreamLink.parse(url) ?: return null
    val address = SourceAddress.parse(link.baseUrl) ?: throw InvalidEntry(EntryError.ADDRESS)
    return checked(listOf(address), SourceSecrets.Xtream(link.username, link.password), listUrl = url)
}

/** The host alone is kept in clear: the rest of a list's address is secret whole. */
private fun listAt(url: String): ResolvedEntry =
    ResolvedEntry(listOf(hostOf(url) ?: throw InvalidEntry(EntryError.ADDRESS)), SourceSecrets.M3u(url))

/**
 * What [address] asks for, null for anything but a whole `http` or `https` address. That of a list or of a guide passes here, whoever wrote it: the user, the
 * source that announces it, or another device.
 */
internal fun webAddressOf(address: String): Url? =
    // parseUrl, never Url(): Url()'s failure message quotes the address.
    parseUrl(address)?.takeIf { (it.protocol == URLProtocol.HTTP || it.protocol == URLProtocol.HTTPS) && it.host.isNotEmpty() }

/** The scheme and the host of [url], nothing else of it. */
private fun hostOf(url: String): SourceAddress? = webAddressOf(url)?.let { SourceAddress.parse("${it.protocol.name}://${it.hostWithPortIfSpecified}") }

private fun hostNameOf(typed: String): String? = try {
    hostOf(typed.typedAddress())?.hostName
} catch (_: InvalidEntry) {
    null
}

/** The registry refuses a path that holds a credential: said here by its kind, before any request. */
private fun checked(addresses: List<SourceAddress>, secrets: SourceSecrets, listUrl: String? = null): ResolvedEntry {
    val values = secrets.fields().values
    if (addresses.any { address -> address.segments.any { it in values } }) throw InvalidEntry(EntryError.CREDENTIAL_IN_ADDRESS)
    return ResolvedEntry(addresses, secrets, listUrl)
}
