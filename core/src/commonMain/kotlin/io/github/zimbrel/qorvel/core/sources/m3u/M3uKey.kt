package io.github.zimbrel.qorvel.core.sources.m3u

/** What the stable key of an M3U entry is computed from; never the stream address. */
data class M3uKeyEntry(val tvgId: String?, val name: String, val group: String?)

/**
 * Stable key of an M3U channel:
 * - a `tvg-id` unique in the list → `t:<id>`;
 * - a `tvg-id` shared by several entries (HD/SD variants) → `t:<id>|n:<fingerprint>` for each of them;
 * - no `tvg-id` → `n:<fingerprint>` of the normalized name and group.
 *
 * Identical entries get `#2`, `#3`… in list order; any other key is independent of the order.
 *
 * The key is a durable format: primary key of the `channel` table and reference of the synced
 * overlay. Changing the normalization, the accent table or the hash changes every key without a
 * `tvg-id`, and needs a key migration.
 */
object M3uKey {

    /** FNV-1a 64 of the normalized [name], a NUL separator and the normalized [group], in hex. */
    fun fingerprint(name: String, group: String?): String =
        fnv1a64(normalize(name) + SEPARATOR + normalize(group.orEmpty()))

    /** First pass over a list: the trimmed `tvg-id`s seen at least twice. */
    fun sharedTvgIds(tvgIds: Iterable<String?>): Set<String> {
        val seen = HashSet<String>()
        val shared = HashSet<String>()
        tvgIds.forEach { raw -> cleanTvgId(raw)?.let { if (!seen.add(it)) shared += it } }
        return shared
    }

    /** Both passes over a list held in memory; keys in the order of [entries]. */
    fun assign(entries: List<M3uKeyEntry>): List<String> {
        val assigner = M3uKeyAssigner(sharedTvgIds(entries.map { it.tvgId }))
        return entries.map { assigner.keyFor(it.tvgId, it.name, it.group) }
    }

    internal fun cleanTvgId(raw: String?): String? = raw?.trim()?.takeIf { it.isNotEmpty() }

    /** FNV-1a 64 over the UTF-8 bytes of [text], as 16 lower-case hex digits. */
    internal fun fnv1a64(text: String): String {
        var hash = FNV_OFFSET
        text.encodeToByteArray().forEach { byte ->
            hash = (hash xor (byte.toLong() and 0xFF)) * FNV_PRIME
        }
        return hash.toULong().toString(16).padStart(16, '0')
    }

    /** Locale-invariant lower case, Latin accents folded, whitespace collapsed and trimmed. */
    private fun normalize(text: String): String = buildString {
        var pendingSpace = false
        text.lowercase().forEach { char ->
            if (char.isWhitespace()) {
                pendingSpace = isNotEmpty()
            } else {
                if (pendingSpace) append(' ')
                pendingSpace = false
                append(FOLDS[char] ?: char)
            }
        }
    }

    private const val SEPARATOR = '\u0000'
    private const val FNV_OFFSET = -0x340d631b7bdddcdbL // 0xcbf29ce484222325
    private const val FNV_PRIME = 0x100000001b3L

    /** Part of the key format: never edit without a key migration. */
    private val FOLDS: Map<Char, String> = buildMap {
        fun fold(letters: String, to: String) = letters.forEach { put(it, to) }
        fold("àáâãäåāăą", "a")
        fold("æ", "ae")
        fold("çćĉċč", "c")
        fold("ďđ", "d")
        fold("èéêëēĕėęě", "e")
        fold("ĝğġģ", "g")
        fold("ĥħ", "h")
        fold("ìíîïĩīĭįı", "i")
        fold("ĵ", "j")
        fold("ķ", "k")
        fold("ĺļľŀł", "l")
        fold("ñńņňŉ", "n")
        fold("òóôõöøōŏő", "o")
        fold("œ", "oe")
        fold("ŕŗř", "r")
        fold("śŝşš", "s")
        fold("ß", "ss")
        fold("ţťŧ", "t")
        fold("ùúûüũūŭůűų", "u")
        fold("ŵ", "w")
        fold("ýÿŷ", "y")
        fold("źżž", "z")
    }
}

/**
 * Assigns the keys of one read of a list. [sharedTvgIds] comes from [M3uKey.sharedTvgIds]
 * over the whole list, before the first key: the reader makes that first pass. One assigner per
 * read, never reused.
 *
 * In `<id>`, `%`, `|` and `#` are percent-encoded, so a base key never contains `#` and a `tvg-id`
 * cannot imitate a shared or numbered key. Assumed limit: a variant of a shared `tvg-id` changes key
 * when renamed, and the other variant moves to `t:<id>` when one disappears.
 */
class M3uKeyAssigner(private val sharedTvgIds: Set<String>) {
    private val issued = HashMap<String, Int>()

    fun keyFor(tvgId: String?, name: String, group: String?): String {
        val id = M3uKey.cleanTvgId(tvgId)
        val base = when {
            id == null -> "n:" + M3uKey.fingerprint(name, group)
            id in sharedTvgIds -> "t:" + escape(id) + "|n:" + M3uKey.fingerprint(name, group)
            else -> "t:" + escape(id)
        }
        val count = (issued[base] ?: 0) + 1
        issued[base] = count
        return if (count == 1) base else "$base#$count"
    }

    private fun escape(id: String): String =
        id.replace("%", "%25").replace("|", "%7C").replace("#", "%23")
}
