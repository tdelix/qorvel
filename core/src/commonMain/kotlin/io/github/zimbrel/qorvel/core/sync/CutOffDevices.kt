package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.changes
import kotlin.time.Clock
import kotlinx.coroutines.flow.Flow

/**
 * The devices of a vault that this one had its storage refuse, which is for good: one that the user keeps after all has its place and exchanges nothing, until it comes back as another device,
 * with an identifier and keys of its own. They are kept past the end of the app, for the user to be told. Those that the storage was asked to refuse, and did not answer for, are told apart:
 * it may have done so. All of it is to be called on the thread of the database.
 */
internal class CutOffDevices(private val database: QorvelDatabase, private val wall: Clock) {
    private val settings = database.deviceSettingQueries

    /** Now, then each time they may have changed. */
    val changes: Flow<Unit> = settings.selectByKey(KEY).changes()

    /** Those of [vault] that the storage refuses, named as in the list of its devices, whether they have their place there or not. */
    fun of(vault: String): Set<String> = held(vault).filterNotTo(LinkedHashSet()) { it.endsWith(DOUBT) }

    /** Those of [vault] that it may refuse. */
    fun doubtful(vault: String): Set<String> = held(vault).filter { it.endsWith(DOUBT) }.mapTo(LinkedHashSet()) { it.removeSuffix(DOUBT) }

    /** To be called before the storage is asked: it may do so without its answer coming. Gives those of [devices] that nothing was said of before. */
    fun doubt(vault: String, devices: Set<String>): Set<String> = database.transactionWithResult {
        val added = devices - of(vault) - doubtful(vault)
        if (added.isNotEmpty()) keep(vault, held(vault) + added.map { it + DOUBT })
        added
    }

    /** The storage refuses [devices]. */
    fun note(vault: String, devices: Set<String>) = database.transaction {
        val former = held(vault)
        val next = former - devices.map { it + DOUBT }.toSet() + devices
        if (next != former) keep(vault, next)
    }

    /** The storage said that it refuses none of [devices]. */
    fun forget(vault: String, devices: Set<String>) = database.transaction {
        val former = held(vault)
        val next = former - devices - devices.map { it + DOUBT }.toSet()
        if (next != former) keep(vault, next)
    }

    private fun held(vault: String): Set<String> {
        val held = settings.selectByKey(KEY).executeAsOneOrNull()?.value_?.split(' ') ?: return emptySet()
        return if (held.first() == vault) held.drop(1).toSet() else emptySet()
    }

    private fun keep(vault: String, devices: Set<String>) =
        if (devices.isEmpty()) settings.deleteByKey(KEY) else settings.replace(KEY, (listOf(vault) + devices).joinToString(" "), wall.now().toEpochMilliseconds())

    private companion object {
        /** With the ones that are to leave: what a device keeps beside its settings is told by what is before the colon. */
        const val KEY = "${PendingRemovals.KEY}:cut"
        const val DOUBT = "?"
    }
}
