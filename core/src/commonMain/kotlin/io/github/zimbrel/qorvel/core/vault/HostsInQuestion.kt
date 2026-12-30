package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.sync.AskedOutHosts
import io.github.zimbrel.qorvel.core.sync.PendingRemovals
import io.github.zimbrel.qorvel.core.sync.TakenOutHere
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

/**
 * The devices that let this one in the vault of [household] after the user had asked from here that they leave it. None leaves by itself: the user is asked again, until an answer is given, and past
 * the end of the app.
 *
 * @param askAgain has the storage asked at once, though it was left alone, as one is to be taken out.
 */
class HostsInQuestion(private val database: QorvelDatabase, private val household: HouseholdVault, clock: Clock, private val ioContext: CoroutineContext, private val askAgain: () -> Unit) {
    private val hosts = AskedOutHosts(database, clock)
    private val removals = PendingRemovals(database, clock, ioContext)
    private val takenOut = TakenOutHere(database, clock)

    /** Those that have their place still, now, then each time something changes. */
    val all: Flow<List<VaultMember>> = combine(household.memberChanges(), removals.all, hosts.changes) { _, leaving, _ ->
        val asked = household.place()?.let { hosts.of(it.vault) }.orEmpty()
        if (asked.isEmpty()) emptyList() else household.members().filter { it.id in asked && it.isActive && !it.isThisOne && Identifier.parse(it.id) !in leaving }.map { it.copy(name = it.name.unquoted()) }
    }.distinctUntilChanged().flowOn(ioContext)

    /** The user does not want [host] out any more, whatever was to take it out. */
    suspend fun keep(host: String) {
        val id = requireNotNull(Identifier.parse(host)) { "not a device" }
        val vault = household.place()?.vault
        withContext(ioContext) {
            database.transaction {
                removals.keep(setOf(id))
                if (vault != null) takenOut.forget(vault, setOf(host))
            }
        }
    }

    /** Takes [device] out of the vault, by the exchanges that follow. */
    suspend fun remove(device: String) {
        val id = requireNotNull(Identifier.parse(device)) { "not a device" }
        require(id != household.nameOf(household.deviceId)) { "this device does not take itself out" }
        val vault = household.place()?.vault
        withContext(ioContext) {
            database.transaction {
                removals.note(setOf(id))
                if (vault != null) takenOut.note(vault, setOf(device))
            }
        }
        askAgain()
    }
}
