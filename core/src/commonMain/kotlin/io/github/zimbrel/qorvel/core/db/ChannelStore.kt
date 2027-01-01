package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.classify.AdultDetector
import io.github.zimbrel.qorvel.core.classify.AdultDictionary
import io.github.zimbrel.qorvel.core.classify.ChannelDatabase
import io.github.zimbrel.qorvel.core.classify.ClassifyDictionaries
import io.github.zimbrel.qorvel.core.classify.CountryDetector
import io.github.zimbrel.qorvel.core.classify.DatabaseClassifier
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.net.Validators
import io.github.zimbrel.qorvel.core.secret.SecretVault
import io.github.zimbrel.qorvel.core.secret.decryptOrNull
import io.github.zimbrel.qorvel.core.sources.Catchup
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.StreamRef
import io.github.zimbrel.qorvel.core.sources.m3u.isWebAddress
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/** What a read of the encrypted cache gives. */
sealed interface CacheRead<out T> {
    data class Readable<T>(val value: T) : CacheRead<T>

    /**
     * A column no longer decrypts: the vault's key changed since the import (a MEMORY_ONLY vault after
     * a restart, a lost Keystore key). Not a failure: the source is to be imported again.
     */
    data object Unreadable : CacheRead<Nothing>
}

/**
 * What a list shows of a channel; [group] is the name of its group, null without one. [number] is the provider's,
 * if any. [replayDays] may be unknown of a channel that [hasReplay].
 */
data class ListedChannel(
    val key: String,
    val name: String,
    val group: String?,
    val number: Int? = null,
    val hasReplay: Boolean = false,
    val replayDays: Int? = null,
)

/** A batch of channels whose secret columns are encrypted, ready for [ChannelStore.stage]. */
class SealedChannels internal constructor(internal val rows: List<Row>) {
    internal sealed interface Row {
        val position: Int
        val channel: ReadChannel
    }

    /** [channel] is stored as it is. */
    internal class Kept(override val position: Int, override val channel: ReadChannel) : Row

    internal class Changed(
        override val position: Int,
        override val channel: ReadChannel,
        val fingerprint: String,
        val logo: ByteArray?,
        val logoDigest: String?,
        val stream: ByteArray?,
        val catchupSource: ByteArray?,
        val headers: ByteArray?,
        val isAdult: Boolean,
    ) : Row
}

/** Guide addresses encrypted by the vault, ready for [ChannelStore.commitImport]; [urls] is null when those stored are the same. */
class SealedGuides internal constructor(internal val urls: List<ByteArray>?)

/** How [ChannelStore.commitImport] ended. */
internal sealed interface ListSwap {
    /** The list is in place, with its [channels]. [isToMatch] when they, or their groups, are not those the guides were matched to. */
    class Done(val channels: Int, val isToMatch: Boolean) : ListSwap

    /** The list has [channels] only, too few to be believed yet. The one in place stays. */
    class Refused(val channels: Int) : ListSwap
}

/**
 * The cached groups and channels of the sources (tables `provider_group` and `channel`). M3U
 * stream addresses, those of the logos, `catchup-source` templates and HTTP headers are encrypted by [vault], each
 * column whole; Xtream and Stalker identifiers are stored as they are.
 *
 * An import brings the cache of its source to the list it read, whole or not at all. Encrypting suspends and the
 * download lasts, so no transaction can hold them: each batch is sealed, then staged in `channel_import`
 * in a transaction of its own, and [commitImport] puts the staged channels in place in a single one.
 *
 * Only what differs is encrypted and written: a digest of each channel under the key of the vault tells. A channel the list no longer
 * has is marked gone and kept, its key being what the overlay of the user knows it by; nothing here shows it until it is back, and it is
 * deleted after [GONE_KEPT_FOR].
 *
 * What is adult is told with the row it is written with, by the provider, by the name or by the channel database: nothing shows a
 * channel before it is known.
 *
 * The writes check nothing about the source, which may be deleted meanwhile: they go through
 * [SourceRegistry.ifUnchanged].
 */
class ChannelStore(
    private val database: QorvelDatabase,
    private val vault: SecretVault,
    private val ioContext: CoroutineContext,
    adultWords: () -> AdultDictionary = { ClassifyDictionaries.bundled.adult },
    channelDatabase: () -> ChannelDatabase = { ChannelDatabase.bundled },
) {
    private val adults by lazy { AdultDetector(adultWords()) }

    /** Read at the first import, on [ioContext]: the guide is not matched yet, the other hints tell the country. */
    private val known by lazy {
        val dictionaries = ClassifyDictionaries.bundled
        CountryDetector(dictionaries) to DatabaseClassifier(dictionaries, channelDatabase())
    }
    private val channels = database.channelQueries
    private val groups = database.providerGroupQueries
    private val staged = database.channelImportQueries
    private val guides = database.sourceGuideQueries
    private val shrunkLists = ShrunkLists(database)
    private val turnover = ChannelTurnover(database)

    /** The groups of [sourceId], in delivery order. */
    suspend fun groups(sourceId: String): List<ReadCategory> = withContext(ioContext) {
        storedGroups(sourceId)
    }

    private fun storedGroups(sourceId: String): List<ReadCategory> =
        groups.selectBySource(sourceId) { key, name, order, adult -> ReadCategory(key, name, order.toInt(), adult != 0L) }.executeAsList()

    /**
     * Makes room for an import of [sourceId], alone on it until its end. A cache that does not read is to be written whole: its
     * fingerprints say nothing of the key its columns are under.
     */
    internal suspend fun beginImport(sourceId: String) {
        clearImport(sourceId)
        if (!isReadable(sourceId)) withContext(ioContext) { channels.forgetFingerprints(sourceId) }
    }

    /**
     * Encrypts [channels], each with its position in the provider's list, but those [sourceId] has as they are. They are to be staged
     * and put in place before anything else changes the channels of the source.
     */
    suspend fun seal(sourceId: String, channels: List<IndexedValue<ReadChannel>>): SealedChannels = withContext(ioContext) {
        // The vault works on the same context: nothing suspends in between.
        traced(SEAL_SECTION) { sealed(sourceId, channels) }
    }

    private suspend fun sealed(sourceId: String, channels: List<IndexedValue<ReadChannel>>): SealedChannels {
        val known = fingerprints(sourceId, channels.map { it.value.key })
        return SealedChannels(
            channels.map { (position, channel) ->
                val fingerprint = vault.digest(channel.toComparableText())
                if (known[channel.key] == fingerprint) {
                    SealedChannels.Kept(position, channel)
                } else {
                    SealedChannels.Changed(
                        position = position,
                        channel = channel,
                        fingerprint = fingerprint,
                        logo = channel.logoUrl?.let { vault.encrypt(it) },
                        logoDigest = channel.logoUrl?.let { vault.digest(it) },
                        stream = (channel.stream as? StreamRef.Address)?.let { vault.encrypt(it.url) },
                        catchupSource = channel.catchup?.source?.let { vault.encrypt(it) },
                        headers = channel.headers.takeIf { it.isNotEmpty() }?.let { vault.encrypt(JSON.encodeToString(HEADERS, it)) },
                        isAdult = channel.adult || adults.isAdult(channel.name) || isKnownAdult(channel),
                    )
                }
            },
        )
    }

    private fun isKnownAdult(channel: ReadChannel): Boolean {
        val (countries, database) = known
        val place = countries.detect(channel.tvgCountry, channel.tvgId, group = null, name = channel.name, tvgLanguage = channel.tvgLanguage).place
        return database.classify(place, channel.tvgId, guideId = null, name = channel.name)?.isAdult == true
    }

    private fun fingerprints(sourceId: String, keys: List<String>): Map<String, String?> = buildMap {
        keys.distinct().chunked(KEYS_AT_ONCE).forEach { some ->
            channels.selectFingerprints(sourceId, some).executeAsList().forEach { put(it.key, it.fingerprint) }
        }
    }

    /** Encrypts [urls], the guides the list of [sourceId] announces, unless they are those stored. */
    suspend fun sealGuides(sourceId: String, urls: List<String>): SealedGuides =
        SealedGuides(if (announcedGuides(sourceId) == CacheRead.Readable(urls)) null else urls.map { vault.encrypt(it) })

    /**
     * Adds [batch] to the running import of [sourceId]; a channel with the key of a staged one replaces it. One the source already
     * had under the same name keeps its country and its theme, and stays an adult one, until [ChannelClassifier] looks again.
     */
    suspend fun stage(sourceId: String, batch: SealedChannels) = withContext(ioContext) {
        traced(STAGE_SECTION) { database.transaction { batch.rows.forEach { stage(sourceId, it) } } }
    }

    private fun stage(sourceId: String, row: SealedChannels.Row) {
        when (row) {
            is SealedChannels.Kept -> staged.replaceKept(sourceId, row.channel.key, row.position.toLong())
            is SealedChannels.Changed -> stageChanged(sourceId, row)
        }
    }

    private fun stageChanged(sourceId: String, row: SealedChannels.Changed) {
        val channel = row.channel
        staged.replace(
            source_id = sourceId,
            key = channel.key,
            name = channel.name,
            number = channel.number?.toLong(),
            group_key = channel.groupKey,
            logo_cipher = row.logo,
            logo_digest = row.logoDigest,
            provider_stream_id = (channel.stream as? StreamRef.ProviderId)?.id,
            stream_cipher = row.stream,
            tvg_id = channel.tvgId,
            has_catchup = if (channel.catchup != null) 1L else 0L,
            catchup_mode = channel.catchup?.mode,
            catchup_days = channel.catchup?.days?.toLong(),
            catchup_source_cipher = row.catchupSource,
            headers_cipher = row.headers,
            adult = if (channel.adult) 1L else 0L,
            sort_order = row.position.toLong(),
            fingerprint = row.fingerprint,
            tvg_country = channel.tvgCountry,
            tvg_language = channel.tvgLanguage,
            adult_found = if (row.isAdult) 1L else 0L,
            section = channel.section,
            is_radio = if (channel.isRadio) 1L else 0L,
        )
    }

    /**
     * Brings the cache of [sourceId] to its staged channels, [newGroups] and [newGuides]; the source is [refreshedAt] that time from
     * now on. Its channels are to be classified again and the lists made again only if a channel or a group is another, comes, goes
     * or moves. Nothing is written of a list too short to be believed, but that it was seen ([ShrunkLists]).
     */
    internal suspend fun commitImport(sourceId: String, newGroups: List<ReadCategory>, newGuides: SealedGuides, refreshedAt: Instant): ListSwap =
        withContext(ioContext) { traced(COMMIT_SECTION) { putInPlace(sourceId, newGroups, newGuides, refreshedAt) } }

    private fun putInPlace(sourceId: String, newGroups: List<ReadCategory>, newGuides: SealedGuides, refreshedAt: Instant): ListSwap =
        database.transactionWithResult {
            val count = staged.countBySource(sourceId).executeAsOne()
            if (shrunkLists.refuses(sourceId, channels.countKnown(sourceId).executeAsOne(), count, refreshedAt)) return@transactionWithResult ListSwap.Refused(count.toInt())
            shrunkLists.forget(sourceId)
            turnover.note(sourceId, newGroups.mapTo(HashSet()) { it.key }, refreshedAt)
            // Both, whatever the first one finds.
            val isChanged = putChannelsInPlace(sourceId, refreshedAt) or putGroupsInPlace(sourceId, newGroups)
            deleteLongGone(sourceId, refreshedAt)
            newGuides.urls?.let { urls ->
                guides.deleteBySource(sourceId)
                urls.forEachIndexed { position, url -> guides.insert(sourceId, position.toLong(), url) }
            }
            val previous = database.sourceQueries.selectById(sourceId).executeAsOneOrNull()
            val isUnmatched = previous?.last_checked_at == null
            // What the guides may lack for the previous list would not show beside this one.
            if (previous?.last_refreshed_at != null && isUnmatched) database.epgSourceQueries.forgetValidatorsOf(sourceId)
            database.sourceQueries.updateRefreshedAt(refreshedAt.toEpochMilliseconds(), sourceId)
            if (isChanged) {
                turnover.askProposals(sourceId, refreshedAt)
                database.askClassification(sourceId)
                database.outdateLists(sourceId)
            } else if (!isUnmatched) {
                database.sourceQueries.updateMatched(sourceId)
            }
            ListSwap.Done(count.toInt(), isToMatch = isChanged || isUnmatched)
        }

    /** In a transaction; false when the staged channels of [sourceId] are those it has, in the same order. */
    private fun putChannelsInPlace(sourceId: String, at: Instant): Boolean {
        // In the same transaction: whatever becomes of the match that follows, no channel shows the programmes of the one that had its key.
        database.epgMatchQueries.deleteFoundOtherwise(sourceId)
        val written = channels.insertImported(sourceId).value +
            channels.markGone(at.toEpochMilliseconds(), sourceId).value +
            channels.markBack(sourceId).value +
            channels.updateRanks(sourceId).value
        staged.deleteBySource(sourceId)
        return written > 0
    }

    /**
     * Forgets the channels of [sourceId] gone for more than [GONE_KEPT_FOR], which nothing shows. Once the staged ones are in place
     * only: one that comes back is then no longer gone, and may be staged without its content.
     */
    private fun deleteLongGone(sourceId: String, at: Instant) {
        channels.deleteGone(sourceId, (at - GONE_KEPT_FOR).toEpochMilliseconds())
        turnover.deleteBefore(sourceId, at - GONE_KEPT_FOR)
    }

    /** In a transaction; false when [newGroups] are those [sourceId] has. */
    private fun putGroupsInPlace(sourceId: String, newGroups: List<ReadCategory>): Boolean {
        val stored = storedGroups(sourceId)
        // A key given twice is its last group.
        if (newGroups.associateBy { it.key } == stored.associateBy { it.key }) return false
        groups.deleteBySource(sourceId)
        newGroups.forEach {
            val isAdult = it.adult || adults.isAdult(it.name)
            groups.replace(sourceId, it.key, it.name, it.order.toLong(), if (it.adult) 1L else 0L, if (isAdult) 1L else 0L)
        }
        return true
    }

    /**
     * Keeps the [validators] of the list [commitImport] put in place, once all that its import makes of it is done: until
     * then the source has none, and its next import downloads the list whole.
     */
    internal suspend fun keepValidators(sourceId: String, validators: Validators) = withContext(ioContext) {
        database.sourceQueries.updateValidators(validators.etag, validators.lastModified, sourceId)
    }

    /** Notes that the list of [sourceId] was found unchanged [at] that time. */
    internal suspend fun noteUnchanged(sourceId: String, at: Instant) = withContext(ioContext) {
        database.transaction {
            database.sourceQueries.updateCheckedAt(at.toEpochMilliseconds(), sourceId)
            shrunkLists.forget(sourceId)
            deleteLongGone(sourceId, at)
        }
    }

    /** Forgets what is known of every list read by another version of the app than [appVersion], which may read them otherwise. */
    internal suspend fun readBy(appVersion: String, at: Instant) = withContext(ioContext) {
        database.readBy(appVersion, LISTS_READ_BY, at) { database.sourceQueries.forgetAllValidators() }
    }

    /**
     * Reads the lists stored by other [rules] again, without any request: [replay] tells what each one becomes, by its type, its
     * channels in their order and its groups. One transaction per source; a source cut short is read again at the next start, and
     * gives nothing more to write. Its channels are then to be classified again and the lists made again.
     */
    internal suspend fun replayLists(rules: String, at: Instant, replay: (SourceType, List<StoredLine>, List<ReadCategory>) -> ReplayedList) =
        withContext(ioContext) {
            if (database.deviceSettingQueries.selectByKey(IMPORT_RULES).executeAsOneOrNull()?.value_ == rules) return@withContext
            database.sourceQueries.selectAll().executeAsList().forEach { source ->
                database.transaction {
                    val lines = channels.selectToReplay(source.id) { key, name, tvgId, groupKey, section -> StoredLine(key, name, tvgId, groupKey, section) }
                        .executeAsList()
                    if (lines.isEmpty()) return@transaction
                    val replayed = replay(source.type, lines, storedGroups(source.id))
                    replayed.gone.forEach { channels.updateRemovedAt(at.toEpochMilliseconds(), source.id, it) }
                    replayed.moved.forEach { channels.updatePlace(it.groupKey, it.section, source.id, it.key) }
                    val isRegrouped = putGroupsInPlace(source.id, replayed.groups)
                    if (replayed.gone.isNotEmpty() || replayed.moved.isNotEmpty() || isRegrouped) {
                        database.askClassification(source.id)
                        database.outdateLists(source.id)
                    }
                }
            }
            database.readBy(rules, IMPORT_RULES, at) {}
        }

    /** Forgets the channels staged for [sourceId], by an import that failed or that a killed process left. */
    suspend fun clearImport(sourceId: String) {
        withContext(ioContext) { staged.deleteBySource(sourceId) }
    }

    /** Forgets every staged channel, those killed processes left; only while no import runs. */
    suspend fun clearImports() {
        withContext(ioContext) { staged.deleteAll() }
    }

    /**
     * The channels of [groupKey] (null: those without a group) of [sourceId], in delivery order;
     * [CacheRead.Unreadable] as soon as one encrypted column does not decrypt.
     */
    suspend fun channelsInGroup(sourceId: String, groupKey: String?): CacheRead<List<ReadChannel>> =
        // Decrypted on [ioContext] too: back on the caller's, every column of the group would hop through it.
        decrypting { channels.selectByGroup(sourceId, groupKey).executeAsList().map { it.toReadChannel() } }

    /** Every channel of [sourceId] by name, in delivery order. Nothing is decrypted: a whole list reads at once. */
    suspend fun names(sourceId: String): List<ListedChannel> = withContext(ioContext) {
        channels.selectNames(sourceId) { key, name, group, number, hasCatchup, catchupDays ->
            ListedChannel(key, name, group, number?.toInt(), hasCatchup != 0L, catchupDays?.toInt())
        }.executeAsList()
    }

    /** How many channels the list of [sourceId] has. */
    suspend fun count(sourceId: String): Int = withContext(ioContext) { channels.countListed(sourceId).executeAsOne().toInt() }

    /** The channel [key] of [sourceId], decrypted to be played; null when there is none. */
    suspend fun channel(sourceId: String, key: String): CacheRead<ReadChannel?> =
        decrypting { channels.selectByKey(sourceId, key).executeAsOneOrNull()?.toReadChannel() }

    /** The guide addresses the list of [sourceId] announced, in its order. They may carry credentials. */
    suspend fun announcedGuides(sourceId: String): CacheRead<List<String>> =
        decrypting { guides.selectBySource(sourceId).executeAsList().map { vault.decrypt(it) } }

    /**
     * Whether the cache of [sourceId] can be used: the vault opens it, and its address and its secrets are those of the source still.
     * Otherwise the source is to be imported again, its channels possibly holding the credentials of before. One address tells for
     * all, an import leaving them under one key; a source without any encrypted channel (Xtream, Stalker) always opens.
     */
    suspend fun isReadable(sourceId: String): Boolean =
        withContext(ioContext) { channels.selectIsFormer(sourceId).executeAsOneOrNull() } != true && anyAddress(sourceId) is CacheRead.Readable

    /** Whether the list of [sourceId], an M3U one, is in the cache, and readable. */
    internal suspend fun holdsList(sourceId: String): Boolean = (anyAddress(sourceId) as? CacheRead.Readable)?.value != null

    /** The hosts the channels of the list of [sourceId] are streamed from, live or seen again, empty where it gives no address of theirs; null when one of them cannot be told. */
    internal suspend fun streamHosts(sourceId: String): Set<String>? {
        val hosts = decrypting {
            channels.selectListedStreamCiphers(sourceId).executeAsList().flatMapTo(HashSet()) { row ->
                val replay = row.catchup_source_cipher?.let { vault.decrypt(it) }?.takeIf(::isWebAddress)
                listOfNotNull(row.stream_cipher?.let { vault.decrypt(it) }, replay).map(::guideHostOf)
            }
        }
        return (hosts as? CacheRead.Readable)?.value?.let { all -> all.filterNotNull().toSet().takeIf { it.size == all.size } }
    }

    private suspend fun anyAddress(sourceId: String): CacheRead<String?> =
        decrypting { channels.selectAnyStreamCipher(sourceId).executeAsOneOrNull()?.let { vault.decrypt(it) } }

    private suspend fun <T> decrypting(read: suspend () -> T): CacheRead<T> = withContext(ioContext) {
        try {
            CacheRead.Readable(read())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            CacheRead.Unreadable
        }
    }

    private suspend fun Channel.toReadChannel(): ReadChannel = ReadChannel(
        key = key,
        name = name,
        number = number?.toInt(),
        groupKey = group_key,
        // A picture is no reason to import the source again.
        logoUrl = logo_cipher?.let { vault.decryptOrNull(it) },
        tvgId = tvg_id,
        tvgCountry = tvg_country,
        tvgLanguage = tvg_language,
        catchup = if (has_catchup != 0L) {
            Catchup(catchup_mode, catchup_days?.toInt(), catchup_source_cipher?.let { vault.decrypt(it) })
        } else {
            null
        },
        headers = headers_cipher?.let { JSON.decodeFromString(HEADERS, vault.decrypt(it)) }.orEmpty(),
        stream = provider_stream_id?.let(StreamRef::ProviderId)
            ?: StreamRef.Address(vault.decrypt(checkNotNull(stream_cipher) { "channel without a stream" })),
        adult = adult != 0L,
        section = section,
        isRadio = is_radio != 0L,
    )

    internal companion object {
        /** The version of the app the lists were read by. */
        private const val LISTS_READ_BY = "lists_read_by"

        /** The rules the stored lists were last read by ([replayLists]). */
        private const val IMPORT_RULES = "import_rules"

        /** How long a channel the provider no longer gives is kept. */
        private val GONE_KEPT_FOR = 90.days

        /** SQLite takes 999 parameters at most on old versions of Android. */
        internal const val KEYS_AT_ONCE = 500

        /** The sections of the system trace the bench times. */
        private const val SEAL_SECTION = "ChannelStore.seal"
        private const val STAGE_SECTION = "ChannelStore.stage"
        private const val COMMIT_SECTION = "ChannelStore.commit"

        private val JSON = Json
        private val HEADERS = MapSerializer(String.serializer(), String.serializer())
    }
}

/** A channel of a stored list, where it is: its group, and the label of its section, null outside any. */
internal data class StoredLine(val key: String, val name: String, val tvgId: String?, val groupKey: String?, val section: String?)

/** What a stored list becomes: [gone] are the keys of lines that are no channels, [moved] go elsewhere, [groups] are all those it has. */
internal class ReplayedList(val gone: List<String>, val moved: List<StoredLine>, val groups: List<ReadCategory>)
