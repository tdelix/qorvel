package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.ChannelClassifier
import io.github.zimbrel.qorvel.core.db.Source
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
 * their addresses, which no published list has: each reads the source for itself at its regular refresh, or when the viewer asks for it. One that has nothing else
 * to show does not wait for that: it reads the source once, after the one that told it.
 *
 * @param importer the one that knows what came from another device: its regular refreshes leave these sources to this class.
 * @param unlessPlaying runs what it is given unless something plays here, and stops it as soon as something does: false then.
 */
class DepositedSources(
    private val registry: SourceRegistry,
    private val importer: SourceImporter,
    classifier: ChannelClassifier,
    publisher: SourceIndexPublisher,
    private val clock: Clock,
    private val unlessPlaying: suspend (suspend () -> Unit) -> Boolean,
) {
    internal val deposits = requireNotNull(importer.deposits) { "the importer does not know what came from another device" }
    private val teller = ListTeller(classifier, publisher, deposits.notes, clock)
    private val alone = Mutex()

    /** The imports under way, by source. */
    internal val running get() = importer.progress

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
            val turn = deposit.turnAmong(televisions)
            val outcome = (if (deposit.isRead) publishRead(source.id) else reasonToWait(source, deposit, turn) ?: import(source.id, bringUpToDate)) ?: continue
            outcomes[source.id] = outcome
            val now = clock.now()
            val next = when (outcome) {
                DepositOutcome.WAITS_ITS_TURN -> turn(now)
                DepositOutcome.NOT_IMPORTED -> turn(afterFailure(source.id))
                DepositOutcome.NOT_PUBLISHED -> deposits.notes.mayBeToldFrom(source.id).takeIf { it > now } ?: (now + LATER)
                DepositOutcome.GIVES_WAY -> now + LATER
                DepositOutcome.PUBLISHED, DepositOutcome.PUBLISHED_ELSEWHERE, DepositOutcome.REFUSED -> null
            }
            again = listOfNotNull(again, next).minOrNull()
            if (outcome == DepositOutcome.GIVES_WAY) break
        }
        DepositedRun(outcomes, again)
    }

    /** When this device may begin: among [televisions], or, once one of them told the list, among those left, which may all have nothing else to show. */
    private fun SourceDeposits.Deposit.turnAmong(televisions: Set<String>): (Instant) -> Instant {
        val turns = if (told == null) ImportTurns(deposits.own, televisions, importer) else ImportTurns(deposits.own, televisions - told.device, chosen = null)
        return { now -> turns.next(told?.at ?: addedAt, now) }
    }

    /** Null when this device may import it now. */
    private suspend fun reasonToWait(source: Source, deposit: SourceDeposits.Deposit, turn: (Instant) -> Instant): DepositOutcome? {
        val now = clock.now()
        return when {
            deposit.told != null && !isOnlyOneToShow(source) -> DepositOutcome.PUBLISHED_ELSEWHERE
            turn(now) > now -> DepositOutcome.WAITS_ITS_TURN
            else -> null
        }
    }

    /**
     * Whether there is nothing else to watch here, and [source] was not asked for yet as it is now: what it gave then is left to its regular refresh. The one
     * that read it first may be playing from the same account then, which nobody here knows ([ImportTurns]).
     */
    private suspend fun isOnlyOneToShow(source: Source): Boolean =
        source.failure == null && source.shrunk_to == null && registry.all().none { it.id != source.id && importer.isHeld(it.id) }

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
        reasonToWait(opened.source, deposit, deposit.turnAmong(televisions))?.let { return it }
        if (deposits.isRefused(opened)) return DepositOutcome.REFUSED
        val result = attempt { importer.importFirst(sourceId) }
        return when {
            // Told by whoever read it first. What this one makes of it is told as after any refresh.
            deposit.told != null -> DepositOutcome.PUBLISHED_ELSEWHERE
            result is ImportResult.Imported -> publish(sourceId)
            else -> DepositOutcome.NOT_IMPORTED
        }
    }

    /** The storage failed, or something played, right after the import. */
    private suspend fun publishRead(sourceId: String): DepositOutcome {
        if (teller.mustWait(sourceId)) return DepositOutcome.NOT_PUBLISHED
        var outcome = DepositOutcome.NOT_PUBLISHED
        return if (unlessPlaying { outcome = publish(sourceId) }) outcome else DepositOutcome.GIVES_WAY
    }

    private suspend fun publish(sourceId: String): DepositOutcome {
        val told = teller.tell(sourceId)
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
