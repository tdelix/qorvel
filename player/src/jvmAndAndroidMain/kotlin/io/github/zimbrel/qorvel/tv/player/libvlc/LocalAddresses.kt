package io.github.zimbrel.qorvel.tv.player.libvlc

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.IOException

/**
 * The local paths, all under [prefix], of what one stream names: [item] itself, its playlists, their segments, their keys. A live names new
 * ones for as long as it is watched. What the last version of a playlist names is kept, as is each playlist; of the rest, the last ones only,
 * for a player that is a little late.
 */
internal class LocalAddresses(private val prefix: String, item: HttpUrl) {
    /** An address in short, as there may be tens of thousands; [uses] counts the playlists that name it, or that it is. */
    private class Named(val address: String, val path: String) {
        var uses = 0
    }

    private val byAddress = HashMap<String, Named>()
    private val byPath = HashMap<String, Named>()
    private var count = 0

    /** What each playlist named last, the one read longest ago first. */
    private val playlists = LinkedHashMap<Named, Set<Named>>()

    /** What no playlist names any more, the one left longest ago first. */
    private val former = LinkedHashSet<Named>()

    private val item = named(item).also(::use)

    val itemPath: String get() = item.path

    @Synchronized
    fun addressAt(path: String): HttpUrl? = byPath[path]?.address?.toHttpUrl()

    /** [playlist], asked at [asked] and read at [base], with every address it names replaced by its own under [origin]. */
    @Synchronized
    fun localPlaylist(playlist: String, asked: HttpUrl, base: HttpUrl, origin: String): String {
        val names = LinkedHashSet<Named>()
        val local = withLocalAddresses(playlist, base) { address ->
            if (names.size == MOST_NAMED) throw UnreadableException()
            origin + (address?.let(::named)?.also(names::add)?.path ?: "${prefix}none")
        }
        keep(named(asked), names)
        return local
    }

    /** The same one for an address each time: libVLC tells by it the segments it has. The extension helps it tell what it reads. */
    private fun named(address: HttpUrl): Named = byAddress.getOrPut(address.toString()) {
        val extension = address.pathSegments.last().substringAfterLast('.', "").takeIf(EXTENSION::matches)
        Named(address.toString(), "$prefix${count++}${extension?.let { ".$it" }.orEmpty()}").also { byPath[it.path] = it }
    }

    private fun keep(playlist: Named, names: Set<Named>) {
        val before = playlists.remove(playlist)
        playlists[playlist] = names
        if (before == null) use(playlist)
        names.forEach(::use)
        before?.forEach(::leave)
        while (playlists.size > MOST_PLAYLISTS || playlists.values.sumOf { it.size } > MOST_KEPT) {
            val oldest = playlists.keys.firstOrNull { it !== item && it !== playlist } ?: break
            playlists.remove(oldest)?.forEach(::leave)
            leave(oldest)
        }
        while (former.size > MOST_FORMER) {
            val gone = former.first()
            former -= gone
            byAddress -= gone.address
            byPath -= gone.path
        }
    }

    private fun use(named: Named) {
        if (named.uses++ == 0) former -= named
    }

    private fun leave(named: Named) {
        if (--named.uses == 0) former += named
    }

    private companion object {
        /** By one playlist: more than a day cut in segments of two seconds. */
        const val MOST_NAMED = 50_000

        /** By all of them, which leaves room for two of the longest. */
        const val MOST_KEPT = 2 * MOST_NAMED
        const val MOST_PLAYLISTS = 100
        const val MOST_FORMER = 10_000
        val EXTENSION = Regex("[A-Za-z0-9]{1,5}")
    }
}

/** Neither a stream nor an HLS playlist, or one too long to be held. */
internal class UnreadableException : IOException("not a stream")

/**
 * [playlist], read at [base], with every address it names replaced by [local], given null for one that is not over HTTP. A `data:` address
 * is left: it holds what it names. The lines end where libVLC ends them, at a carriage return alone too.
 */
internal fun withLocalAddresses(playlist: String, base: HttpUrl, local: (HttpUrl?) -> String): String =
    playlist.split("\r\n", "\n", "\r").joinToString("\n") { raw ->
        val line = raw.trim()
        when {
            // Its length and its title: no address, whatever the title says.
            line.isEmpty() || line.startsWith("#EXTINF:") -> line
            line.startsWith("#") -> withLocalAttributes(line) { local(base.resolve(it)) }
            line.isData() -> line
            else -> local(base.resolve(line))
        }
    }

private fun String.isData() = startsWith("data:", ignoreCase = true)

/**
 * [tag] with the address of each `URI` replaced by [local]. Its attributes are read as libVLC does, more loosely than the standard: a value
 * needs no quotes, nothing has to part it from the next name, and what cannot be in a name is skipped.
 */
private fun withLocalAttributes(tag: String, local: (String) -> String): String = buildString {
    var at = tag.indexOf(':') + 1
    if (at == 0) at = tag.length
    var copied = 0
    while (at < tag.length) {
        val equals = tag.indexOf('=', at).takeIf { it >= 0 } ?: break
        val name = tag.substring(at, equals).filter { it in 'A'..'Z' || it == '-' }
        val start = equals + 1
        at = start
        var isQuoted = false
        val value = StringBuilder()
        while (at < tag.length && (isQuoted || tag[at] != ',')) {
            val char = tag[at++]
            if (char == '"') {
                isQuoted = !isQuoted
                if (!isQuoted) break
            } else if (char == '\\' && isQuoted) {
                if (at < tag.length) value.append(tag[at++])
            } else {
                value.append(char)
            }
        }
        val address = value.trim().toString()
        if (name != "URI" || address.isEmpty() || address.isData()) continue
        append(tag, copied, start).append('"').append(local(address)).append('"')
        copied = at
    }
    append(tag, copied, tag.length)
}
