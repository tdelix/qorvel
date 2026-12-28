package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.model.SourceAddress

// What a device refuses of what another one, or a backup, writes: it could not keep it in its tables, or would open something else than what was meant. The app
// refuses the same as it writes there. Whoever has no table looks at it here, and leaves the same records out.

/** The version of these rules: one more each time that they take something they refused. What was refused before is then to be looked at again. */
const val RECORD_RULES = 1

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

/** The addresses that a guide may be kept at. All of them are ones for the app, which reads them with its network library: this has none, and takes no other. */
object GuideAddresses {
    const val MAX_LENGTH: Int = 8 * 1024
    private const val MAX_PORT = 65_535

    private val START = Regex("[hH][tT][tT][pP][sS]?://(?:[^/?#@\\\\\\s]*@)?(?:[^/?#@:%\\[\\]\\\\\\s]+|\\[[0-9A-Fa-f:.]+\\])(?::([0-9]{1,5}))?(?=[/?#]|$)")
    private val BAD_ESCAPE = Regex("%(?![0-9A-Fa-f]{2})")

    fun isOne(address: String): Boolean {
        if (address.length > MAX_LENGTH || BAD_ESCAPE.containsMatchIn(address)) return false
        val start = START.find(address)?.takeIf { it.range.first == 0 } ?: return false
        val port = start.groupValues[1]
        return port.isEmpty() || port.toInt() in 1..MAX_PORT
    }
}
