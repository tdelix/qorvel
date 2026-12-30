package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.changes
import kotlin.time.Clock
import kotlinx.coroutines.flow.Flow

/**
 * The devices that let this one in though the user had asked from here that they leave. They keep their place until the user says again whether they are to leave: that is asked past the end of the
 * app. All of it is to be called on the thread of the database, and what writes in a transaction.
 */
internal class AskedOutHosts(database: QorvelDatabase, private val wall: Clock) {
    private val settings = database.deviceSettingQueries

    /** Now, then each time they may have changed. */
    val changes: Flow<Unit> = settings.selectByKey(KEY).changes()

    /** Those of [vault], named as in the list of its devices. */
    fun of(vault: String): Set<String> = held().let { if (it.firstOrNull() == vault) it.drop(1).toSet() else emptySet() }

    /** Those of [vault] that were not answered for yet stay in question too. */
    fun add(vault: String, host: String) = keep(vault, of(vault) + host)

    /** Something was said of [devices]. */
    fun forget(devices: Set<String>) {
        val held = held()
        if (held.any { it in devices }) keep(held.first(), held.drop(1).toSet() - devices)
    }

    private fun held(): List<String> = settings.selectByKey(KEY).executeAsOneOrNull()?.value_?.split(' ').orEmpty()

    private fun keep(vault: String, hosts: Set<String>) {
        if (hosts.isEmpty()) settings.deleteByKey(KEY) else settings.replace(KEY, (listOf(vault) + hosts).joinToString(" "), wall.now().toEpochMilliseconds())
    }

    private companion object {
        /** As that of [TakenOutHere]. */
        const val KEY = "${PendingRemovals.KEY}:hosts"
    }
}
