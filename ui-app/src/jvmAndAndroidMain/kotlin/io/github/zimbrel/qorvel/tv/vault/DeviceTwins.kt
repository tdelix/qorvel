package io.github.zimbrel.qorvel.tv.vault

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.EpgMatchStore
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.db.SourceStore
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.overlay.AuthorClockGuard
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.sync.TwinAccess
import io.github.zimbrel.qorvel.core.sync.TwinMerge
import io.github.zimbrel.qorvel.core.sync.TwinProfiles
import io.github.zimbrel.qorvel.core.sync.TwinSources
import io.github.zimbrel.qorvel.core.sync.TwinStore
import io.github.zimbrel.qorvel.core.sync.Twins
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the twins are found in and merged with: the very ones of the app. */
class TwinParts(
    val database: QorvelDatabase,
    val secrets: CipherSecretVault,
    val registry: SourceRegistry,
    val matcher: EpgMatchStore,
    val clock: HybridLogicalClock,
    val guard: AuthorClockGuard,
)

/** What a merge changes of what the app shows and plays. */
interface TwinsInTheApp {
    fun pin(profileId: String): PinSource

    /** Runs [merge] once what plays of [sources] is stopped and its connection closed, and lets nothing of them play meanwhile. */
    suspend fun aside(sources: Set<String>, merge: suspend () -> Unit)

    /** The two sources are one from now on, [keptId]. */
    suspend fun merged(keptId: String, goneId: String)

    /** Runs [merge], which says whether the two profiles are one from now on, with nothing else written for a profile; the one in use may be another then. */
    suspend fun mergingProfiles(goneId: String, merge: suspend () -> Boolean)
}

/** The twins of this device. [inUse] is the profile that is watching; [synced] waits until all that was to be sent to the other devices and read from them is. */
class DeviceTwins(
    private val scope: CoroutineScope,
    private val app: TwinsInTheApp,
    private val inUse: () -> ViewerProfile?,
    private val clock: Clock,
    private val ioContext: CoroutineContext,
    private val synced: suspend () -> Unit = { awaitCancellation() },
    private val parts: suspend () -> TwinParts,
) : HouseholdTwins {
    /** Counts what was decided of them: nothing of the sources nor of the profiles tells that both are kept. */
    private val decided = MutableStateFlow(0)

    private suspend fun store() = parts().run {
        TwinStore(database, secrets, registry, SourceStore(database, this@DeviceTwins.clock), profiles(), matcher, clock, guard, DeviceSettingStore(database, this@DeviceTwins.clock), ioContext)
    }

    private fun TwinParts.profiles() = ProfileStore(database, this@DeviceTwins.clock)

    override val areThere: Flow<Boolean> = flow {
        val parts = parts()
        val store = store()
        emitAll(combine(parts.registry.observe(), parts.profiles().follow(), decided) { _, _, _ -> }.conflate().map { store.proposed().isNotEmpty() })
    }.catch { emit(false) }.distinctUntilChanged().flowOn(ioContext)

    override val toTell: Flow<Boolean> = flow {
        synced()
        emitAll(areThere.map { it && !isTold() })
    }.catch { emit(false) }.distinctUntilChanged().flowOn(ioContext)

    /** For the vault it is in: with another one, there are other twins. */
    private suspend fun isTold(): Boolean = parts().database.let { DeviceSettingStore(it, clock).get(TOLD) == vaultIn(it) }

    override fun told() {
        scope.launch {
            orNull {
                val database = parts().database
                withContext(ioContext) { vaultIn(database)?.let { DeviceSettingStore(database, clock).put(TOLD, it) } }
            }
        }
    }

    private fun vaultIn(database: QorvelDatabase): String? = database.vaultQueries.selectOne().executeAsOneOrNull()?.vault_id?.contentToString()

    override suspend fun find(): FoundTwins? = orNull {
        val parts = parts()
        val proposed = store().proposed()
        val sources = parts.registry.all().associateBy { it.id }
        withContext(ioContext) {
            val profiles = parts.profiles().all().associateBy { it.id }
            val created = parts.database.profileQueries.selectAll().executeAsList().associate { it.id to Instant.fromEpochMilliseconds(it.created_at) }
            fun source(id: String) = sources[id]?.let { Twin(id, it.name, Instant.fromEpochMilliseconds(it.created_at)) }
            fun profile(id: String) = profiles[id]?.let { Twin(id, it.name, created.getValue(id), it.hasPin) }
            val pairs = proposed.mapNotNull { twins ->
                val (kept, gone) = listOf(twins.keptId, twins.goneId).map { if (twins is TwinSources) source(it) else profile(it) }
                // One may have gone since they were compared.
                if (kept == null || gone == null) null else TwinPair(twins, kept, gone, isBySerial = sources[twins.keptId]?.type == SourceType.STALKER)
            }
            FoundTwins(pairs, lockOf(profiles.values))
        }
    }

    /** The profile in use, when it has to give its PIN for what holds for the whole household: a child's always, that of an adult who has one where there is a child's. */
    private fun lockOf(profiles: Collection<ViewerProfile>): String? {
        val viewer = inUse() ?: return null
        val isLocked = viewer.isChild || profiles.any { it.isChild } && profiles.any { it.id == viewer.id && it.hasPin }
        return viewer.id.takeIf { isLocked }
    }

    private suspend fun isOpenWith(passes: Collection<PinPass>): Boolean {
        val profiles = parts().profiles()
        val lock = withContext(ioContext) { lockOf(profiles.all()) }
        return lock == null || passes.any { it.profileId == lock }
    }

    override fun merge(twins: Twins, access: TwinAccess?, passes: Collection<PinPass>): Deferred<TwinMerge?> = deciding(passes) {
        var end: TwinMerge? = null
        when (twins) {
            is TwinSources -> {
                try {
                    app.aside(setOf(twins.keptId, twins.goneId)) {
                        // Begun, it goes to its end, and the app with it: what is said of it has to be true.
                        withContext(NonCancellable) {
                            end = store().merge(twins, access)
                            if (end == TwinMerge.DONE) app.merged(twins.keptId, twins.goneId)
                        }
                    }
                } catch (e: Exception) {
                    // Something may play since, which gives up what is over.
                    if (end == null) throw e
                }
            }
            is TwinProfiles -> app.mergingProfiles(twins.goneId) {
                end = store().merge(twins, *passes.toTypedArray())
                end == TwinMerge.DONE
            }
        }
        end
    }

    override fun keepBoth(twins: Twins, passes: Collection<PinPass>): Deferred<TwinMerge?> = deciding(passes) {
        store().refuse(twins)
    }

    override fun pin(profileId: String): PinSource = app.pin(profileId)

    private fun deciding(passes: Collection<PinPass>, decide: suspend () -> TwinMerge?): Deferred<TwinMerge?> = scope.async {
        orNull { if (isOpenWith(passes)) decide() else TwinMerge.LOCKED }.also { decided.update { it + 1 } }
    }

    /** A connection that stays open gives the merge up as a cancellation does, though nobody cancelled it. */
    private suspend fun <T> orNull(step: suspend () -> T): T? = try {
        step()
    } catch (_: CancellationException) {
        currentCoroutineContext().ensureActive()
        null
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val TOLD = "twins_told"
    }
}
