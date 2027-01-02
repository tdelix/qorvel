package io.github.zimbrel.qorvel.core.profile

import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.overlay.ChildSources
import io.github.zimbrel.qorvel.core.overlay.HeldBefore
import io.github.zimbrel.qorvel.core.overlay.OverlayPath
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.OverlayRows
import io.github.zimbrel.qorvel.core.overlay.childSources
import io.github.zimbrel.qorvel.core.sync.HeldChildren
import io.github.zimbrel.qorvel.core.sync.Outbox

/**
 * The children and the sources that this device had as it first ran a version with a list for each source: these children go on seeing these sources, which nobody was asked about. In a transaction.
 */
internal class ChildrenHeldBefore(private val database: QorvelDatabase) {
    private val settings = database.deviceSettingQueries

    /** Null as long as [note] was not called. */
    fun read(): HeldBefore? {
        fun idsOf(key: String) = settings.selectByKey(key).executeAsOneOrNull()?.value_?.let { if (it.isEmpty()) emptySet() else OverlayPath.decode(it).toSet() }
        return HeldBefore(idsOf(CHILDREN) ?: return null, idsOf(SOURCES) ?: return null)
    }

    /** Notes them at [now], once and for all, be there none: it comes before anything is told to the others or read of them, and before any list is made. */
    fun note(now: Long) {
        if (read() != null) return
        settings.replace(CHILDREN, OverlayPath.encode(database.profileQueries.selectAll().executeAsList().filter { it.is_child }.map { it.id }.sorted()), now)
        settings.replace(SOURCES, OverlayPath.encode(database.sourceQueries.selectAll().executeAsList().map { it.id }.sorted()), now)
    }

    /**
     * Tells the others which sources these children had, at [now]: from then on, any other one waits for a parent. To be called once all that the others told is read, or without a vault. It
     * says nothing of a child that was settled already, itself or one that it was merged with; nor when there was no source, for that would close those that another device has.
     */
    fun settle(now: Long) {
        val before = read()?.takeIf { it.profiles.isNotEmpty() && it.sources.isNotEmpty() } ?: return
        if (HeldChildren(database).areHeld()) return
        val children = database.profileQueries.selectAll().executeAsList().filter { it.is_child && it.id in before.profiles }.map { it.id }.ifEmpty { return }
        val answers = database.childSources()
        children.filterNot(answers::isSettled).forEach { database.markSettled(it, before.sources, now) }
    }

    private companion object {
        const val CHILDREN = "children_before"
        const val SOURCES = "sources_before"
    }
}

/** Writes that the child's profile [childId] is settled, and had [sources] by then, for the others to be told from [now] on. In a transaction. */
internal fun QorvelDatabase.markSettled(childId: String, sources: Set<String>, now: Long) {
    val mark = ChildSources.markOf(childId, sources)
    // The clock value of the mark is no time: it would wait since 1970.
    OverlayRows(this).keepFields(listOf(mark), isOwn = false)
    Outbox(this).note(listOf(OverlayRecord.ChildAnswers(childId).encode() to mark.field), emptyList(), now)
}
