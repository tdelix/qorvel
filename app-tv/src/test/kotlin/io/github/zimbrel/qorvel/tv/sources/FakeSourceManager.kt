package io.github.zimbrel.qorvel.tv.sources

import io.github.zimbrel.qorvel.core.db.Guide
import io.github.zimbrel.qorvel.core.db.Source
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.refresh.RefreshFailure
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamStreamFormat
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.MutableStateFlow

/** Holds [kept] and keeps what it is asked for in [asked], without doing any of it. */
class FakeSourceManager(kept: KeptSources?, private val end: SettingEnd = SettingEnd.DONE) : SourceManager {
    override val kept = MutableStateFlow(kept)
    override val refreshing = MutableStateFlow(emptySet<String>())
    val asked = mutableListOf<String>()

    private fun ask(what: String): Deferred<SettingEnd> {
        asked += what
        return CompletableDeferred(end)
    }

    /** Tells [asked] what is accepted. */
    fun offer(host: String, mayReplace: List<String> = emptyList()) = OfferedGuide(host, mayReplace) { instead, _ -> ask("accept $host instead of $instead") }

    var offers = emptyList<OfferedGuide>()

    override suspend fun offered(sourceId: String) = offers
    override fun refreshSource(id: String, pass: PinPass?) = ask("refresh $id")
    override fun refreshGuide(id: String, pass: PinPass?) = ask("refresh $id")
    override fun addGuide(url: String, pass: PinPass?) = ask("add $url")

    override fun changeSource(id: String, change: SourceChange, pass: PinPass?) = ask(
        "$id " + when (change) {
            is SourceChange.Interval -> "every ${change.every}"
            is SourceChange.Offset -> "offset ${change.minutes}"
            is SourceChange.Connections -> "connections ${change.count}"
            is SourceChange.Format -> "format ${change.chosen}"
            is SourceChange.Name -> "name ${change.name}"
            SourceChange.Delete -> "delete"
        },
    )

    override fun changeGuide(id: String, change: GuideChange, pass: PinPass?) = ask(
        "$id " + when (change) {
            is GuideChange.Interval -> "every ${change.every}"
            is GuideChange.Offset -> "offset ${change.minutes}"
            is GuideChange.Address -> "address ${change.url}"
            is GuideChange.Link -> "link ${change.sourceId}"
            is GuideChange.Unlink -> "unlink ${change.sourceId}"
            GuideChange.Delete -> "delete"
        },
    )
}

fun sampleSource(
    id: String,
    name: String,
    type: SourceType,
    at: Instant? = null,
    connections: Long = 1,
    offset: Long = 0,
    format: XtreamStreamFormat? = null,
    failure: RefreshFailure? = null,
    shrunkTo: Long? = null,
) = Source(
    id = id, type = type, name = name, host = "$id.example:8080", max_connections = connections, refresh_interval_ms = 24.hours.inWholeMilliseconds, etag = null, last_modified = null,
    last_checked_at = at?.toEpochMilliseconds(), last_refreshed_at = at?.toEpochMilliseconds(), created_at = 0, updated_at = 0, scheme = "http", base_path = "/hidden-path",
    stream_format = null, stream_format_override = format, offset_minutes = offset, failure = failure, shrunk_to = shrunkTo,
    subscription = null, subscription_end = null,
)

fun sampleGuide(id: String, at: Instant? = null, checked: Instant? = at, announcedBy: String? = null, isReadable: Boolean = true, failure: RefreshFailure? = null) = Guide(
    id = id, host = "$id.example:8080", url = if (isReadable) "http://$id.example:8080/xmltv.php?username=fictive-user&password=fictive-pass" else null, offsetMinutes = 0,
    refreshIntervalMs = 12.hours.inWholeMilliseconds, etag = null, lastModified = null, lastCheckedAt = checked?.toEpochMilliseconds(), lastRefreshedAt = at?.toEpochMilliseconds(),
    announcedBy = announcedBy, failure = failure,
)
