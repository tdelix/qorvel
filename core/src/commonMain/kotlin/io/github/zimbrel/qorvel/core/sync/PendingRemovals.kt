package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.changes
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock

/**
 * The devices that the user takes out of the vault, until they are out of it. This device alone keeps them, so that neither a storage that does not
 * answer nor the end of the app has the user believe that a lost device is out when it is not.
 */
internal class PendingRemovals(private val database: QorvelDatabase, private val wall: Clock, private val ioContext: CoroutineContext) {
    private val settings = database.deviceSettingQueries

    val all: Flow<Set<Identifier>> = settings.selectByKey(KEY).changes().map { held() }.distinctUntilChanged().flowOn(ioContext)

    suspend fun current(): Set<Identifier> = withContext(ioContext) { held() }

    suspend fun add(devices: Set<Identifier>) = change { it + devices }

    /** The same, in a transaction. */
    fun note(devices: Set<Identifier>) = write(held() + devices)

    suspend fun remove(devices: Set<Identifier>) = change { it - devices }

    private suspend fun change(next: (Set<Identifier>) -> Set<Identifier>) = withContext(ioContext) {
        database.transaction { write(next(held())) }
    }

    private fun write(devices: Set<Identifier>) {
        if (devices.isEmpty()) settings.deleteByKey(KEY) else settings.replace(KEY, devices.joinToString(" "), wall.now().toEpochMilliseconds())
    }

    private fun held(): Set<Identifier> = settings.selectByKey(KEY).executeAsOneOrNull()?.value_.orEmpty().split(' ').mapNotNullTo(LinkedHashSet(), Identifier::parse)

    internal companion object {
        const val KEY = "vault_leaving_devices"
    }
}
