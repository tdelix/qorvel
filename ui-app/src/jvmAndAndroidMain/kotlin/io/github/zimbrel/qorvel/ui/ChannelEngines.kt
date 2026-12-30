package io.github.zimbrel.qorvel.ui

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.core.device.EngineChoiceStore
import io.github.zimbrel.qorvel.core.device.ofLine
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.player.libvlc.isBehindProxy
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * What reads each channel on this device, as the viewer chose it: a setting of the device, the same in every profile, and no change of the list.
 * A choice is for all the qualities of a line.
 *
 * @param qualitiesOf the qualities of the line of a channel, in the list of the profile in use; empty for one alone.
 */
class ChannelEngines(
    private val settings: suspend () -> DeviceSettingStore,
    private val ioDispatcher: CoroutineDispatcher,
    private val warn: (String) -> Unit,
    private val qualitiesOf: suspend (Channel) -> List<Channel>,
) {
    private val inUse = MutableStateFlow<Map<Channel, EngineChoice>>(emptyMap())
    private val choosing = Mutex()

    /** The channels something else than [EngineChoice.AUTOMATIC] was chosen for: read as the database opens, before any address is composed. */
    val chosen: StateFlow<Map<Channel, EngineChoice>> = inUse.asStateFlow()

    internal fun read(settings: DeviceSettingStore) {
        inUse.value = EngineChoiceStore(settings).all()
    }

    /** Another device chose for some of them. */
    internal suspend fun readAgain() = choosing.withLock { settings().let { store -> withContext(ioDispatcher) { read(store) } } }

    /** What was chosen for the line of [channel], then each time it changes. */
    fun choiceOf(channel: Channel): Flow<EngineChoice> = inUse.map { all ->
        // Most have none, or one of their own: the database is not asked then, a zap does not wait for it.
        when {
            all.isEmpty() -> EngineChoice.AUTOMATIC
            else -> all[channel] ?: all.ofLine(orElse(warn, "qualities of a channel", emptyList()) { qualitiesOf(channel) })
        }
    }.distinctUntilChanged()

    /** What is to read [channel]: as chosen, or Media3 while no choice [isOffered]. */
    fun engineOf(channel: Channel): Flow<EngineChoice> = choiceOf(channel).map { if (isOffered()) it else EngineChoice.MEDIA3 }.distinctUntilChanged()

    /** Has [engine] read the lines of [channels] from now on. */
    internal suspend fun choose(channels: Collection<Channel>, engine: EngineChoice) = choosing.withLock {
        val lines = channels.flatMap { qualitiesOf(it) + it }.distinct()
        val store = EngineChoiceStore(settings())
        inUse.value = withContext(ioDispatcher) {
            store.save(lines, engine)
            store.all()
        }
    }

    /** The source [sourceId] is gone, and the choices kept for its channels with it. */
    internal fun forget(sourceId: String) = inUse.update { all -> all.filterKeys { it.sourceId != sourceId } }

    companion object {
        /**
         * Whether a choice changes anything now: not behind a proxy, which libVLC would ask for the address of this device. Media3 reads every
         * channel there, and what was chosen is kept for when there is none.
         */
        fun isOffered(): Boolean = !isBehindProxy()
    }
}
