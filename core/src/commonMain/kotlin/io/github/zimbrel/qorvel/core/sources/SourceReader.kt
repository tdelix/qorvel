package io.github.zimbrel.qorvel.core.sources

import io.github.zimbrel.qorvel.core.catchup.ReplayAddress
import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.catchup.ReplayStarts
import kotlinx.coroutines.flow.Flow

/**
 * Reads one provider source: M3U, Xtream or Stalker, all plugged in the same way.
 *
 * An implementation receives its non-secret configuration (host, stream format, network client) at
 * construction, and the vault's secrets on every call: it never keeps them. Session state derived
 * from them (a Stalker token) may stay in memory, never written nor logged.
 */
interface SourceReader {

    /** The provider's categories (groups), in delivery order. */
    suspend fun categories(secrets: SourceSecrets): List<ReadCategory>

    /** The provider's live channels, emitted as they are read: a list may hold 100 000 entries. */
    fun channels(secrets: SourceSecrets): Flow<ReadChannel>

    /** The address to play [stream] now; composed on each call, never stored. */
    suspend fun playbackUrl(stream: StreamRef, secrets: SourceSecrets): String

    /**
     * The address to play [channel] from the past, over [slot]; null when it has no replay there. Composed on
     * each call: it may carry credentials, so it is never stored nor logged. [channel] is whole, its
     * [ReadChannel.catchup] as decrypted, since each type of source builds the address from other fields. [slot] is a whole programme where
     * [replayStarts] tells that one plays from its beginning only.
     */
    suspend fun replayUrl(channel: ReadChannel, slot: ReplaySlot, secrets: SourceSecrets): ReplayAddress?

    /** Where [replayUrl] may start [channel] within a programme, known without a request. */
    fun replayStarts(channel: ReadChannel): ReplayStarts = ReplayStarts.ANYWHERE

    /**
     * What the provider says is on now and next on channel [channelKey] ([ReadChannel.key]), in the order of time: empty when it
     * says nothing, or never does. Null, and nothing lost, when it cannot be asked for now: that would take a session, and only
     * playing a channel or reading the list opens one.
     */
    suspend fun shortGuide(channelKey: String, secrets: SourceSecrets): List<ShortProgramme>? = emptyList()
}
