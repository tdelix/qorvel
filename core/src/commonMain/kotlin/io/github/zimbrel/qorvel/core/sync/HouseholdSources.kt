package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.ChannelClassifier
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.GuideStore
import io.github.zimbrel.qorvel.core.db.GuidesAndLinks
import io.github.zimbrel.qorvel.core.db.Source
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.changes
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.vault.HouseholdVault
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * What a television does of the sources of its household beside the exchange with the storage: it imports those that another device added, when it is its turn, and
 * tells the lists it read. It works in the coroutine that calls [follow] and nowhere else: nothing goes on once the app is left.
 *
 * A list is told after each refresh of its source or of a guide of it, whoever asked for that refresh, and all of them are when the storage is another one or the
 * vault has another key. What was told is kept: a refresh whose list could not be told, something playing or the storage being away, is told by a later
 * call, or by the next launch.
 *
 * One at a time per database.
 *
 * @param unlessPlaying as that of [deposited]: a list is told when nothing plays.
 * @param plays whether something does, now then as it changes: what gave way is done as it ends.
 * @param news who is told of what became of the sources, whoever did it.
 * @param onFailed what kept a call from its end, that is neither a provider nor the storage. Another one follows after a while.
 * @param ioContext where the database is read, which nobody waits for: behind the screen.
 */
class HouseholdSources(
    private val database: QorvelDatabase,
    private val household: HouseholdVault,
    private val registry: SourceRegistry,
    private val guides: GuideStore,
    private val deposited: DepositedSources,
    classifier: ChannelClassifier,
    publisher: SourceIndexPublisher,
    private val clock: Clock,
    private val ioContext: CoroutineContext,
    private val unlessPlaying: suspend (suspend () -> Unit) -> Boolean,
    private val plays: Flow<Boolean>,
    private val news: SourceNews = SourceNews(),
    private val onFailed: (Exception) -> Unit = {},
) {
    private val told = ToldLists(database, clock)
    private val deposits = deposited.deposits
    private val notes = deposits.notes
    private val teller = ListTeller(classifier, publisher, notes, clock)

    /** Until it is cancelled. [engine] is what exchanges with the storage meanwhile. */
    suspend fun follow(engine: SyncEngine): Unit = coroutineScope {
        val wakes = Channel<Unit>(Channel.CONFLATED)
        val looks = Channel<Unit>(Channel.CONFLATED)
        launch { whatChanges().collect { wakes.trySend(Unit) } }
        launch {
            toldElsewhere().collect {
                wakes.trySend(Unit)
                looks.trySend(Unit)
            }
        }
        launch { merge(whatShows(), notes.isStorageAway.map { }).collect { looks.trySend(Unit) } }
        launch { looks.consumeEach { news.onChanged() } }
        launch { engine.state.collect(::noteStorage) }
        launch { plays.filter { !it }.collect { wakes.trySend(Unit) } }
        launch { followSources() }
        while (true) {
            val again = passOrFail(engine)
            if (again == null) wakes.receive() else withTimeoutOrNull((again - clock.now()).coerceAtLeast(GROUPING)) { wakes.receive() }
            // What changes together is looked at once.
            delay(GROUPING)
        }
    }

    /** When to come back whatever happens, null when only a change may give something to do. */
    private suspend fun passOrFail(engine: SyncEngine): Instant? = if (engine.state.value == SyncState.REFUSED) null else try {
        val run = deposited.importWaiting(engine::bringUpToDate)
        listOfNotNull(run.again, tellLists(engine.storageId)).minOrNull()
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        // The app is about to be left, or just was.
        if (e !is NetException.Behind && e !is CancellationException) onFailed(e)
        clock.now() + LATER
    }

    /** A source that came or was changed, a refresh that ended, or another key of the vault. */
    private fun whatChanges(): Flow<Unit> = merge(
        registry.observe().map { all -> all.map { listOf(it.id, it.updated_at, it.last_refreshed_at, it.last_checked_at) } }.distinctUntilChanged(),
        guides.observe().map { it.marks() }.distinctUntilChanged(),
        database.keyringQueries.selectLatest().changes().map { database.keyringQueries.selectLatest().executeAsOneOrNull()?.version }.distinctUntilChanged().flowOn(ioContext),
    ).map { }

    /** What a list of the sources says of each: its name, and why it is not read. */
    private fun whatShows(): Flow<Unit> =
        registry.observe().map { all -> all.map { listOf(it.id, it.name, it.updated_at, it.last_refreshed_at, it.failure, it.shrunk_to) } }.distinctUntilChanged().map { }

    /** Another device told the list of a source that this one did not read. */
    private fun toldElsewhere(): Flow<Unit> = sharedChanges().map {
        registry.all().filter { it.last_refreshed_at == null }.mapNotNullTo(HashSet()) { source -> source.id.takeIf { deposits.of(source)?.told != null } }
    }.distinctUntilChanged().map { }

    /** At once, then after each write of what the household shares. */
    private fun sharedChanges(): Flow<Unit> = database.overlayFieldQueries.selectByRecord("").changes().conflate()

    /** It is away until an exchange ends well, each new try being one more question; so is one that this device may exchange nothing with, as no turn comes then. */
    private fun noteStorage(state: SyncState) {
        when (state) {
            SyncState.WAITING, SyncState.REFUSED, SyncState.KEYRING_BEHIND, SyncState.WRONG_CLOCK -> notes.isStorageAway.value = true
            SyncState.UP_TO_DATE -> notes.isStorageAway.value = false
            else -> Unit
        }
    }

    /**
     * Whoever changes, reads or deletes a source: the date of its list comes as it is read, and goes when the list is that of another address. What happened since
     * the sources were last looked at counts, by the exchange that is before this one or by a refresh while the app was behind another.
     */
    private suspend fun followSources(): Unit = coroutineScope {
        val looking = Mutex()
        val arriving = HashSet<String>()
        registry.observe().collect { all ->
            val received = all.filter { it.last_refreshed_at != null }.map { it.id }.filterTo(HashSet()) { deposits.isReceived(it) }
            val now = all.associate { it.id to (it.last_refreshed_at != null) }
            var gone = emptySet<String>()
            var moved = emptySet<String>()
            var arrived = emptySet<String>()
            looking.withLock {
                notes.known.value?.let { former ->
                    gone = former.keys - now.keys
                    moved = now.keys.filterTo(HashSet()) { former[it] == true && now[it] == false }
                    arrived = received.filterTo(HashSet()) { former[it] != true && it !in arriving }
                }
                arriving += arrived
                // Not known for read before it was said: this may stop in between.
                notes.known.value = now + arriving.filter { it in now }.associateWith { false }
            }
            gone.forEach { news.onGone(it) }
            moved.forEach { news.onMoved(it) }
            arrived.forEach { id ->
                launch {
                    awaitTold(id)
                    news.onArrived(id)
                    looking.withLock {
                        arriving -= id
                        notes.known.update { known -> known?.let { if (id in it) it + (id to true) else it } }
                    }
                }
            }
        }
    }

    /**
     * Until the household is told of the list of [sourceId], for no longer than [MOST_HELD]: opened first, what plays would keep it from being told, and the other
     * televisions would ask the same provider.
     */
    private suspend fun awaitTold(sourceId: String) {
        withTimeoutOrNull(MOST_HELD) {
            merge(sharedChanges(), notes.waits.map { }, deposited.running.map { }).first {
                val source = registry.all().firstOrNull { it.id == sourceId }
                sourceId !in deposited.running.value && (source == null || teller.mustWait(sourceId) || deposits.of(source) == null)
            }
        }
    }

    /** Null when each list is told as it is. */
    private suspend fun tellLists(storageId: String): Instant? {
        val epoch = household.open()?.use { it.keyring.epoch } ?: return null
        val guides = guides.observe().first().marks()
        var again: Instant? = null
        for (source in registry.all()) {
            val mark = source.mark(storageId, epoch, guides) ?: continue
            val former = withContext(ioContext) { told.markOf(source.id) }
            if (former == mark) continue
            if (teller.mustWait(source.id)) {
                again = listOfNotNull(again, notes.mayBeToldFrom(source.id)).min()
                continue
            }
            var outcome: IndexOutcome? = null
            // The next ones give way too.
            if (!unlessPlaying { outcome = teller.tell(source.id, mayLack = former == null || storageOf(former) != storageId) }) return clock.now() + LATER
            when (outcome) {
                IndexOutcome.PUBLISHED, IndexOutcome.UNCHANGED -> withContext(ioContext) { told.keep(source.id, mark) }
                IndexOutcome.NOT_READY -> again = listOfNotNull(again, clock.now() + LATER).min()
                // This one waits. The storage may well take the next one.
                null -> again = listOfNotNull(again, notes.mayBeToldFrom(source.id)).min()
                // The same for the next ones.
                IndexOutcome.NO_VAULT, IndexOutcome.CLOCK_REFUSED, IndexOutcome.KEYRING_CHANGES -> return clock.now() + LATER
            }
        }
        return again
    }

    /** By source, when each guide that it uses was last read. */
    private fun GuidesAndLinks.marks(): Map<String, String> {
        val read = guides.associate { it.id to it.lastCheckedAt }
        return links.sortedBy { it.guideId }.groupBy({ it.sourceId }) { "${it.guideId}@${read[it.guideId]}" }.mapValues { it.value.joinToString(",") }
    }

    /** What its list was told of, null as long as its channels are not matched to the guides. */
    private fun Source.mark(storageId: String, epoch: Long, guides: Map<String, String>): String? =
        last_checked_at?.let { "$epoch $it ${guides[id].orEmpty()} $storageId" }

    private fun storageOf(mark: String) = mark.substringAfterLast(' ')

    private companion object {
        val GROUPING = 1.seconds
        val LATER = 30.minutes

        /** How long the viewer may wait for a list that is here already. */
        val MOST_HELD = 2.seconds
    }
}

/**
 * What the screens are told of the sources, whichever importer or device did it.
 *
 * @param onArrived the list of a source that another device added is here, which was not.
 * @param onMoved the source was given another address, another account or another file: whoever plays it opened it as it was.
 * @param onGone the source is deleted.
 * @param onChanged the sources, or what is to be said of them, are not what they were.
 */
class SourceNews(
    val onArrived: suspend (sourceId: String) -> Unit = {},
    val onMoved: suspend (sourceId: String) -> Unit = {},
    val onGone: suspend (sourceId: String) -> Unit = {},
    val onChanged: suspend () -> Unit = {},
)

/** What each list was when it was last told, or found so, and to which storage. */
internal class ToldLists(private val database: QorvelDatabase, clock: Clock) {
    private val settings = DeviceSettingStore(database, clock)

    fun markOf(sourceId: String): String? = settings.get(PREFIX + sourceId)

    /** Nothing once the source is deleted. */
    fun keep(sourceId: String, mark: String) = database.transaction {
        if (database.sourceQueries.selectById(sourceId).executeAsOneOrNull() != null) settings.put(PREFIX + sourceId, mark)
    }

    companion object {
        const val PREFIX = "index_told:"
    }
}
