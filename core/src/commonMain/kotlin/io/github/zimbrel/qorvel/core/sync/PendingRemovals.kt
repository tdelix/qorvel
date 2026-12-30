package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.changes
import io.github.zimbrel.qorvel.core.vault.Doubt
import io.github.zimbrel.qorvel.core.vault.JoinTries
import io.github.zimbrel.qorvel.core.vault.OpenedVault
import io.github.zimbrel.qorvel.core.vault.PlacesChosen
import io.github.zimbrel.qorvel.core.vault.of
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock

/**
 * The devices that the user takes out of the vault, until they are out of it. This device alone keeps them, so that neither a storage that does not
 * answer nor the end of the app has the user believe that a lost device is out when it is not.
 *
 * One that the user kept since, by a try to take the vault back or to join it with the 24 words, is not one of them while it is not known what became of that try: the last word holds. See [settle].
 */
internal class PendingRemovals(private val database: QorvelDatabase, private val wall: Clock, private val ioContext: CoroutineContext) {
    private val settings = database.deviceSettingQueries
    private val tries = JoinTries(database, wall, ioContext)
    private val takenOut = TakenOutHere(database, wall)
    private val hosts = AskedOutHosts(database, wall)

    val all: Flow<Set<Identifier>> = merge(settings.selectByKey(KEY).changes(), tries.choices).map { inForce() }.distinctUntilChanged().flowOn(ioContext)

    suspend fun current(): Set<Identifier> = withContext(ioContext) { inForce() }

    /** Each time the user said something of the devices by a try with the words, until [settle]. */
    val choices: Flow<Unit> = tries.choices.map { tries.heldChoice() }.distinctUntilChanged().filterNotNull().map { }.flowOn(ioContext)

    /** Those that the user wants out: these, and those that the last try with the words was to take out, which are asked for once it is known that it came to nothing. */
    suspend fun wanted(): Set<Identifier> = withContext(ioContext) { database.transactionWithResult { inForce() + chosenHere()?.takenOut().orEmpty() } }

    /** Those of them that have a place in [vault], but for this device: they know the key of what would leave now. */
    suspend fun leaving(vault: OpenedVault): Set<Identifier> = vault.activeAmong(wanted())

    suspend fun add(devices: Set<Identifier>) = withContext(ioContext) { database.transaction { note(devices) } }

    /** The same, in a transaction. What was said before to keep them counts no more. */
    fun note(devices: Set<Identifier>) {
        write(held() + devices)
        val names = devices.mapTo(HashSet()) { "$it" }
        hosts.forget(names)
        chosenHere()?.without(names)?.let(tries::write)
    }

    /** The user keeps [devices], in a transaction: neither what was asked for before nor a try with the words that is not over takes them out. */
    fun keep(devices: Set<Identifier>) {
        write(held() - devices)
        val names = devices.mapTo(HashSet()) { "$it" }
        hosts.forget(names)
        chosenHere()?.keeping(names)?.let(tries::write)
    }

    suspend fun remove(devices: Set<Identifier>) = withContext(ioContext) { database.transaction { write(held() - devices) } }

    /**
     * This device has its place in the vault, with the keyring in force: whatever became of the last try with the words, nothing more comes of it. Those that it kept are asked to leave no more, and
     * those that the user took out by it are, if they are among [stillIn], given these. One that was only proposed to leave is not one of them. One that the user is still to be asked about, and that stayed
     * by itself, is asked about after. True when that changes who is to leave.
     */
    suspend fun settle(stillIn: (Set<Identifier>) -> Set<Identifier>): Boolean = withContext(ioContext) {
        database.transactionWithResult {
            val chosen = chosenHere() ?: return@transactionWithResult false
            val before = inForce()
            val leaving = stillIn(chosen.takenOut())
            val proposed = stillIn(chosen.along.mapNotNullTo(LinkedHashSet(), Identifier::parse)) - before
            hosts.forget(chosen.takenOut().mapTo(HashSet()) { "$it" })
            takenOut.forget(chosen.vault, (chosen.shown - chosen.leaving) + proposed.map { "$it" } - hosts.of(chosen.vault))
            takenOut.add(chosen.vault, leaving.mapTo(LinkedHashSet()) { "$it" }, chosen.confirmed.of(Doubt.GUEST))
            write(before + leaving)
            tries.dropChosen()
            inForce() != before
        }
    }

    /** What the user said by the last try with the words, when that was of the vault there is here. */
    private fun chosenHere(): PlacesChosen? = tries.heldChoice()?.takeIf { it.vault == database.vaultQueries.selectOne().executeAsOneOrNull()?.let { row -> "${Identifier(row.vault_id)}" } }

    /** But for those that were only proposed to leave. */
    private fun PlacesChosen.takenOut(): Set<Identifier> = (leaving - along).mapNotNullTo(LinkedHashSet(), Identifier::parse)

    private fun inForce(): Set<Identifier> = held().let { held ->
        if (held.isEmpty()) return held
        val chosen = chosenHere() ?: return held
        held.filterNotTo(LinkedHashSet()) { "$it" in chosen.shown && "$it" !in chosen.leaving }
    }

    private fun write(devices: Set<Identifier>) {
        if (devices.isEmpty()) settings.deleteByKey(KEY) else settings.replace(KEY, devices.joinToString(" "), wall.now().toEpochMilliseconds())
    }

    private fun held(): Set<Identifier> = settings.selectByKey(KEY).executeAsOneOrNull()?.value_.orEmpty().split(' ').mapNotNullTo(LinkedHashSet(), Identifier::parse)

    internal companion object {
        const val KEY = "vault_leaving_devices"
    }
}

/** Those of [devices] that have a place in this vault, but for this one. */
internal fun OpenedVault.activeAmong(devices: Set<Identifier>): Set<Identifier> =
    keyring.body.devices.filter { it.isActive && it.identifier != author && it.identifier in devices }.mapTo(HashSet()) { it.identifier }
