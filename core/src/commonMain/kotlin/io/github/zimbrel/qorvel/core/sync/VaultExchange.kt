package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.vault.HouseholdVault
import io.github.zimbrel.qorvel.core.vault.StoragePlace
import kotlin.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.withTimeoutOrNull

/** An exchange that is to be over before the vault of this device, or its place in it, changes. */
interface StoppableExchange {
    /**
     * Runs [change] once the exchange under way is over, and has none start meanwhile. However it ends, the exchange goes on after: with the place that [change] gave
     * this device, or else with the one it had. Not to be called from [change].
     */
    suspend fun <T> whileStopped(change: suspend () -> T): T
}

/**
 * Runs the exchange of this device with the storage of its vault for as long as the app is in front, and not a moment longer: as it is left, the request
 * under way and the announcements are cut, and nothing goes on without it. It goes on from where it was once the app is back.
 *
 * As [SyncEngine], it works in the coroutine that calls [follow] and nowhere else. Without a vault, or without a token there, nothing is made nor asked.
 *
 * @param household opens the vault as the app is in front, not before.
 * @param inFront whether the app is, now then as it changes, without an end.
 * @param engineAt makes what exchanges with the storage at a place. A new one for another place: each keeps its own token.
 * @param beside runs beside each exchange, for as long as it does and in the same coroutine: what is told to the storage, or waits for what it tells, otherwise than
 * by the engine. What it throws ends the exchange.
 * @param onFailed what ended an exchange, that is not the storage: the database, or the keys of the device. Another one is started after a while, a few times, then the next time that the app is in front.
 */
class VaultExchange(
    private val household: suspend () -> HouseholdVault,
    private val inFront: Flow<Boolean>,
    private val engineAt: suspend (household: HouseholdVault, place: StoragePlace) -> SyncEngine,
    private val beside: suspend (SyncEngine) -> Unit = {},
    private val onFailed: (Exception) -> Unit = {},
) : StoppableExchange {
    private val _state = MutableStateFlow(SyncState.STOPPED)

    /** That of the exchange under way; [SyncState.STOPPED] when there is none. */
    val state: StateFlow<SyncState> = _state.asStateFlow()
    private val _engine = MutableStateFlow<SyncEngine?>(null)

    /** What exchanges, or did last, for what is asked of the vault beside the exchange. Null without a place on a storage, and until the app is in front. */
    val engine: StateFlow<SyncEngine?> = _engine.asStateFlow()

    private val _warnings = MutableStateFlow(emptySet<JournalWarning>())

    /** What is wrong with what the storage gives, as the last exchange with it left it; nothing before the first one. */
    val warnings: StateFlow<Set<JournalWarning>> = _warnings.asStateFlow()

    /** How many changes keep it stopped, and how many there were: the place may be another one after each. */
    private data class Changes(val underWay: Int = 0, val over: Int = 0)

    private val changes = MutableStateFlow(Changes())
    private val running = Mutex()
    private var last: Pair<StoragePlace, SyncEngine>? = null

    /** The last one was given up, and nothing starts another one but the app being left and back, or a new place: false from either of these on. */
    private val isGivenUp = MutableStateFlow(false)

    /** Never two exchanges at once: the end of the one before is waited for. */
    suspend fun follow() = combine(inFront, changes) { isInFront, changes -> changes.over.takeIf { isInFront && changes.underWay == 0 } }.distinctUntilChanged()
        .collectLatest {
            // As the app is left, and not once it is back: whoever opens something then is to wait for what comes.
            isGivenUp.value = false
            if (it != null) running.withLock {
                exchange()
                isGivenUp.value = true
            }
        }

    /**
     * Waits for what the others told to be here, [atMost] so long: the app may just be back, or an exchange be under way. At once where there is nobody to hear
     * from, where nothing is left to read, where the storage does not answer, and where the exchange was given up.
     */
    suspend fun awaitNews(atMost: Duration) {
        withTimeoutOrNull(atMost) { if (household().place() != null) combine(state, isGivenUp) { state, isGivenUp -> isGivenUp || state !in STILL_TO_COME }.first { it } }
    }

    override suspend fun <T> whileStopped(change: suspend () -> T): T {
        changes.update { it.copy(underWay = it.underWay + 1) }
        try {
            return running.withLock {
                isGivenUp.value = false
                change()
            }
        } finally {
            changes.update { Changes(it.underWay - 1, it.over + 1) }
        }
    }

    /** One that ends by itself is started again after a while, twice as long each time, [TRIES] times in all unless it went well meanwhile: nothing else would do it while the app is in front. */
    private suspend fun exchange() {
        var tries = 0
        var wait = FIRST_WAIT
        while (true) {
            val hasFailed = exchangeOnce(onUpToDate = { tries = 0; wait = FIRST_WAIT })
            if (!hasFailed || ++tries >= TRIES) return
            delay(wait)
            wait *= 2
        }
    }

    /** True when it failed otherwise than by the storage. */
    private suspend fun exchangeOnce(onUpToDate: () -> Unit): Boolean = try {
        engine().also { _engine.value = it }?.let { engine ->
            coroutineScope {
                val told = launch(start = CoroutineStart.UNDISPATCHED) {
                    engine.state.collect {
                        if (it == SyncState.UP_TO_DATE) onUpToDate()
                        _state.value = it
                    }
                }
                val warned = launch(start = CoroutineStart.UNDISPATCHED) { engine.warnings.collect { _warnings.value = it } }
                val besides = launch { beside(engine) }
                engine.run()
                listOf(told, warned, besides).forEach { it.cancel() }
            }
        }
        false
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        onFailed(e)
        true
    } finally {
        _state.value = SyncState.STOPPED
    }

    /** The one of the last time, unless this device has another place since. */
    private suspend fun engine(): SyncEngine? {
        val household = household()
        val place = household.place()
        if (place == null) {
            _warnings.value = emptySet()
            return null
        }
        return last?.takeIf { it.first.isSameAs(place) }?.second ?: engineAt(household, place).also { last = place to it }
    }

    internal companion object {
        /** How many times in a row an exchange that ends by itself is started before it waits for the app to be left and back. */
        const val TRIES = 6
        val FIRST_WAIT = 30.seconds

        /** What the others told may not be here yet. */
        private val STILL_TO_COME = setOf(SyncState.STOPPED, SyncState.EXCHANGING, SyncState.YIELDING)
    }
}
