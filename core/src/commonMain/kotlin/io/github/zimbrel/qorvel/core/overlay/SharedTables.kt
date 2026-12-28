package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.model.SourceType

/**
 * The tables of the sources, the guides, the profiles and what these watched, read as the records the other devices are told of. The tables stay as
 * they are. Every call is to run in a transaction of its caller.
 *
 * The secrets are as their rows hold them, encrypted: [OverlayValue.Sealed] by a digest of the row, which tells whether it changed.
 */
internal class SharedTables(private val database: QorvelDatabase) {
    /** Whether [record] is a row of these tables, and not of those of the overlay. */
    fun holds(record: OverlayRecord?): Boolean = when (record) {
        is SharedRecord.Source, is SharedRecord.Guide, is SharedRecord.Profile, is SharedRecord.History, is SharedRecord.HistoryErasure -> true
        is SharedRecord.SeriesWatched, is SharedRecord.EpisodesSeen, is SharedRecord.MoviesSeen, is SharedRecord.Reminder -> true
        is SharedRecord.Resume -> record.target.hasTable
        else -> false
    }

    /** What the row of [record] holds, null when there is none. [deviceName] is what the others call this device. */
    fun fields(record: OverlayRecord, deviceName: String = ""): Map<String, OverlayValue>? = when (record) {
        is SharedRecord.Source -> source(record.sourceId)
        is SharedRecord.Guide -> guide(record.guideId)
        is SharedRecord.Profile -> profile(record.id)
        is SharedRecord.History -> database.historyQueries.selectRow(record.profileId, record.channel.sourceId, record.channel.key).executeAsOneOrNull()
            ?.let { WatchedChannel(it.watched_at, it.watched_ms).fields() }
        // It has no row: that it waits to be told is all there is of it.
        is SharedRecord.HistoryErasure -> WatchedChannel.erasure()
        is SharedRecord.Resume -> resume(record.profileId, record.target)?.let { ResumePoint(it.positionMs, it.durationMs, deviceName, it.updatedAt).fields() }
        is SharedRecord.SeriesWatched -> database.seriesWatchedQueries.selectOne(record.profileId, record.sourceId, record.series).executeAsOneOrNull()
            ?.let { LastEpisode(it.updated_at, it.episode_key).fields() }
        is SharedRecord.EpisodesSeen -> database.episodeSeenQueries.selectDates(record.profileId, record.sourceId, record.series).executeAsList()
            .associate { EpisodesSeenContent.fieldOf(it.episode_key) to OverlayValue.Integer(it.seen_at) }.ifEmpty { null }
        is SharedRecord.MoviesSeen -> database.movieSeenQueries.selectBySource(record.profileId, record.sourceId).executeAsList()
            .associate { MoviesSeenContent.fieldOf(it.movie_key) to OverlayValue.Integer(it.seen_at) }.ifEmpty { null }
        is SharedRecord.Reminder -> database.reminderOf(record)?.content()?.fields()
        else -> null
    }

    private fun resume(profileId: String, target: ResumeTarget): MovieResume? = when (target) {
        is ResumeTarget.Movie -> database.movieResumeQueries.selectOne(profileId, target.sourceId, target.key, ::MovieResume).executeAsOneOrNull()
        is ResumeTarget.Episode -> database.episodeResumeQueries.selectOne(profileId, target.sourceId, target.series, target.key, ::MovieResume).executeAsOneOrNull()
        is ResumeTarget.Replay, is ResumeTarget.Recording -> null
    }

    private fun source(id: String): Map<String, OverlayValue>? {
        val source = database.sourceQueries.selectById(id).executeAsOneOrNull() ?: return null
        val secrets = database.sourceQueries.selectSecret(id).executeAsOneOrNull()?.sealed()
        return SourceContent(
            source.name, access = null, source.stream_format_override?.name,
            source.offset_minutes.toInt(), source.refresh_interval_ms,
            // The account of an Xtream source tells it to each device.
            maxConnections = source.max_connections.toInt().takeIf { source.type != SourceType.XTREAM },
            createdAt = source.created_at,
        ).fields() + listOfNotNull(
            // The address and what opens it are one value, which changes with either; without the latter there is none.
            secrets?.let { SOURCE_ACCESS to OverlayValue.Sealed(it.cipher, OverlayPath.encode(source.host.orEmpty(), source.scheme, source.base_path, it.digest)) },
        )
    }

    private fun guide(id: String): Map<String, OverlayValue>? = database.epgSourceQueries.selectById(id).executeAsOneOrNull()?.let {
        GuideContent(null, it.offset_minutes.toInt(), it.refresh_interval_ms, it.created_at, it.announced_by).fields() + (GUIDE_URL to it.url_cipher.sealed())
    }

    private fun profile(id: String): Map<String, OverlayValue>? = database.profileQueries.selectById(id).executeAsOneOrNull()?.let {
        val pin = database.profileQueries.selectPin(id) { hash, salt, _, _ -> hash to salt }.executeAsOne()
            .let { (hash, salt) -> if (hash == null || salt == null) null else PinDigest(hash.toHexString(), salt.toHexString()) }
        ProfileContent(
            it.name, it.is_child, pin, it.rating_cap?.toInt(), it.ui_language, it.audio_languages, it.subtitle_languages, it.accent, it.background, it.created_at,
        ).fields()
    }

    // Its own bytes tell a row from another: each is encrypted anew.
    private fun ByteArray.sealed() = OverlayValue.Sealed(this, toHexString())

    /** Whether guide [guideId] serves source [sourceId]. */
    fun isLinked(sourceId: String, guideId: String): Boolean = database.sourceEpgQueries.selectBySource(sourceId).executeAsList().any { it.epg_source_id == guideId }

    /**
     * Whether the source is not to be told of yet: just added, and its list never imported, it is taken back without a trace when its first import
     * fails. One whose address changed since its last import is told: it changed after it was added, or was told already.
     */
    fun isUntold(sourceId: String): Boolean =
        database.sourceQueries.selectById(sourceId).executeAsOneOrNull()?.let { it.last_refreshed_at == null && it.updated_at <= it.created_at } == true && !wasTold(SharedRecord.Source(sourceId))

    /** Whether something of [record] was told already: the overlay then keeps its clock values. */
    fun wasTold(record: SharedRecord): Boolean = database.overlayFieldQueries.selectByRecord(record.encode()).executeAsList().isNotEmpty()

    /** Calls [note] with every field there is and the date of its row, then [noteLink] with every link of a guide. */
    fun forEach(note: (record: SharedRecord, field: String, changedAt: Long) -> Unit, noteLink: (sourceId: String, guideId: String) -> Unit) {
        fun all(record: SharedRecord, changedAt: Long, secretsAt: Long = changedAt) = fields(record).orEmpty().keys.forEach {
            note(record, it, if (it == SOURCE_ACCESS) maxOf(changedAt, secretsAt) else changedAt)
        }
        database.sourceQueries.selectAll().executeAsList().forEach {
            all(SharedRecord.Source(it.id), it.updated_at, database.sourceQueries.selectSecretUpdatedAt(it.id).executeAsOneOrNull() ?: it.updated_at)
        }
        database.epgSourceQueries.selectAll().executeAsList().forEach { all(SharedRecord.Guide(it.id), it.updated_at) }
        database.sourceEpgQueries.selectAll().executeAsList().forEach { noteLink(it.source_id, it.epg_source_id) }
        database.profileQueries.selectAll().executeAsList().forEach { profile ->
            all(SharedRecord.Profile(profile.id), profile.updated_at)
            database.historyQueries.selectLatest(profile.id, Long.MAX_VALUE).executeAsList()
                .forEach { all(SharedRecord.History(profile.id, Channel(it.source_id, it.channel_key)), it.watched_at) }
            database.movieResumeQueries.selectLatest(profile.id, Long.MAX_VALUE).executeAsList()
                .forEach { all(SharedRecord.Resume(profile.id, ResumeTarget.Movie(it.source_id, it.movie_key)), it.updated_at) }
            database.episodeResumeQueries.selectByProfile(profile.id).executeAsList()
                .forEach { all(SharedRecord.Resume(profile.id, ResumeTarget.Episode(it.source_id, it.series_key, it.episode_key)), it.updated_at) }
            database.seriesWatchedQueries.selectByProfile(profile.id).executeAsList()
                .forEach { note(SharedRecord.SeriesWatched(profile.id, it.source_id, it.series_key), LAST_EPISODE, it.updated_at) }
            // Each with the date it was seen: a record holds those of a whole series.
            database.episodeSeenQueries.selectByProfile(profile.id).executeAsList()
                .forEach { note(SharedRecord.EpisodesSeen(profile.id, it.source_id, it.series_key), EpisodesSeenContent.fieldOf(it.episode_key), it.seen_at) }
            database.movieSeenQueries.selectByProfile(profile.id).executeAsList()
                .forEach { note(SharedRecord.MoviesSeen(profile.id, it.source_id), MoviesSeenContent.fieldOf(it.movie_key), it.seen_at) }
            database.reminderQueries.selectByProfile(profile.id).executeAsList().forEach { reminder ->
                val record = reminder.record()
                reminder.content().fields().keys.forEach { note(record, it, reminder.created_at) }
            }
        }
    }

    /** The field whose clearing tells the others that the row of [record] is gone; null for what goes with a mark of its own. */
    fun removalField(record: OverlayRecord): String? = when (record) {
        is SharedRecord.Guide -> GUIDE_URL
        is SharedRecord.History -> WATCHED_AT
        is SharedRecord.Resume -> POSITION_MS
        is SharedRecord.SeriesWatched -> LAST_EPISODE
        is SharedRecord.Reminder -> START
        else -> null
    }
}

/** Whether where it was stopped is in a table, and not in the overlay. */
internal val ResumeTarget.hasTable: Boolean get() = this is ResumeTarget.Movie || this is ResumeTarget.Episode
