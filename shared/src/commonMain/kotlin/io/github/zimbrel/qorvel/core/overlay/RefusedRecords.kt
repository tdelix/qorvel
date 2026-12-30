package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.model.SourceAddress

// What a device refuses of what another one, or a backup, writes: it could not keep it in its tables, or would open something else than what was meant. The app
// refuses the same as it writes there. Whoever has no table looks at it here, and leaves the same records out.

/** The version of these rules: one more each time that they take something they refused. What was refused before is then to be looked at again. */
const val RECORD_RULES = 2

/** Those of [recordIds] that hold here, with all that is said of them, what no device can keep. */
fun OverlayState.refused(recordIds: Collection<String>): Set<String> = recordIds.filterTo(LinkedHashSet()) { recordId ->
    val fields = fieldsOf(recordId)
    fields.isNotEmpty() && when (OverlayRecord.decode(recordId)) {
        // Nothing is made of one that is not whole yet.
        is SharedRecord.Source -> SourceContent.of(fields)?.access?.let { !isAddress(it) } == true
        is SharedRecord.Profile -> ProfileContent.of(fields)?.pin?.let { !isDigest(it) } == true
        // Even before the rest of the guide came.
        is SharedRecord.Guide -> (fields[GUIDE_URL]?.value as? OverlayValue.Text)?.let { !GuideAddresses.isOne(it.value) } == true
        else -> false
    }
}

private fun isAddress(access: SourceAccess): Boolean = access.host == null || try {
    SourceAddress(access.host, access.scheme, access.basePath)
    true
} catch (_: IllegalArgumentException) {
    false
}

private val HEXADECIMAL = Regex("([0-9a-f]{2})+")

private fun isDigest(pin: PinDigest) = HEXADECIMAL.matches(pin.hash) && HEXADECIMAL.matches(pin.salt)

/**
 * The addresses that a guide may be kept at: those that the app reads with its network library, which this has not. It takes the same ones, however odd: an address that a device keeps and that
 * another one refuses would have everything that the first one tells refused.
 */
object GuideAddresses {
    const val MAX_LENGTH: Int = 8 * 1024
    private const val MAX_PORT = 65_535
    private const val ENDS = "/\\?#"

    private val SCHEME = Regex("[hH][tT][tT][pP][sS]?:")
    private val BAD_ESCAPE = Regex("%(?![0-9A-Fa-f]{2})")

    fun isOne(address: String): Boolean {
        if (address.length > MAX_LENGTH) return false
        val text = address.trim()
        // Without any, it is taken for http.
        var at = SCHEME.find(text)?.takeIf { it.range.first == 0 }?.value?.length ?: 0
        val slashes = text.drop(at).takeWhile { it == '/' }.length
        if (slashes < 2) return false
        at += slashes
        var (user, password) = listOf("", "")
        while (true) {
            val end = text.indexOfAny(charArrayOf('@', *ENDS.toCharArray()), at).let { if (it < 0) text.length else it }
            val part = text.substring(at, end)
            at = end
            val colon = colonIn(part)
            // Each @ starts the host again: the last user counts, and the last password.
            if (end < text.length && text[end] == '@') {
                user = if (colon < 0) part else part.substring(0, colon)
                if (colon >= 0) password = part.substring(colon + 1)
                at++
                continue
            }
            if (!isHost(if (colon < 0) part else part.substring(0, colon)) || colon >= 0 && !isPort(part.substring(colon + 1))) return false
            break
        }
        // A path is kept as it is written, and a parameter without a name is left out; all the rest is decoded.
        val rest = text.substring(at).dropWhile { it != '?' && it != '#' }
        val named = rest.substringBefore('#').drop(1).split('&').filterNot { '=' in it && it.substringBefore('=').isBlank() }
        return (named + listOf(user, password, rest.substringAfter('#', ""))).none { BAD_ESCAPE.containsMatchIn(it) }
    }

    private fun isHost(host: String) = host.isNotEmpty() && host.none { it.isWhitespace() }

    private fun isPort(port: String) = port.isEmpty() || port.toIntOrNull()?.let { it in 0..MAX_PORT } == true

    /** Where the port starts: at the first colon that is not between brackets. */
    private fun colonIn(part: String): Int {
        var isWithin = false
        part.forEachIndexed { index, char ->
            when (char) {
                '[' -> isWithin = true
                ']' -> isWithin = false
                ':' -> if (!isWithin) return index
            }
        }
        return -1
    }
}
