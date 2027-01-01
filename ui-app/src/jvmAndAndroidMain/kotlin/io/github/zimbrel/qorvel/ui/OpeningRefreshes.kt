package io.github.zimbrel.qorvel.ui

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.refresh.RefreshPlan
import io.github.zimbrel.qorvel.tv.work.RefreshSchedule
import io.github.zimbrel.qorvel.tv.work.RefreshTasks
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * The lists, or the guides, as [OpeningRefreshes] looks at them.
 *
 * @param plans when each is due.
 * @param waits whether what plays may wait for it.
 * @param isLeftToItsTask whether its task is never put off for want of a turn: it knows by itself what to give way to.
 */
class LateContents(
    val plans: suspend () -> List<RefreshPlan>,
    val waits: suspend (id: String) -> Boolean,
    val schedule: suspend () -> RefreshSchedule,
    val tasks: RefreshTasks,
    val isLeftToItsTask: suspend (id: String) -> Boolean = { false },
)

/**
 * The turn of what is late as the app opens, before anything plays: a refresh gives way to what plays, which on a phone is from the opening
 * to the end. One turn in each interval of a list or a guide, whatever became of it: one that takes longer than the turn lasts would
 * otherwise be asked for, and cut, at each opening. What may come beside what plays is left to its schedule.
 *
 * @param settings where the turns are kept: the process may end at any time.
 * @param leastBetween the time between two turns of what is refreshed more often than that.
 * @param againAfter how long after its turn began what is given back has another one, each time it is; null for the next opening, once in each interval.
 */
class OpeningRefreshes(
    private val contents: List<LateContents>,
    private val settings: suspend () -> DeviceSettingStore,
    private val clock: Clock,
    private val ioContext: CoroutineContext,
    private val leastBetween: Duration = Duration.ZERO,
    private val againAfter: Duration? = null,
) {
    /** Those whose turn was given back since their last interval. */
    private var givenBack = emptySet<String>()

    /** When each last had its turn here: one that began since, or was given back already, is not given back. */
    private var begun = emptyMap<String, Long>()

    /** To be called before the refreshes may run: those late that have their turn now, empty when there is nothing to wait for. */
    suspend fun begin(): Set<String> = withContext(ioContext) {
        val now = clock.now()
        val plans = contents.associateWith { it.plans() }
        val late = plans.mapValues { (content, own) -> own.filter { it.isDue(now) && content.waits(it.id) } }
        if (late.values.all { it.isEmpty() }) return@withContext emptySet()
        val store = settings()
        val turns = read(store)
        val had = late.values.flatten().filterNot { it.hasTurn(turns[it.id], now) }.map { it.id }.toSet()
        val given = late.values.flatten().map { it.id }.toSet() - had
        late.forEach { (content, own) ->
            if (own.any { it.id in given }) content.schedule().catchUp()
            own.filter { it.id in had && !content.isLeftToItsTask(it.id) }.forEach { content.schedule().postpone(it.id, hadItsTurn = true) }
        }
        val known = plans.values.flatten().map { it.id }.toSet()
        givenBack = givenBack - turns.keys.intersect(given)
        begun = begun + given.associateWith { now.toEpochMilliseconds() }
        if (given.isNotEmpty()) write(store, (turns + given.associateWith { now }).filterKeys { it in known })
        given
    }

    /**
     * The viewer cut the wait for [ids], as [begin] told them: they have their turn again at the next opening. Once in each
     * interval, or no sooner than [againAfter]: a viewer who only ever looks in would have the same download asked for, and cut, each time.
     */
    suspend fun giveBack(ids: Set<String>): Unit = withContext(ioContext) {
        if (againAfter != null) return@withContext giveBackLater(ids, againAfter)
        val again = ids - givenBack
        if (again.isEmpty()) return@withContext
        givenBack = givenBack + again
        val store = settings()
        write(store, read(store) - again)
    }

    /** Has the turn that [ids] had count as one of long ago, but for [after]: once, a key and the end of the app may both cut it. */
    private suspend fun giveBackLater(ids: Set<String>, after: Duration) {
        val between = contents.flatMap { it.plans() }.associate { it.id to it.betweenTurns }
        val store = settings()
        write(store, read(store).mapValues { (id, last) -> if (id in ids && last.toEpochMilliseconds() == begun[id]) between[id]?.let { last - it + after } ?: last else last })
    }

    /** Waits until the refreshes of [ids] ended, well or not. */
    suspend fun settled(ids: Set<String>) {
        while (true) {
            val now = clock.now()
            val tasks = contents.map { it.tasks.all() }.reduce { all, own -> all + own }
            if (ids.all { id -> tasks[id]?.let { !it.running && (it.next ?: now) > now } ?: true }) return
            delay(CHECK)
        }
    }

    /** One dated later than [now] is of a clock that was ahead. */
    private fun RefreshPlan.hasTurn(last: Instant?, now: Instant) = last == null || last > now || now - last >= betweenTurns

    private val RefreshPlan.betweenTurns get() = maxOf(interval, leastBetween)

    private fun read(store: DeviceSettingStore): Map<String, Instant> = store.get(TURNS).orEmpty().split(' ').mapNotNull { turn ->
        turn.substringAfterLast('=', "").toLongOrNull()?.let { turn.substringBeforeLast('=') to Instant.fromEpochMilliseconds(it) }
    }.toMap()

    private fun write(store: DeviceSettingStore, turns: Map<String, Instant>) =
        store.put(TURNS, turns.entries.joinToString(" ") { "${it.key}=${it.value.toEpochMilliseconds()}" })

    private companion object {
        const val TURNS = "opening_refreshes"
        val CHECK = 100.milliseconds
    }
}
