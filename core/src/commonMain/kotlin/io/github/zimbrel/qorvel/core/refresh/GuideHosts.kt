package io.github.zimbrel.qorvel.core.refresh

import io.github.zimbrel.qorvel.core.db.ChannelStore
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.GuideStore
import io.github.zimbrel.qorvel.core.db.Source
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.db.guideHostOf
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.net.Online
import io.github.zimbrel.qorvel.core.net.unlessLedTo
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Which guides come from elsewhere than every source: they take no connection of an account, and may come beside what plays
 * whatever the account allows. In doubt, a guide is taken to come from a source.
 *
 * @param settings where the guides that a redirect led to a source are kept: they are known without another request.
 */
class GuideHosts(
    private val guides: GuideStore,
    private val sources: SourceRegistry,
    private val channels: ChannelStore,
    private val settings: DeviceSettingStore,
    private val ioContext: CoroutineContext,
) {
    /** Whether guide [guideId] is known to come from none of the sources, nor of their channels. */
    suspend fun isApart(guideId: String): Boolean = hostsApart(guideId) != null

    /**
     * Runs [import] for guide [guideId] when it [isApart], its downloads within what [import] is given: false when it is not, or once a redirect
     * leads it to a source, which is asked for nothing.
     */
    suspend fun importApart(guideId: String, import: suspend (Online) -> Unit): Boolean {
        val hosts = hostsApart(guideId) ?: return false
        try {
            import { ask -> if (!unlessLedTo({ to -> to.user != null || mayCarryAnAccount(to.toString()) || hosts.any { maySharePanel(to.host, it) } }, ask)) throw LedToASource() }
        } catch (_: LedToASource) {
            guides.get(guideId)?.host?.let { note(guideId, it) }
            return false
        }
        return true
    }

    /**
     * Whether guide [guideId] may be asked of the provider of one of the sources [ids], whether it is linked to them or not. In doubt, it may: an address
     * that names an account is that of any of them, unless its host is known to be that of another source.
     */
    suspend fun mayBeOf(guideId: String, ids: Set<String>): Boolean {
        val guide = guides.get(guideId) ?: return true
        val host = guide.host ?: return true
        if (withContext(ioContext) { led()[guideId] } == host) return true
        val (asked, others) = sources.all().partition { it.id in ids }
        if (mayCarryAnAccount(guide.url ?: return true) && others.none { other -> hostsOf(other)?.any { isSameHost(it, host) } == true }) return true
        // What is read at once goes first.
        return asked.any { source -> addressOf(source)?.any { maySharePanel(host, it) } ?: true } ||
            asked.any { source -> hostsOf(source)?.any { maySharePanel(host, it) } ?: true }
    }

    /** All the hosts known of [source], those of its channels included; null when they cannot be told. */
    private suspend fun hostsOf(source: Source): Set<String>? {
        val own = addressOf(source) ?: return null
        return if (source.type == SourceType.M3U) streamHosts(source)?.let { own + it } else own
    }

    /** The hosts of every source, null unless guide [guideId] is known to come from none of them: an account may be used by a guide of another one. */
    private suspend fun hostsApart(guideId: String): Set<String>? {
        val guide = guides.get(guideId) ?: return null
        val host = guide.host ?: return null
        if (mayCarryAnAccount(guide.url ?: return null)) return null
        if (guides.sourcesUsing(guideId).isEmpty() || withContext(ioContext) { led()[guideId] } == host) return null
        val all = sources.all()
        val hosts = HashSet<String>()
        // What is read at once goes first.
        for (source in all) hosts += addressOf(source) ?: return null
        if (hosts.any { maySharePanel(host, it) }) return null
        // A list may be anywhere: its channels tell the provider.
        for (source in all.filter { it.type == SourceType.M3U }) {
            val streamed = streamHosts(source) ?: return null
            if (streamed.any { maySharePanel(host, it) }) return null
            hosts += streamed
        }
        return hosts
    }

    /** The hosts [source] itself is at, none for a list kept as a file; null when that cannot be told. */
    private suspend fun addressOf(source: Source): Set<String>? {
        if (source.type != SourceType.M3U) return source.host?.let(::setOf)
        val list = when (val secrets = sources.open(source.id)?.secrets) {
            is SourceSecrets.M3u -> guideHostOf(secrets.listUrl) ?: return null
            is SourceSecrets.ListFile -> null
            else -> return null
        }
        return setOfNotNull(list, source.host)
    }

    private class Streamed(val importedAt: Long, val hosts: Set<String>)

    /** Where the channels of each source were streamed from at its last import: every address of a list is decrypted to know it. */
    private val streamed = HashMap<String, Streamed>()
    private val reading = Mutex()

    private suspend fun streamHosts(source: Source): Set<String>? = reading.withLock {
        val importedAt = source.last_refreshed_at ?: return null
        streamed[source.id]?.takeIf { it.importedAt == importedAt }?.hosts
            ?: channels.streamHosts(source.id)?.ifEmpty { null }?.also { streamed[source.id] = Streamed(importedAt, it) }
    }

    private suspend fun note(guideId: String, host: String) {
        val known = guides.all().map { it.id }.toSet()
        withContext(ioContext) { settings.put(LED, (led() + (guideId to host)).filterKeys { it in known }.entries.joinToString(" ") { "${it.key}=${it.value}" }) }
    }

    /** The host of the address each had as a redirect led it to a source. */
    private fun led(): Map<String, String> =
        settings.get(LED).orEmpty().split(' ').filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }

    private class LedToASource : CancellationException("led to a source")

    private companion object {
        const val LED = "guides_led_to_a_source"
    }
}

/** Whether [address] is written as that of an account, by its file or by what it asks for, however it is encoded. */
internal fun mayCarryAnAccount(address: String): Boolean {
    var plain = address.lowercase()
    // One address may be given in another.
    repeat(MOST_ENCODINGS) { plain = ESCAPE.replace(plain) { it.groupValues[1].toInt(HEX).toChar().toString() }.lowercase() }
    return ACCOUNT_MARKS.any { it in plain }
}

private val ACCOUNT_MARKS = listOf("xmltv.php", "username=", "password=")
private val ESCAPE = Regex("%([0-9a-f]{2})")
private const val HEX = 16
private const val MOST_ENCODINGS = 3

/** Whether [one] and [other] may be of one provider: the same host, whatever the port, two of one domain, or a name and a number, which nothing tells apart. */
internal fun maySharePanel(one: String, other: String): Boolean {
    val (a, b) = listOf(one, other).map { it.lowercase().withoutPort().trimEnd('.') }
    if (a == b || a.isNumeric() != b.isNumeric()) return true
    return !a.isNumeric() && a.domain() == b.domain()
}

/** Whether both are written as one host, whatever the port. */
private fun isSameHost(one: String, other: String) = listOf(one, other).map { it.lowercase().withoutPort().trimEnd('.') }.let { (a, b) -> a == b }

/** The host as it is kept has the port the user gave; that of a request has none. */
private fun String.withoutPort() = when {
    startsWith('[') -> substringBefore(']').drop(1)
    count { it == ':' } == 1 -> substringBefore(':')
    else -> this
}

private fun String.isNumeric() = ':' in this || all { it.isDigit() || it == '.' }

/** Its last two names: too wide for some countries, which only has a guide wait. */
private fun String.domain() = split('.').takeLast(2)
