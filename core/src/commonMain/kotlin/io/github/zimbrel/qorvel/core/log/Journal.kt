package io.github.zimbrel.qorvel.core.log

import io.github.zimbrel.qorvel.core.secret.SecretRedactor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlin.time.Clock

/**
 * The app's journal: the last [CAPACITY] lines it wrote, kept in memory (a crash report takes them), none of them kept once the
 * process ends.
 *
 * What goes in a line is the host and the id of a channel, never an address. Three nets stand between a message and the journal, in
 * this order, whatever the caller took care of:
 * - the values of the vault, and those being tried, are masked by [SecretRedactor], in their percent-encoded forms too;
 * - an address of a stream or of a list is cut down to its scheme, its host and its port (no credential, path or query), and an
 *   address written percent-encoded is replaced whole;
 * - a line is one line, at most [MAX_LINE] characters.
 *
 * @param secrets the values of the vault ([io.github.zimbrel.qorvel.core.secret.SecretVault.knownValues]), read at each line.
 */
class Journal(secrets: () -> Collection<String>, private val clock: Clock) {

    private val tried = MutableStateFlow<List<Collection<String>>>(emptyList())
    private val redactor = SecretRedactor { secrets() + tried.value.flatten() }
    private val kept = MutableStateFlow<List<String>>(emptyList())

    /** Writes a line about [tag] (a short name of the part of the app). */
    fun add(tag: String, message: String) {
        val line = "${clock.now()} ${tag.filter { it.isLetterOrDigit() || it == '_' || it == '-' }.take(MAX_TAG)} ${clean(message)}"
        kept.update { (it + line).takeLast(CAPACITY) }
    }

    /** The lines written, the oldest first. */
    fun lines(): List<String> = kept.value

    /**
     * Runs [block] with the [values] it tries known as secrets: a credential is not in the vault until it is stored, and the
     * connection that proves it comes before.
     */
    suspend fun <T> trying(values: Collection<String>, block: suspend () -> T): T {
        tried.update { it + listOf(values) }
        try {
            return block()
        } finally {
            tried.update { current -> current.toMutableList().also { it.remove(values) } }
        }
    }

    /** [text] as the journal would keep it, one line. */
    fun clean(text: String): String {
        val masked = redactor.redact(text)
        val noAddress = ENCODED_ADDRESS.replace(ADDRESS.replace(masked) { hostOf(it.value) }, ENCODED_PLACEHOLDER)
        val oneLine = noAddress.map { if (it.isISOControl() || it == ' ' || it == ' ') ' ' else it }.joinToString("")
        return if (oneLine.length <= MAX_LINE) oneLine else oneLine.take(MAX_LINE - 1) + "…"
    }

    private fun hostOf(address: String): String {
        val scheme = address.substringBefore("://")
        val authority = address.substringAfter("://").takeWhile { it != '/' && it != '?' && it != '#' }.substringAfterLast('@')
        return if (authority.isEmpty()) ADDRESS_PLACEHOLDER else "$scheme://$authority"
    }

    companion object {
        const val CAPACITY = 200
        const val MAX_LINE = 300
        private const val MAX_TAG = 24
        private const val ADDRESS_PLACEHOLDER = "<address>"
        private const val ENCODED_PLACEHOLDER = "<address>"
        private val ADDRESS = Regex("""[A-Za-z][A-Za-z0-9+.\-]*://[^\s"'<>]*""")
        private val ENCODED_ADDRESS = Regex("""[^\s"'<>]*%3[Aa]%2[Ff]%2[Ff][^\s"'<>]*""")
    }
}
