package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.device.EngineChoiceStore
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.model.Subscription
import io.github.zimbrel.qorvel.core.overlay.OverlayRows
import io.github.zimbrel.qorvel.core.refresh.RefreshFailure
import io.github.zimbrel.qorvel.core.secret.SecretRows
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamStreamFormat
import kotlinx.coroutines.flow.Flow
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Sources and their encrypted secrets. Screens and imports change a source through [SourceRegistry], which
 * keeps the vault in step. Times are UTC milliseconds from [clock].
 *
 * Every call blocks on the database: callers run it on their injected I/O dispatcher, never on the
 * main thread.
 */
class SourceStore(
    database: QorvelDatabase,
    private val clock: Clock,
    private val newId: () -> String = ::newRecordId,
) : SecretRows {
    private val queries = database.sourceQueries
    private val channels = database.channelQueries
    private val groups = database.providerGroupQueries
    private val stagedChannels = database.channelImportQueries
    private val announcedGuides = database.sourceGuideQueries
    private val guides = database.epgSourceQueries
    private val guideLinks = database.sourceEpgQueries
    private val guideMatches = database.epgMatchQueries
    private val classification = database.classificationDueQueries
    private val settings = database.deviceSettingQueries
    private val movies = database.movieQueries
    private val history = database.historyQueries
    private val movieResumes = database.movieResumeQueries
    private val series = database.seriesQueries
    private val episodes = database.episodeQueries
    private val seriesSummaries = database.seriesSummaryQueries
    private val episodeSummaries = database.episodeSummaryQueries
    private val episodeResumes = database.episodeResumeQueries
    private val seriesWatched = database.seriesWatchedQueries
    private val episodesSeen = database.episodeSeenQueries
    private val reminders = database.reminderQueries
    private val overlay = OverlayRows(database)
    private val shrunkLists = ShrunkLists(database)
    private val turnover = ChannelTurnover(database)

    /**
     * Adds a source and returns its new identifier. [address] is null when there is none to keep in clear
     * (an M3U file). [streamFormatOverride] is the user's choice, null for the automatic one.
     */
    fun add(
        type: SourceType,
        name: String,
        address: SourceAddress?,
        streamFormatOverride: XtreamStreamFormat? = null,
    ): String {
        val id = newId()
        val now = clock.now().toEpochMilliseconds()
        val kept = address.columns()
        queries.insert(
            id = id,
            type = type,
            name = name,
            host = kept.host,
            scheme = kept.scheme,
            base_path = kept.basePath,
            stream_format_override = streamFormatOverride,
            created_at = now,
            updated_at = now,
        )
        return id
    }

    fun get(id: String): Source? = queries.selectById(id).executeAsOneOrNull()

    /** Every source, in the order they were added. */
    fun all(): List<Source> = queries.selectAll().executeAsList()

    /**
     * Replaces what the user sets on source [id]. A new address, or [newSecrets], forgets what the last
     * fetch gave (validators, dates, automatic stream format and limit): it spoke of another list or provider. Without its
     * date, the list in place is to be imported again ([ChannelStore.isReadable]).
     */
    fun update(
        id: String,
        name: String,
        address: SourceAddress?,
        streamFormatOverride: XtreamStreamFormat?,
        newSecrets: Boolean = false,
    ) {
        val kept = address.columns()
        queries.transaction {
            val isMoved = address != get(id)?.address()
            if (isMoved) {
                // The catalogues of another provider; those of another account may be the same, and are read again.
                deleteCatalogues(id)
            }
            if (newSecrets) {
                for (key in listOf(MovieStore.readKey(id), SeriesStore.readKey(id))) {
                    if (settings.selectByKey(key).executeAsOneOrNull()?.value_ != CatalogueWriter.PART) settings.deleteByKey(key)
                }
                episodes.forgetReads(id)
            }
            if (newSecrets || isMoved) {
                queries.forgetLastFetch(id)
                // With the dates goes the trace of a list whose channels were never matched: its guides may lack something.
                guides.forgetValidatorsOf(id)
            }
            queries.update(
                name = name,
                host = kept.host,
                scheme = kept.scheme,
                base_path = kept.basePath,
                stream_format_override = streamFormatOverride,
                updated_at = clock.now().toEpochMilliseconds(),
                id = id,
            )
        }
    }

    /**
     * Sets the time shift of source [id], and nothing else of it; does nothing once it is deleted. It moves what is to be
     * kept of its guides: each is downloaded again, whole, before long.
     */
    fun setOffset(id: String, offsetMinutes: Int) = queries.transaction {
        if (get(id)?.offset_minutes == offsetMinutes.toLong()) return@transaction
        queries.updateOffset(offsetMinutes.toLong(), clock.now().toEpochMilliseconds(), id)
        guideLinks.selectBySource(id).executeAsList().forEach { guides.expire(it.epg_source_id) }
    }

    /** Sets the interval between two refreshes of source [id], and nothing else of it; does nothing once it is deleted. */
    fun setRefreshInterval(id: String, intervalMs: Long) {
        queries.updateRefreshInterval(intervalMs, clock.now().toEpochMilliseconds(), id)
    }

    /** Sets the streams source [id] allows at the same time, and nothing else of it; does nothing once it is deleted. */
    fun setMaxConnections(id: String, count: Int) {
        queries.updateMaxConnections(count.toLong(), clock.now().toEpochMilliseconds(), id)
    }

    /**
     * Keeps what the account of source [id] told, [endsAt] null for an account without an end date: no change of the user's, hence
     * no new date.
     */
    internal fun noteAccount(id: String, maxConnections: Int, streamFormat: XtreamStreamFormat, endsAt: Instant?) {
        val subscription = if (endsAt == null) Subscription.ENDLESS else Subscription.ENDS
        queries.updateAccount(maxConnections.toLong(), streamFormat, subscription, endsAt?.toEpochMilliseconds(), id)
    }

    /** Keeps that the account of source [id] was refused as expired, [endedAt] null when the refusal gave no date. */
    internal fun noteExpiry(id: String, endedAt: Instant?) {
        queries.updateExpired(endedAt?.toEpochMilliseconds(), id)
    }

    /** Keeps how the last refresh of source [id] ended: by [failure], or with a list of [shrunkTo] channels, too few to be believed; well without either. A failure says nothing of the former list, still in place. */
    internal fun noteOutcome(id: String, failure: RefreshFailure?, shrunkTo: Int?) = queries.transaction {
        val source = get(id)
        val kept = if (failure == null) shrunkTo?.toLong() else source?.shrunk_to
        // Whoever follows the sources is not told of nothing.
        if (source != null && (source.failure != failure || source.shrunk_to != kept)) queries.updateOutcome(failure, kept, id)
    }

    /** Emits at once, then after each write to the sources. */
    internal fun changes(): Flow<Unit> = queries.selectAll().changes()

    /**
     * Deletes the source, its secret and its cache (channels, groups, movies, series, announced guides, staged import)
     * together, and its links to the guides with the matches of its channels. A guide it announced goes too,
     * its address copying the account, unless it serves another source, with which it then goes; a guide the user added
     * stays. The user's changes of its list go as well, what was watched of it, where they stopped its movies and its episodes, and its reminders, in every profile, and the source is noted
     * as deleted for the other devices, which must not bring them back. Foreign keys are not enforced by the drivers. An open vault keeps the decrypted values: [SourceRegistry.delete] empties it first.
     */
    fun delete(id: String) = delete(id, note = true)

    /** Deletes a source just added, as [delete] does but without a note: no other device ever knew it. */
    fun discard(id: String) = delete(id, note = false)

    private fun delete(id: String, note: Boolean) {
        queries.transaction {
            overlay.deleteSource(id)
            if (note) overlay.markDeleted(id)
            channels.deleteBySource(id)
            stagedChannels.deleteBySource(id)
            deleteCatalogues(id)
            movies.deleteStagedBySource(id)
            series.deleteStagedBySource(id)
            groups.deleteBySource(id)
            announcedGuides.deleteBySource(id)
            guideMatches.deleteBySource(id)
            guideLinks.deleteBySource(id)
            classification.deleteBySource(id)
            history.deleteBySource(id)
            movieResumes.deleteBySource(id)
            episodeResumes.deleteBySource(id)
            seriesWatched.deleteBySource(id)
            episodesSeen.deleteBySource(id)
            reminders.deleteBySource(id)
            settings.deleteByKey(guidesAddedKey(id))
            EngineChoiceStore.keysOf(id).let { settings.deleteBetween(it, DeviceSettingStore.afterAll(it)) }
            shrunkLists.forget(id)
            turnover.forget(id)
            queries.deleteSecret(id)
            queries.deleteById(id)
            // Their content belongs to no guide from now on: too long to delete here, it goes by GuideContentStore.purgeOrphans.
            guides.selectAbandoned().executeAsList().forEach { guideId ->
                guideMatches.deleteByGuide(guideId)
                guides.deleteById(guideId)
            }
        }
    }

    /** The movies and the series of source [id], with when they were read. */
    private fun deleteCatalogues(id: String) {
        movies.deleteBySource(id)
        movies.deleteCategoriesBySource(id)
        listOf(MovieStore.readKey(id), SeriesStore.readKey(id)).forEach {
            settings.deleteByKey(it)
            settings.deleteByKey(CatalogueWriter.shrunkKey(it))
            settings.deleteByKey(CatalogueWriter.sortableKey(it))
        }
        series.deleteBySource(id)
        series.deleteCategoriesBySource(id)
        seriesSummaries.deleteBySource(id)
        episodes.deleteBySource(id)
        episodeSummaries.deleteBySource(id)
        episodes.forgetReads(id)
    }

    /** Whether [noteGuidesAdded] was called for source [id]. */
    internal fun guidesAdded(id: String): Boolean = settings.selectByKey(guidesAddedKey(id)).executeAsOneOrNull() != null

    /** Notes that source [id] had its announced guides added; nothing once it is deleted. */
    internal fun noteGuidesAdded(id: String) = settings.transaction {
        if (get(id) != null) settings.replace(guidesAddedKey(id), "", clock.now().toEpochMilliseconds())
    }

    /** Stores [cipher], what the vault encrypted for this source, replacing any previous one. */
    override fun putSecret(sourceId: String, cipher: ByteArray) {
        queries.replaceSecret(sourceId, cipher, clock.now().toEpochMilliseconds())
    }

    fun secret(sourceId: String): ByteArray? = queries.selectSecret(sourceId).executeAsOneOrNull()

    override fun allSecrets(): Map<String, ByteArray> =
        queries.selectAllSecrets().executeAsList().associate { it.source_id to it.cipher }

    /** Deletes the secret of [sourceId] alone, the source staying (the vault removed its last field). */
    override fun deleteSecret(sourceId: String) {
        queries.deleteSecret(sourceId)
    }

    private class AddressColumns(val host: String?, val scheme: String, val basePath: String)

    /** The columns of an address; without one, those a source gets by default. */
    private fun SourceAddress?.columns(): AddressColumns =
        if (this == null) AddressColumns(host = null, scheme = "http", basePath = "") else AddressColumns(host, scheme, basePath)
}

/** The address of this source, null when it keeps none. */
fun Source.address(): SourceAddress? = host?.let { SourceAddress(it, scheme, base_path) }

/** Kept once the guides source [id] announces were added. Named for those it once listed: another name would have those the user removed added again. */
internal fun guidesAddedKey(id: String) = "guides_due:$id"
