package io.github.zimbrel.qorvel.core.device

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.changes
import io.github.zimbrel.qorvel.core.db.closedSources
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.SAID
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.fieldsByRecord
import io.github.zimbrel.qorvel.core.settings.IS_LIST_PER_SOURCE
import io.github.zimbrel.qorvel.core.sync.isReadInPart
import io.github.zimbrel.qorvel.core.sync.stayingFor
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The source whose list a profile is shown, null for none, and the [choices] it has, in the order they were added: those alone that it may be shown. [deleted] is the name of the one that was
 * shown until it was deleted, as long as this one is shown in its place and until it was told once ([ShownSourceStore.sayDeleted]).
 */
data class ShownSource(val sourceId: String?, val choices: List<String>, val deleted: String? = null)

/**
 * The source each profile chose, kept in `device_setting`: this device only, never synchronised. One that is no more, or that the profile is not to be shown any more, gives way to another one,
 * which is chosen from then on: the screen does not go back by itself.
 */
class ShownSourceStore(
    private val database: QorvelDatabase,
    clock: Clock,
    private val ioContext: CoroutineContext,
    private val isListPerSource: Boolean = IS_LIST_PER_SOURCE,
) {
    private val settings = DeviceSettingStore(database, clock)
    private val fields = database.overlayFieldQueries
    private val settling = Mutex()

    /** What each profile was last shown, for all who ask to be told the same while nobody chose. */
    private val seen = HashMap<String, Seen>()

    /** What profile [profileId] is shown now, then each time it changes. */
    fun follow(profileId: String): Flow<ShownSource> = flow {
        var last: ShownSource? = null
        merge(
            database.sourceQueries.selectAll().changes(),
            database.profileQueries.selectAll().changes(),
            fields.selectByRecord("").changes(),
            // The choice itself, and how far the vault was read.
            database.deviceSettingQueries.count().changes(),
        ).conflate().collect {
            val now = shown(profileId)
            if (now != last) emit(now)
            last = now
        }
    }

    /** What profile [profileId] is shown now. */
    suspend fun shown(profileId: String): ShownSource = settling.withLock {
        withContext(ioContext) { database.transactionWithResult { settle(profileId, seen[profileId]) } }.also { seen[profileId] = it }.shown
    }

    /** Whether profile [profileId] is still to be told that [deleted] is no more, which is then done: whoever asks after is told nothing. */
    suspend fun sayDeleted(profileId: String, deleted: String): Boolean = settling.withLock {
        val its = seen[profileId]?.takeIf { it.shown.deleted == deleted } ?: return@withLock false
        seen[profileId] = Seen(its.shown.copy(deleted = null), its.name, deletedId = null)
        true
    }

    /** Has profile [profileId] shown source [sourceId]; false, and nothing changed, when it is not one of its choices. */
    suspend fun choose(profileId: String, sourceId: String): Boolean = withContext(ioContext) {
        database.transactionWithResult {
            (sourceId in choices(profileId)).also { if (it) settings.put(key(profileId), sourceId) }
        }
    }

    /** What is shown, and its name, which nothing tells any more once it is deleted; [deletedId] is the one whose name is told. */
    private class Seen(val shown: ShownSource, val name: String?, val deletedId: String?)

    private fun choices(profileId: String): List<String> {
        // Whether it is a child's is not known.
        if (database.profileQueries.selectIsChild(profileId).executeAsOneOrNull() == null) return emptyList()
        val closed = database.closedSources(profileId, isListPerSource)
        return database.sourceQueries.selectAll().executeAsList().map { it.id }.filterNot { it in closed }
    }

    private fun settle(profileId: String, last: Seen?): Seen {
        val choices = choices(profileId)
        val chosen = settings.get(key(profileId))
        val wanted = chosen ?: last?.shown?.sourceId
        val names = database.sourceQueries.selectAll().executeAsList().associate { it.id to it.name }
        val staying = if (wanted == null || wanted in names) null else stayingOneOf(wanted)
        val shown = listOf(wanted, staying, last?.shown?.sourceId).firstOrNull { it in choices } ?: choices.firstOrNull()
        // The one it was merged into may be told of further on, as all the rest when the vault is read for the first time.
        val isOver = (staying == null || staying in names) && !isReadInPart(database)
        // Though nobody chose the one that is no more: an older one that comes would take its place.
        if (wanted != null && shown != null && shown != wanted && isOver) settings.put(key(profileId), shown)
        val former = last?.shown?.sourceId
        val (gone, name) = when {
            former == null || shown == null -> null to null
            former == shown -> last?.deletedId to last?.shown?.deleted
            stayingOneOf(former) != null -> null to null
            else -> former to last?.name
        }
        // Nobody is to know that there was one that the profile is refused, be it since.
        val isTold = gone != null && gone !in names && gone !in database.closedSources(profileId, isListPerSource)
        return Seen(ShownSource(shown, choices, name.takeIf { isTold }), names[shown], gone.takeIf { isTold })
    }

    /** The source that [sourceId] was merged into in the end, null when it was only deleted. */
    private fun stayingOneOf(sourceId: String): String? {
        // Theirs alone: a choice that waits for a source asks at each write to the overlay, which is long.
        val merged = database.fieldsByRecord(SharedRecord.SourceTwins("").encode()).flatMap { (record, said) ->
            val staying = (record as? SharedRecord.SourceTwins)?.sourceId ?: return@flatMap emptyList()
            said.values.filter { it.value == SAID }.mapNotNull { one -> SharedRecord.mergedOf(one.field)?.let { it to staying } }
        }.groupBy({ it.first }, { it.second })
        val gone = database.overlaySetQueries.selectElements(OverlayRecord.DeletedSources.encode()).executeAsList().mapNotNullTo(HashSet(), OverlayRecord.DeletedSources::idOf)
        return stayingFor(sourceId, gone) { merged[it].orEmpty() }
    }

    internal companion object {
        /** What the choice of profile [profileId] is kept under. */
        fun key(profileId: String): String = "source_shown:$profileId"
    }
}
