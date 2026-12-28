package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.changes
import kotlin.time.Clock
import kotlinx.coroutines.flow.Flow

/**
 * The devices of a vault that this one had its storage refuse, which is for good: one that the user keeps after all has its place and exchanges nothing, until it comes back as another device,
 * with an identifier and keys of its own. They are kept past the end of the app, for the user to be told. All of it is to be called on the thread of the database.
 */
internal class CutOffDevices(private val database: QorvelDatabase, private val wall: Clock) {
    private val settings = database.deviceSettingQueries

    /** Now, then each time they may have changed. */
    val changes: Flow<Unit> = settings.selectByKey(KEY).changes()

    /** Those of [vault], named as in the list of its devices, whether they have their place there or not. */
    fun of(vault: String): Set<String> {
        val held = settings.selectByKey(KEY).executeAsOneOrNull()?.value_?.split(' ') ?: return emptySet()
        return if (held.first() == vault) held.drop(1).toSet() else emptySet()
    }

    /** To be called before the storage is asked: it may do so without its answer coming. Gives those of [devices] that were not refused before. */
    fun note(vault: String, devices: Set<String>): Set<String> = database.transactionWithResult {
        val former = of(vault)
        val added = devices - former
        if (added.isNotEmpty()) keep(vault, former + added)
        added
    }

    /** The storage said that it refuses none of [devices]. */
    fun forget(vault: String, devices: Set<String>) = database.transaction {
        val former = of(vault)
        if (former.any { it in devices }) keep(vault, former - devices)
    }

    private fun keep(vault: String, devices: Set<String>) =
        if (devices.isEmpty()) settings.deleteByKey(KEY) else settings.replace(KEY, (listOf(vault) + devices).joinToString(" "), wall.now().toEpochMilliseconds())

    private companion object {
        /** With the ones that are to leave: what a device keeps beside its settings is told by what is before the colon. */
        const val KEY = "${PendingRemovals.KEY}:cut"
    }
}
