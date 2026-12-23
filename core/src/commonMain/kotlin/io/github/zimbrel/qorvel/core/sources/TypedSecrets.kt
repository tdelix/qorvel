package io.github.zimbrel.qorvel.core.sources

/**
 * Every value of this entry that must stay out of a journal while it is tried: what was typed (a list address, a password) and what
 * [SourceEntry.resolve] makes of it (the credentials of a pasted `get.php` link, a MAC address in its canonical form). Not the host
 * of a server, which a journal may name.
 */
fun SourceEntry.typedSecrets(): List<String> {
    val typed = when (this) {
        is SourceEntry.M3u -> listOf(url)
        is SourceEntry.Xtream -> listOf(username, password)
        is SourceEntry.Stalker -> listOf(mac, serialNumber)
    }
    val resolved = try {
        resolve().secrets.fields().values
    } catch (_: InvalidEntry) {
        emptyList()
    }
    return (typed + resolved).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
}
