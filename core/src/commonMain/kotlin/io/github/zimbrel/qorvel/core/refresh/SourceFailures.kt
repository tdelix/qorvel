package io.github.zimbrel.qorvel.core.refresh

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.sources.m3u.M3uException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlin.time.Instant

/** The last refresh of a source, asked for at [at], gave nothing, as did the [count] - 1 before it. */
data class FailedRefresh(val at: Instant, val count: Long)

/**
 * The sources whose last refresh gave nothing, whoever asked for it, by identifier: without them, a source that is refused stays late, and
 * would be asked for again each time the app comes back or a playback ends. One instance per process, and nothing is stored, another
 * process asking once more, unless it has [takeUp] kept refusals.
 */
class SourceFailures {
    @Volatile
    private var refusals: KeptRefusals? = null
    private val kept = MutableStateFlow<Map<String, FailedRefresh>>(emptyMap())

    val all: StateFlow<Map<String, FailedRefresh>> = kept.asStateFlow()

    /**
     * Goes on from the [refusals] that a former process kept, before anything is asked of a provider, and keeps those to come: those that asking again soon
     * would not change. What may pass is asked once more by another process. Where the database is read and written.
     */
    fun takeUp(refusals: KeptRefusals) {
        this.refusals = refusals
        val former = refusals.all()
        kept.update { former + it }
    }

    /** @param mayPass whether another try soon may do better; the source waits for its whole interval otherwise, as after [MOST_TRIES] of them. */
    internal fun add(sourceId: String, at: Instant, mayPass: Boolean) {
        val failed = kept.updateAndGet {
            val count = (it[sourceId]?.count ?: 0) + 1
            it + (sourceId to FailedRefresh(at, if (mayPass && count <= MOST_TRIES) count else RefreshPlan.HOPELESS))
        }.getValue(sourceId)
        if (!mayPass) refusals?.put(sourceId, failed.at)
    }

    internal fun forget(sourceId: String) {
        val former = kept.getAndUpdate { it - sourceId }[sourceId] ?: return
        if (former.count >= RefreshPlan.HOPELESS) refusals?.remove(sourceId)
    }

    internal companion object {
        /** As many as its task tries again by itself before it waits for its next period. */
        const val MOST_TRIES = 5
    }
}

/** Whether the provider, or the storage of a file, was not reached, or was in trouble. All else is an answer, which asking again would not change and may get the account blocked for. */
internal fun Exception.mayPassSoon() = when (this) {
    is NetException.Transport, is NetException.ConnectTimeout, is NetException.ReadTimeout, is NetException.RequestTimeout, is NetException.Resting,
    is M3uException.FileUnavailable -> true
    is NetException.HttpStatus -> code >= SERVER_ERROR
    else -> false
}

private const val SERVER_ERROR = 500

/** The refusals of the providers, by source, in the settings of the device: when each was last asked. Every call blocks on the database. */
class KeptRefusals(private val database: QorvelDatabase, clock: Clock) {
    private val settings = DeviceSettingStore(database, clock)

    internal fun all(): Map<String, FailedRefresh> = settings.startingWith(PREFIX).mapNotNull { (key, at) ->
        at.toLongOrNull()?.let { key.removePrefix(PREFIX) to FailedRefresh(Instant.fromEpochMilliseconds(it), RefreshPlan.HOPELESS) }
    }.toMap()

    /** Nothing once the source is deleted: its import may end after it. */
    internal fun put(sourceId: String, at: Instant) = database.transaction {
        if (database.sourceQueries.selectById(sourceId).executeAsOneOrNull() != null) settings.put(PREFIX + sourceId, "${at.toEpochMilliseconds()}")
    }

    internal fun remove(sourceId: String) = settings.remove(PREFIX + sourceId)

    internal companion object {
        const val PREFIX = "source_refused:"
    }
}
