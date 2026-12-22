package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.db.GuideStore
import io.github.zimbrel.qorvel.core.db.OpenedSource
import io.github.zimbrel.qorvel.core.db.Source
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.address
import io.github.zimbrel.qorvel.core.model.SourceType
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/**
 * The tables this device filled before it shared anything, read as the records it tells the others the first time. The tables stay as they
 * are.
 *
 * Their rows were not written with a clock value: each takes that of its date ([HlcStep.ofFormerWrite]), `firstTold` being the value the clock of
 * the device issues for the occasion. The secrets are in clear in what is returned, for whoever encrypts it for the other devices; none
 * is in its text.
 */
class SharedTables(
    private val database: QorvelDatabase,
    private val registry: SourceRegistry,
    private val guides: GuideStore,
    private val ioContext: CoroutineContext,
) {
    /**
     * The sources, but for those just added whose list was never imported: such a one is taken back without a trace when its first import
     * fails ([SourceRegistry.discard]). One whose address changed since its last import is told: it changed after it was added.
     */
    suspend fun sources(firstTold: Hlc): List<OverlayField> = registry.all().filter { it.isTold() }.flatMap { listed ->
        // Read before the secrets: were they changed in between, they would only seem older than they are.
        val secretsAt = withContext(ioContext) { database.sourceQueries.selectSecretUpdatedAt(listed.id).executeAsOneOrNull() }
        // Null when it was deleted since.
        val opened = registry.open(listed.id) ?: return@flatMap emptyList()
        val content = opened.content()
        val source = opened.source
        content.fields().map { (field, value) ->
            val changedAt = if (field in SECRET_FIELDS) secretsAt else source.updated_at
            OverlayField(SharedRecord.Source(source.id).encode(), field, value, HlcStep.ofFormerWrite(changedAt, firstTold))
        }
    }

    private fun OpenedSource.content() = SourceContent(
        source.type, source.name, source.host, source.scheme, source.base_path, source.stream_format_override?.name,
        source.offset_minutes.toInt(), source.refresh_interval_ms,
        // The account of an Xtream source tells it to each device.
        maxConnections = source.max_connections.toInt().takeIf { source.type != SourceType.XTREAM },
        createdAt = source.created_at,
        secrets = secrets?.fields()?.mapKeys { it.key.fieldName }.orEmpty(),
    )

    /** Which guides serve the sources that [sources] tells. No row says when a link was made: each is an addition of [firstTold]. */
    suspend fun links(firstTold: Hlc): List<OverlaySetEntry> {
        val told = registry.all().filter { it.isTold() }.mapTo(HashSet()) { it.id }
        val links = withContext(ioContext) { database.sourceEpgQueries.selectAll().executeAsList() }
        return links.filter { it.source_id in told }
            .map { OverlaySetEntry(SharedRecord.Source(it.source_id).encode(), SharedRecord.Source.elementOf(it.epg_source_id), firstTold, removedAtMillis = null) }
    }

    private fun Source.isTold() = last_refreshed_at != null || updated_at > created_at

    /** The guides, those the sources announced included. */
    suspend fun guides(firstTold: Hlc): List<OverlayField> {
        // Read first, as the dates of the secrets above.
        val rows = withContext(ioContext) { database.epgSourceQueries.selectAll().executeAsList() }.associateBy { it.id }
        return guides.all().flatMap { guide ->
            // Added since.
            val row = rows[guide.id] ?: return@flatMap emptyList()
            GuideContent(guide.url, guide.offsetMinutes, guide.refreshIntervalMs, row.created_at, guide.announcedBy).fields()
                .of(SharedRecord.Guide(guide.id), row.updated_at, firstTold)
        }
    }

    suspend fun profiles(firstTold: Hlc): List<OverlayField> = withContext(ioContext) {
        val queries = database.profileQueries
        database.transactionWithResult {
            queries.selectAll().executeAsList().flatMap { row ->
                val pin = queries.selectPin(row.id) { hash, salt, _, _ -> Pair(hash, salt) }.executeAsOne()
                    .let { (hash, salt) -> if (hash == null || salt == null) null else PinDigest(hash.toHexString(), salt.toHexString()) }
                ProfileContent(
                    row.name, row.is_child, pin, row.rating_cap?.toInt(), row.ui_language, row.audio_languages, row.subtitle_languages,
                    row.accent, row.background, row.created_at,
                ).fields().of(SharedRecord.Profile(row.id), row.updated_at, firstTold)
            }
        }
    }

    /** What every profile watched, each channel dated of when it last was. */
    suspend fun history(firstTold: Hlc): List<OverlayField> = withContext(ioContext) {
        database.transactionWithResult {
            database.profileQueries.selectAll().executeAsList().flatMap { profile ->
                database.historyQueries.selectLatest(profile.id, Long.MAX_VALUE).executeAsList().flatMap { row ->
                    WatchedChannel(row.watched_at, row.watched_ms).fields()
                        .of(SharedRecord.History(profile.id, Channel(row.source_id, row.channel_key)), row.watched_at, firstTold)
                }
            }
        }
    }

    /** Where every profile stopped a movie, each dated of when; [deviceName] is what the others call this device. */
    suspend fun movies(firstTold: Hlc, deviceName: String): List<OverlayField> = withContext(ioContext) {
        database.transactionWithResult {
            database.profileQueries.selectAll().executeAsList().flatMap { profile ->
                database.movieResumeQueries.selectLatest(profile.id, Long.MAX_VALUE).executeAsList().flatMap { row ->
                    ResumePoint(row.position_ms, row.duration_ms, deviceName, row.updated_at).fields()
                        .of(SharedRecord.Resume(profile.id, ResumeTarget.Movie(row.source_id, row.movie_key)), row.updated_at, firstTold)
                }
            }
        }
    }

    private fun Map<String, OverlayValue>.of(record: OverlayRecord, changedAt: Long, firstTold: Hlc): List<OverlayField> {
        val hlc = HlcStep.ofFormerWrite(changedAt, firstTold)
        return map { (field, value) -> OverlayField(record.encode(), field, value, hlc) }
    }
}
