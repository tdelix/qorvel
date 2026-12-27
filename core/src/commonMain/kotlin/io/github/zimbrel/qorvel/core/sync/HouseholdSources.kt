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
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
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
 * @param onMoved told of a source that was given another address, another account or another file.
 * @param onFailed what kept a call from its end, that is neither a provider nor the storage. Another one follows after a while.
 * @param ioContext where the database is read, which nobody waits for: behind the screen.
 */
class HouseholdSources(
    private val database: QorvelDatabase,
    private val household: HouseholdVault,
    private val registry: SourceRegistry,
    private val guides: GuideStore,
    private val deposited: DepositedSources,
    private val classifier: ChannelClassifier,
    private val publisher: SourceIndexPublisher,
    private val clock: Clock,
    private val ioContext: CoroutineContext,
    private val unlessPlaying: suspend (suspend () -> Unit) -> Boolean,
    private val plays: Flow<Boolean>,
    private val onMoved: suspend (sourceId: String) -> Unit = {},
    private val onFailed: (Exception) -> Unit = {},
) {
    private val told = ToldLists(database, clock)

    /** Until it is cancelled. [engine] is what exchanges with the storage meanwhile. */
    suspend fun follow(engine: SyncEngine): Unit = coroutineScope {
        val wakes = Channel<Unit>(Channel.CONFLATED)
        launch { whatChanges().collect { wakes.trySend(Unit) } }
        launch { plays.filter { !it }.collect { wakes.trySend(Unit) } }
        launch { followMoves() }
        while (true) {
            val again = passOrFail(engine)
            if (again == null) wakes.receive() else withTimeoutOrNull((again - clock.now()).coerceAtLeast(GROUPING)) { wakes.receive() }
            // What changes together is looked at once.
            delay(GROUPING)
        }
    }

    /** When to come back whatever happens, null when only a change may give something to do. */
    private suspend fun passOrFail(engine: SyncEngine): Instant? = try {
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

    /** Whoever changes a source, the date of its list goes when it is that of another one. */
    private suspend fun followMoves() {
        var read = emptySet<String>()
        registry.observe().collect { all ->
            val now = all.filter { it.last_refreshed_at != null }.mapTo(HashSet()) { it.id }
            all.map { it.id }.filter { it in read && it !in now }.forEach { onMoved(it) }
            read = now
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
            when (tell(source.id, mayLack = former == null || storageOf(former) != storageId)) {
                IndexOutcome.PUBLISHED, IndexOutcome.UNCHANGED -> withContext(ioContext) { told.keep(source.id, mark) }
                IndexOutcome.NOT_READY -> again = clock.now() + LATER
                // The same for the next ones: something plays, or the storage, the vault or the clock is at fault.
                IndexOutcome.NO_VAULT, IndexOutcome.CLOCK_REFUSED, null -> return clock.now() + LATER
            }
        }
        return again
    }

    /** Null when something plays, or when the storage failed. */
    private suspend fun tell(sourceId: String, mayLack: Boolean): IndexOutcome? {
        var outcome: IndexOutcome? = null
        try {
            unlessPlaying {
                classifier.classifyDue()
                outcome = publisher.publish(sourceId, mayLack)
            }
        } catch (_: Exception) {
            // A request that took too long is a failure like another.
            currentCoroutineContext().ensureActive()
            return null
        }
        return outcome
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
    }
}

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
