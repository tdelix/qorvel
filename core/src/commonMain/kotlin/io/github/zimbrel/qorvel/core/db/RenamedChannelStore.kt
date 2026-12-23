package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.refresh.ComparedChannel
import io.github.zimbrel.qorvel.core.refresh.RenamedChannel
import io.github.zimbrel.qorvel.core.refresh.RenamedChannelFinder
import io.github.zimbrel.qorvel.core.secret.SecretVault
import io.github.zimbrel.qorvel.core.secret.decryptOrNull
import io.github.zimbrel.qorvel.core.sources.comparableStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/**
 * Tells what the channels a source lost probably became in its list, as a provider that renames a channel without an identifier
 * gives another one. Nothing is written: whether to take the one for the other is to be asked.
 *
 * Nothing is proposed across a change of the address or of the secrets of the source ([ChannelTurnover]).
 *
 * Addresses are long to decrypt: [maxDecrypted] at most are read of the channels that are gone, as many of the new ones, the last
 * ones first, and as many of the others. Beyond, a channel is found by its name or its logo.
 */
class RenamedChannelStore(
    private val database: QorvelDatabase,
    private val vault: SecretVault,
    private val ioContext: CoroutineContext,
    private val maxDecrypted: Int = 5_000,
) {
    private val channels = database.channelQueries
    private val appeared = database.channelAppearedQueries
    private val turnover = ChannelTurnover(database)
    private val finder by lazy { RenamedChannelFinder() }

    /** [logo] only tells its logo from the others, as long as the key of the vault stays. */
    private class Read(val key: String, val name: String, val group: String?, val tvgId: String?, val logo: String?, val stream: String?)

    /**
     * The pairs found in [sourceId], the surest first; it takes a while on a list whose every channel changed. They hold until its
     * next refresh.
     *
     * @param refused the keys of those that are known not to be the same channel, by that of the one that is gone.
     */
    suspend fun find(sourceId: String, refused: Map<String, Set<String>> = emptyMap()): List<RenamedChannel> = withContext(ioContext) {
        val (gone, new) = database.transactionWithResult {
            // The list in place is that of the former address until the next refresh.
            val isFormer = channels.selectIsFormer(sourceId).executeAsOneOrNull() == true
            val new = if (isFormer) emptyList() else appeared.selectToCompare(sourceId, ::Read).executeAsList()
            val gone = if (new.isEmpty()) emptyList() else channels.selectGone(sourceId, turnover.comparedSince(sourceId) ?: 0L, ::Read).executeAsList()
            gone to new
        }
        if (gone.isEmpty()) return@withContext emptyList()
        val logos = ownLogos(sourceId, gone, new)
        val streams = ownStreams(sourceId, gone.map { it.key }, new.map { it.key })
        fun compared(all: List<Read>) = all.map {
            ComparedChannel(it.key, it.name, it.group, it.tvgId, it.logo?.takeIf(logos::contains), it.stream ?: streams[it.key])
        }
        finder.find(compared(gone), compared(new), refused)
    }

    /** The logos a channel that is gone shares with a new one, and with no other of the list. */
    private suspend fun ownLogos(sourceId: String, gone: List<Read>, new: List<Read>): Set<String> {
        val shared = gone.mapNotNullTo(HashSet()) { it.logo }.apply { retainAll(new.mapNotNullTo(HashSet()) { it.logo }) }
        if (shared.isEmpty()) return emptySet()
        currentCoroutineContext().ensureActive()
        val times = HashMap<String, Int>()
        channels.selectLogos(sourceId).executeAsList().forEach { logo ->
            if (logo in shared) times[logo] = (times[logo] ?: 0) + 1
        }
        return shared.filterTo(HashSet()) { times[it] == 1 }
    }

    /**
     * The streams of the channels [gone] and [new] that have one in common, unless a channel that stayed has it too: that of a channel
     * that is off the air, or one whose address tells no channel from another once its token is left out.
     */
    private suspend fun ownStreams(sourceId: String, gone: List<String>, new: List<String>): Map<String, String> {
        val streams = streams(sourceId, gone.take(maxDecrypted) + new.take(maxDecrypted))
        val shared = gone.mapNotNullTo(HashSet()) { streams[it] }.apply { retainAll(new.mapNotNullTo(HashSet()) { streams[it] }) }
        if (shared.isEmpty()) return emptyMap()
        val stayed = channels.selectEncrypted(sourceId).executeAsList() - new.toSet()
        // Taken all along the list: what many have shows among some of them.
        val some = stayed.filterIndexed { index, _ -> index % (stayed.size / maxDecrypted + 1) == 0 }
        shared -= streams(sourceId, some).values.toSet()
        return streams.filterValues { it in shared }
    }

    /** What tells the stream of each of these channels that has an encrypted address; those under a former key of the vault have none. */
    private suspend fun streams(sourceId: String, keys: List<String>): Map<String, String> = buildMap {
        for (some in keys.chunked(KEYS_AT_ONCE)) {
            for ((key, cipher) in channels.selectStreamCiphers(sourceId, some).executeAsList()) {
                cipher?.let { vault.decryptOrNull(it) }?.let(::comparableStream)?.let { put(key, it) }
            }
        }
    }

    private companion object {
        /** SQLite takes 999 parameters at most on old versions of Android. */
        const val KEYS_AT_ONCE = 500
    }
}
