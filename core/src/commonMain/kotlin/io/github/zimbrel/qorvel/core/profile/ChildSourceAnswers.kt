package io.github.zimbrel.qorvel.core.profile

import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.newRecordId
import io.github.zimbrel.qorvel.core.overlay.AuthorClockGuard
import io.github.zimbrel.qorvel.core.overlay.AuthoredStamp
import io.github.zimbrel.qorvel.core.overlay.ChildAccess
import io.github.zimbrel.qorvel.core.overlay.ChildSources
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.OverlayRows
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.SOURCES_SET
import io.github.zimbrel.qorvel.core.overlay.childSources
import io.github.zimbrel.qorvel.core.overlay.stampAsAuthor
import io.github.zimbrel.qorvel.core.settings.IS_LIST_PER_SOURCE
import io.github.zimbrel.qorvel.core.sync.HeldChildren
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlinx.coroutines.withContext

/** What became of what a parent said of the sources of a child. */
enum class ChildAnswer {
    DONE,

    /** The profile is gone, or is no child's, or the source is gone: nothing changed. */
    GONE,

    /** It asks for the PIN of the child's profile in use: nothing changed. */
    LOCKED,

    /** The time of the device is wrong, and it would win or lose against the other parents for that alone: nothing changed. */
    WRONG_CLOCK,
}

/** What became of a child's profile to create. */
sealed interface ChildCreation {
    data class Created(val id: String) : ChildCreation

    /** As [ProfileStore.create]: the pass is missing. */
    data object Locked : ChildCreation

    /** As [ChildAnswer.WRONG_CLOCK]. */
    data object WrongClock : ChildCreation
}

/**
 * What the parents answer of the sources of a child, as this device writes it. [clock] and [guard] give the only ones of the database. As long as there is one list of all the sources
 * together, and no page to answer on, nothing of it is ever written ([isListPerSource]), and neither of the two is asked for.
 */
class ChildSourceAnswers(
    private val database: QorvelDatabase,
    private val wall: Clock,
    private val clock: suspend () -> HybridLogicalClock,
    private val guard: suspend () -> AuthorClockGuard,
    private val ioContext: CoroutineContext,
    private val isListPerSource: Boolean = IS_LIST_PER_SOURCE,
    private val newId: () -> String = ::newRecordId,
) {
    private val profiles = ProfileStore(database, wall)

    /**
     * Has the child's profile [childId] shown source [sourceId], or not. It is written though it was the answer already: only a later one stands against a refusal of before. Nothing is said of
     * the other sources: another parent may have refused one meanwhile. A child whom nobody settled is from then on, with the sources that it is shown.
     */
    suspend fun answer(childId: String, sourceId: String, isAllowed: Boolean, pass: PinPass? = null): ChildAnswer {
        check(isListPerSource) { "Nobody is asked yet" }
        val at = stamp() ?: return ChildAnswer.WRONG_CLOCK
        return withContext(ioContext) {
            database.transactionWithResult {
                val sources = database.sourceQueries.selectAll().executeAsList().map { it.id }
                when {
                    database.profileQueries.selectIsChild(childId).executeAsOneOrNull() != true || sourceId !in sources -> ChildAnswer.GONE
                    profiles.isLocked(pass) -> ChildAnswer.LOCKED
                    else -> {
                        val now = wall.now().toEpochMilliseconds()
                        val before = ChildrenHeldBefore(database).run { note(now); read() }
                        val answers = database.childSources()
                        // Whether another device settled it is not known until the vault is read.
                        if (!answers.isMarked(childId) && !HeldChildren(database).areHeld()) {
                            val shown = sources.filterTo(HashSet()) { answers.accessOf(childId, it, before, isListPerSource) == ChildAccess.SHOWN }
                            if (shown.isEmpty()) keep(OverlayField(recordOf(childId), SOURCES_SET, OverlayValue.Text(""), at)) else database.markSettled(childId, shown, now)
                        }
                        keep(OverlayField(recordOf(childId), ChildSources.fieldOf(sourceId), OverlayValue.Integer(if (isAllowed) 1 else 0), at))
                        // The next merge would have what was refused of them close it again, though the parent just answered: nobody can answer about those any more.
                        if (isAllowed) {
                            answers.liftedBy(childId, sourceId, at, database.deleted(OverlayRecord.DeletedSources), database.deleted(OverlayRecord.DeletedProfiles)).forEach { keep(OverlayField(recordOf(childId), ChildSources.fieldOf(it), OverlayValue.Integer(1), at)) }
                        }
                        ChildAnswer.DONE
                    }
                }
            }
        }
    }

    /**
     * [ProfileStore.createChild], with every source there is now: the parent who makes it is asked about those that come later. What says so goes before the profile itself, for no device to
     * have the one without the other.
     */
    suspend fun createChild(name: String, secret: PinSecret, pass: PinPass? = null): ChildCreation {
        if (!isListPerSource) return withContext(ioContext) { created(profiles.createChild(name, secret, pass)) }
        val at = stamp() ?: return ChildCreation.WrongClock
        return withContext(ioContext) {
            database.transactionWithResult {
                if (profiles.isLocked(pass)) return@transactionWithResult ChildCreation.Locked
                // Before it is there: this one was not here before.
                ChildrenHeldBefore(database).note(wall.now().toEpochMilliseconds())
                val id = newId()
                keep(OverlayField(recordOf(id), SOURCES_SET, OverlayValue.Text(""), at))
                database.sourceQueries.selectAll().executeAsList().forEach { keep(OverlayField(recordOf(id), ChildSources.fieldOf(it.id), OverlayValue.Integer(1), at)) }
                created(ProfileStore(database, wall, newId = { id }).createChild(name, secret, pass))
            }
        }
    }

    /** Null when the time of the device is wrong. */
    private suspend fun stamp(): Hlc? = (clock().stampAsAuthor(guard()) as? AuthoredStamp.Stamped)?.hlc

    private fun created(id: String?) = if (id == null) ChildCreation.Locked else ChildCreation.Created(id)

    /** One at a time: they are told in the order they are written in. */
    private fun keep(field: OverlayField) = OverlayRows(database).keepFields(listOf(field), isOwn = true)

    private fun QorvelDatabase.deleted(record: OverlayRecord.Deletions): Set<String> = overlaySetQueries.selectElements(record.encode()).executeAsList().mapNotNullTo(HashSet(), record::idOf)

    private fun recordOf(childId: String) = OverlayRecord.ChildAnswers(childId).encode()
}
