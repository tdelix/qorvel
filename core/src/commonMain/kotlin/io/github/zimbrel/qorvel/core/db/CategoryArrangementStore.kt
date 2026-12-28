package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.overlay.CategoryArrangement
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.TitleCategory
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.core.overlay.additionsOf
import io.github.zimbrel.qorvel.core.overlay.positionsOf
import io.github.zimbrel.qorvel.core.overlay.toField
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/** Reads how the profiles arranged the categories of the movies and of the series; [io.github.zimbrel.qorvel.core.overlay.ProfileOverlay] writes it. */
class CategoryArrangementStore(private val database: QorvelDatabase, private val ioContext: CoroutineContext) {

    /** How [profileId] arranged the categories of [kind] of [sourceId]; what it said of one that is gone stays, for when it comes back. */
    suspend fun read(profileId: String, kind: TitleKind, sourceId: String): CategoryArrangement = withContext(ioContext) {
        fun Any.keyHere() = (this as? TitleCategory)?.takeIf { it.kind == kind && it.sourceId == sourceId }?.key
        val order = OverlayRecord.Order(profileId, OrderContainer.TitleCategories(kind)).encode()
        database.transactionWithResult {
            CategoryArrangement(
                hidden = database.additionsOf(OverlayRecord.HiddenCategories(profileId)).keys.mapNotNullTo(HashSet()) { it.keyHere() },
                places = buildMap {
                    positionsOf(database.overlayFieldQueries.selectByRecord(order).executeAsList().associate { it.field_ to it.toField() })
                        .forEach { (item, place) -> item.keyHere()?.let { put(it, place) } }
                },
            )
        }
    }
}
