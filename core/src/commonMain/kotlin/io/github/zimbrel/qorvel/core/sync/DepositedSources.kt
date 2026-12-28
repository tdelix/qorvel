package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.ChannelClassifier
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.refresh.ImportResult
import io.github.zimbrel.qorvel.core.refresh.SourceImporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** What became of a source that another device added. */
enum class DepositOutcome {
    /** Its list is here, and the household is told of it. */
    PUBLISHED,

    /** Another device read and told it: this one asked nothing. */
    PUBLISHED_ELSEWHERE,

    /** Another television may be at it now. */
    WAITS_ITS_TURN,

    /** Something plays, which comes first. The other sources wait too. */
    GIVES_WAY,

    /** What came is not what this device would have made of something typed, or a part is missing: nothing was asked. */
    REFUSED,

    /** It gave no list and is left alone for now, or gave none this time. The source keeps why, as for any other. */
    NOT_IMPORTED,

    /** Its list is here, but not told yet: the next call tells it, without asking the provider again. */
    NOT_PUBLISHED,
}

/** The [outcomes] by source, and [again], when to call again for those that are not done with; null when nothing is left to do for now. */
class DepositedRun(val outcomes: Map<String, DepositOutcome>, val again: Instant?)

/**
 * Imports, on a television, the sources that were added on another device, a site that may not ask a provider above all, then publishes their lists.
 *
 * Nothing starts it but its caller, in the coroutine of an open app, and nothing calls it as long as nothing is exchanged. The provider is asked through
 * the one [importer] of the app, with its limits and its pauses, one source at a time, and only once what came passed the checks of what is typed here.
 *
 * One television does it for the household ([ImportTurns]), and the others ask nothing once its list was told. They have the names of the channels then, not
 * their addresses, which no published list has: each reads the source for itself at its regular refresh, or when the viewer asks for it.
 *
 * @param importer the one that knows what came from another device: its regular refreshes leave these sources to this class.
 * @param unlessPlaying runs what it is given unless something plays here, and stops it as soon as something does: false then.
 * @param onImported told of each source whose list was just put in place, before the household is.
 */
class DepositedSources(
    private val registry: SourceRegistry,
    private val importer: SourceImporter,
    private val classifier: ChannelClassifier,
    private val publisher: SourceIndexPublisher,
    private val clock: Clock,
    private val unlessPlaying: suspend (suspend () -> Unit) -> Boolean,
    private val onImported: suspend (sourceId: String) -> Unit = {},
) {
    private val deposits = requireNotNull(importer.deposits) { "the importer does not know what came from another device" }
    private val alone = Mutex()

    /**
     * Does what this device may do now. A source that fails does not keep the next one from its turn; only the app going behind another ends the call.
     *
     * @param bringUpToDate waits for a whole exchange with the storage. Each import begins by it, and goes no further when the source is gone, changed or was read by
     * another device meanwhile. It is not asked for when nothing is to be imported now.
     */
    suspend fun importWaiting(bringUpToDate: suspend () -> Unit = {}): DepositedRun = alone.withLock {
        val outcomes = LinkedHashMap<String, DepositOutcome>()
        var again: Instant? = null
        val televisions = deposits.televisions() ?: return@withLock DepositedRun(outcomes, again)
        for (source in registry.all()) {
            val deposit = deposits.of(source) ?: continue
            val turns = ImportTurns(deposits.own, televisions, deposit.importer)
            val outcome = (if (deposit.isRead) publishRead(source.id) else deposit.reasonToWait(turns) ?: import(source.id, bringUpToDate)) ?: continue
            outcomes[source.id] = outcome
            val now = clock.now()
            val next = when (outcome) {
                DepositOutcome.WAITS_ITS_TURN -> turns.next(deposit.addedAt, now)
                DepositOutcome.NOT_IMPORTED -> turns.next(deposit.addedAt, afterFailure(source.id))
                DepositOutcome.GIVES_WAY, DepositOutcome.NOT_PUBLISHED -> now + LATER
                DepositOutcome.PUBLISHED, DepositOutcome.PUBLISHED_ELSEWHERE, DepositOutcome.REFUSED -> null
            }
            again = listOfNotNull(again, next).minOrNull()
            if (outcome == DepositOutcome.GIVES_WAY) break
        }
        DepositedRun(outcomes, again)
    }

    /** Null when this device may import it now. */
    private fun SourceDeposits.Deposit.reasonToWait(turns: ImportTurns): DepositOutcome? {
        val now = clock.now()
        return when {
            isToldElsewhere -> DepositOutcome.PUBLISHED_ELSEWHERE
            turns.next(addedAt, now) > now -> DepositOutcome.WAITS_ITS_TURN
            else -> null
        }
    }

    /** The end of the wait that the importer keeps, which no call shortens. Never at once: what gave nothing without a wait is not to be tried over and over. */
    private suspend fun afterFailure(sourceId: String): Instant {
        val now = clock.now()
        return importer.firstDueAt(sourceId)?.takeIf { it > now } ?: (now + LATER)
    }

    /** Null when nothing is left to do of it, the exchange having said so. */
    private suspend fun import(sourceId: String, bringUpToDate: suspend () -> Unit): DepositOutcome? {
        val opened = registry.open(sourceId)
        if (opened == null || deposits.isRefused(opened)) return DepositOutcome.REFUSED
        val due = importer.firstDueAt(sourceId)
        if (due != null && due > clock.now()) return DepositOutcome.NOT_IMPORTED
        // Before it holds what plays next: the storage may take long to answer.
        bringUpToDate()
        var outcome: DepositOutcome? = null
        val ran = unlessPlaying { outcome = importNow(sourceId) }
        return if (ran) outcome else DepositOutcome.GIVES_WAY
    }

    /** What the exchange brought counts. */
    private suspend fun importNow(sourceId: String): DepositOutcome? {
        val opened = registry.open(sourceId) ?: return null
        val televisions = deposits.televisions() ?: return null
        val deposit = deposits.of(opened.source) ?: return null
        if (deposit.isRead) return publish(sourceId)
        deposit.reasonToWait(ImportTurns(deposits.own, televisions, deposit.importer))?.let { return it }
        if (deposits.isRefused(opened)) return DepositOutcome.REFUSED
        if (attempt { importer.importFirst(sourceId) } !is ImportResult.Imported) return DepositOutcome.NOT_IMPORTED
        onImported(sourceId)
        return publish(sourceId)
    }

    /** The storage failed, or something played, right after the import. */
    private suspend fun publishRead(sourceId: String): DepositOutcome {
        var outcome = DepositOutcome.NOT_PUBLISHED
        return if (unlessPlaying { outcome = publish(sourceId) }) outcome else DepositOutcome.GIVES_WAY
    }

    private suspend fun publish(sourceId: String): DepositOutcome {
        val told = attempt {
            classifier.classifyDue()
            publisher.publish(sourceId)
        }
        return if (told == IndexOutcome.PUBLISHED || told == IndexOutcome.UNCHANGED) DepositOutcome.PUBLISHED else DepositOutcome.NOT_PUBLISHED
    }

    /** Null when [step] failed, which the importer keeps the reason of. Nothing of the failure goes further: it may be of another source than the next one. */
    private suspend fun <T : Any> attempt(step: suspend () -> T?): T? = try {
        step()
    } catch (e: CancellationException) {
        throw e
    } catch (e: NetException.Behind) {
        throw e
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        null
    }

    private companion object {
        /** The wait of a regular refresh that gives way to a playback. Whoever calls again as the playback ends does not have to wait for it. */
        val LATER = 30.minutes
    }
}
