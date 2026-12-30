package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.EpgMatchStore
import io.github.zimbrel.qorvel.core.db.Source
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.db.SourceStore
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.address
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.overlay.AuthorClockGuard
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.HlcResult
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlayRows
import io.github.zimbrel.qorvel.core.overlay.SAID
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.SharedTables
import io.github.zimbrel.qorvel.core.overlay.toField
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ProfileChange
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.secret.VaultStorage
import io.github.zimbrel.qorvel.core.sources.SecretField
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/**
 * Two things that are probably one, each brought by a device that did not know of the other. [keptId] was added first, on whichever device it is asked: two
 * devices that merge the same pair, neither knowing of the other, never delete both. Identifiers alone: whoever shows them reads their names.
 */
sealed interface Twins {
    val keptId: String
    val goneId: String
}

/** The same account on the same host. */
data class TwinSources(override val keptId: String, override val goneId: String) : Twins

/** Two profiles of one name, both a child's or neither. */
data class TwinProfiles(override val keptId: String, override val goneId: String) : Twins

/** Which of two sources tells the one that stays its address and what opens it, as one: they work together. */
enum class TwinAccess { OF_KEPT, OF_GONE }

/** What became of a merge. */
enum class TwinMerge {
    DONE,

    /** The sources have not the same password, or serial number, and nobody said which one is right ([TwinAccess]). Both are there still: nothing changed. */
    ACCESS_TO_CHOOSE,

    /** They are no twins, or no longer: one of them is gone, was changed, or someone said that they are not the same. Nothing changed. */
    NOT_TWINS,

    /** One of the profiles asks for a PIN that was not given, or the child's in use does: nothing changed. */
    LOCKED,

    /** The clock of the device is wrong: nothing changed. */
    CLOCK_REFUSED,
}

/**
 * The sources and the profiles that a household has twice once its devices share what each had before: proposed, never merged alone. What is compared, the
 * account of a source above all, stays in here: neither a proposal nor an error tells it.
 *
 * Nothing is asked of a source, and nothing starts it but its caller. Merging outdates the lists of the profiles, which are made again where they always are.
 *
 * @param ioContext where everything is read, compared and written, behind the screen.
 */
class TwinStore(
    private val database: QorvelDatabase,
    private val secrets: CipherSecretVault,
    private val registry: SourceRegistry,
    private val sources: SourceStore,
    private val profiles: ProfileStore,
    private val matcher: EpgMatchStore,
    private val clock: HybridLogicalClock,
    private val guard: AuthorClockGuard,
    private val settings: DeviceSettingStore,
    private val ioContext: CoroutineContext,
) {
    private val tables = SharedTables(database)
    private val rows = OverlayRows(database)

    /** What to propose, the sources first. Nothing without a vault: a device that shares nothing has what its user gave it. */
    suspend fun proposed(): List<Twins> = withContext(ioContext) {
        if (database.vaultQueries.selectOne().executeAsOneOrNull() == null) emptyList() else twinSources() + twinProfiles()
    }

    /** Keeps that [twins] are not the same, for good: they are not proposed again, on any device. */
    suspend fun refuse(twins: Twins): TwinMerge = registry.alone {
        val now = (clock.now() as? HlcResult.Issued)?.hlc ?: return@alone TwinMerge.CLOCK_REFUSED
        withContext(ioContext) {
            // The secrets are not read in a transaction; those of a source do not change meanwhile.
            val sources = if (twins is TwinSources) twinSources() else emptyList()
            database.transactionWithResult {
                if (twins !in if (twins is TwinSources) sources else twinProfiles()) return@transactionWithResult TwinMerge.NOT_TWINS
                say(twins, SharedRecord::apartKeyOf, now)
                TwinMerge.DONE
            }
        }
    }

    private fun say(twins: Twins, keyOf: (String) -> String, at: Hlc) =
        rows.keepFields(listOf(OverlayField(recordOf(twins.keptId, twins is TwinSources).encode(), keyOf(twins.goneId), SAID, at)), isOwn = true)

    /**
     * Gives the source that stays all that the household and every profile gave the other one, what they watched of it and the guides the user linked to it,
     * then deletes that one for every device. The one that stays keeps its name and its settings; of what was given to both, the last stays. [access] is what
     * the user answered to [TwinMerge.ACCESS_TO_CHOOSE], null as long as nothing was asked.
     */
    suspend fun merge(twins: TwinSources, access: TwinAccess? = null): TwinMerge {
        val outcome = registry.alone {
            if (secrets.storage == VaultStorage.MEMORY_ONLY || twins !in withContext(ioContext) { twinSources() }) return@alone TwinMerge.NOT_TWINS
            val (kept, gone) = listOf(twins.keptId, twins.goneId).map { fieldsOf(it) }
            if (access == null && OPENING.any { kept[it] != gone[it] }) return@alone TwinMerge.ACCESS_TO_CHOOSE
            val now = (clock.now() as? HlcResult.Issued)?.hlc ?: return@alone TwinMerge.CLOCK_REFUSED
            val taken = if (access == TwinAccess.OF_GONE) mapOf(twins.keptId to gone.mapKeys { (field, _) -> field.fieldName }) else emptyMap()
            secrets.replacing(taken + (twins.goneId to emptyMap())) { ciphers ->
                database.transaction {
                    say(twins, SharedRecord::mergedKeyOf, now)
                    val recent = RecentOnes(database, settings)
                    TwinRows(database, settings, now.physicalMillis, guard.earliest()).moveSource(twins.goneId, twins.keptId)
                    recent.follow(mapOf(twins.goneId to twins.keptId), emptyMap())
                    ciphers[twins.keptId]?.let { takeAccess(twins, it) }
                    sources.delete(twins.goneId)
                }
                true
            }
            TwinMerge.DONE
        }
        // The merge is done, whatever becomes of this: its channels are matched when their guide is next read.
        if (outcome == TwinMerge.DONE) runCatching { matcher.rematch(twins.keptId) }
        return outcome
    }

    /** The source that stays is found where the other one is, and opened by [cipher], what the vault encrypted of that one for it. */
    private fun takeAccess(twins: TwinSources, cipher: ByteArray) {
        val (kept, gone) = listOf(twins.keptId, twins.goneId).map { checkNotNull(sources.get(it)) }
        sources.update(kept.id, kept.name, gone.address(), kept.stream_format_override, newSecrets = true)
        sources.putSecret(kept.id, cipher)
    }

    /**
     * As for the sources: the profile that stays keeps its name, its PIN, its cap, its languages and its colours. The other one is deleted under the
     * rules of [ProfileStore.deleteInto], hence [passes].
     */
    suspend fun merge(twins: TwinProfiles, vararg passes: PinPass): TwinMerge {
        val now = (clock.now() as? HlcResult.Issued)?.hlc ?: return TwinMerge.CLOCK_REFUSED
        return withContext(ioContext) {
            database.transactionWithResult {
                if (twins !in twinProfiles()) return@transactionWithResult TwinMerge.NOT_TWINS
                val change = profiles.deleteInto(twins.keptId, twins.goneId, passes.asList()) {
                    say(twins, SharedRecord::mergedKeyOf, now)
                    val recent = RecentOnes(database, settings)
                    TwinRows(database, settings, now.physicalMillis, guard.earliest()).moveProfile(twins.goneId, twins.keptId)
                    recent.follow(emptyMap(), mapOf(twins.goneId to twins.keptId))
                }
                if (change == ProfileChange.DONE) TwinMerge.DONE else TwinMerge.LOCKED
            }
        }
    }

    private suspend fun twinSources(): List<TwinSources> {
        // One just added is taken back when its first import fails.
        val known = sources.all().filterNot { tables.isUntold(it.id) }.sortedWith(compareBy({ it.created_at }, { it.id }))
        return twins(known.mapNotNull { source -> accountOf(source)?.let { source.id to it } }, isSource = true, ::TwinSources)
    }

    /** What two sources have in common when they are one, null when this device cannot tell. */
    private suspend fun accountOf(source: Source): List<String>? {
        val host = source.host ?: return null
        val account = when (val opened = SourceSecrets.of(source.type, fieldsOf(source.id)) ?: return null) {
            is SourceSecrets.Xtream -> opened.username
            is SourceSecrets.Stalker -> opened.mac.uppercase()
            // Its address is all that tells who asks for it.
            is SourceSecrets.M3u -> opened.listUrl
            is SourceSecrets.ListFile -> return null
        }
        // A panel answers at several ports, with and without encryption.
        return listOf(source.type.name, SourceAddress.hostNameOf(host).lowercase(), account)
    }

    private suspend fun fieldsOf(sourceId: String): Map<SecretField, String> =
        SecretField.entries.mapNotNull { field -> secrets.get(field.keyOf(sourceId))?.let { field to it } }.toMap()

    // A child's and an adult's of one name are not one: the locks of the child would go.
    private fun twinProfiles(): List<TwinProfiles> = database.profileQueries.selectAll().executeAsList().sortedWith(compareBy({ it.created_at }, { it.id }))
        .let { all -> twins(all.map { it.id to (it.name.trim().lowercase() to it.is_child) }, isSource = false, ::TwinProfiles) }

    /** Each of [known], the oldest first with what tells them apart, with the first one before it that is the same. */
    private fun <T> twins(known: List<Pair<String, Any>>, isSource: Boolean, pair: (keptId: String, goneId: String) -> T): List<T> =
        known.mapIndexedNotNull { index, (id, traits) ->
            known.take(index).firstOrNull { (older, its) -> its == traits && !isApart(older, id, isSource) }?.let { (older, _) -> pair(older, id) }
        }

    private fun isApart(older: String, id: String, isSource: Boolean): Boolean =
        database.overlayFieldQueries.selectField(recordOf(older, isSource).encode(), SharedRecord.apartKeyOf(id)).executeAsOneOrNull()?.toField()?.value == SAID

    private fun recordOf(keptId: String, isSource: Boolean): SharedRecord = if (isSource) SharedRecord.SourceTwins(keptId) else SharedRecord.ProfileTwins(keptId)

    private companion object {
        /** What opens an account beside what tells which one it is ([accountOf]). */
        val OPENING = listOf(SecretField.PASSWORD, SecretField.SERIAL_NUMBER)
    }
}
