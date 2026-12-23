package io.github.zimbrel.qorvel.tv.sources

import androidx.compose.runtime.Composable
import io.github.zimbrel.qorvel.core.db.Guide
import io.github.zimbrel.qorvel.core.db.SubscriptionEnd
import io.github.zimbrel.qorvel.core.db.address
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.refresh.RefreshFailure
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamStreamFormat
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.home_network_closed
import io.github.zimbrel.qorvel.resources.sources_account
import io.github.zimbrel.qorvel.resources.sources_channels
import io.github.zimbrel.qorvel.resources.sources_connections
import io.github.zimbrel.qorvel.resources.sources_connections_about
import io.github.zimbrel.qorvel.resources.sources_delete
import io.github.zimbrel.qorvel.resources.sources_delete_guide
import io.github.zimbrel.qorvel.resources.sources_due
import io.github.zimbrel.qorvel.resources.sources_every_hours
import io.github.zimbrel.qorvel.resources.sources_failing
import io.github.zimbrel.qorvel.resources.sources_format
import io.github.zimbrel.qorvel.resources.sources_format_automatic
import io.github.zimbrel.qorvel.resources.sources_guide
import io.github.zimbrel.qorvel.resources.sources_guide_address
import io.github.zimbrel.qorvel.resources.sources_guide_announced
import io.github.zimbrel.qorvel.resources.sources_guide_lost
import io.github.zimbrel.qorvel.resources.sources_guide_own
import io.github.zimbrel.qorvel.resources.sources_guide_own_lost
import io.github.zimbrel.qorvel.resources.sources_guide_to_retype
import io.github.zimbrel.qorvel.resources.sources_guides
import io.github.zimbrel.qorvel.resources.sources_interval
import io.github.zimbrel.qorvel.resources.sources_last
import io.github.zimbrel.qorvel.resources.sources_list_address
import io.github.zimbrel.qorvel.resources.sources_offset
import io.github.zimbrel.qorvel.resources.sources_offset_about
import io.github.zimbrel.qorvel.resources.sources_offset_none
import io.github.zimbrel.qorvel.resources.sources_refresh
import io.github.zimbrel.qorvel.resources.sources_refreshing
import io.github.zimbrel.qorvel.resources.sources_rename
import io.github.zimbrel.qorvel.resources.sources_shrunk
import io.github.zimbrel.qorvel.resources.sources_shrunk_to
import io.github.zimbrel.qorvel.resources.sources_streams
import io.github.zimbrel.qorvel.resources.sources_subscription_endless
import io.github.zimbrel.qorvel.resources.sources_subscription_ends
import io.github.zimbrel.qorvel.resources.sources_subscription_expired
import io.github.zimbrel.qorvel.resources.sources_subscription_expired_on
import io.github.zimbrel.qorvel.resources.sources_to_retype
import io.github.zimbrel.qorvel.resources.sources_used_by
import io.github.zimbrel.qorvel.tv.device.isShutOff
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import io.github.zimbrel.qorvel.tv.ui.text.guideText
import io.github.zimbrel.qorvel.tv.ui.text.listText
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.absoluteValue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/** What names a guide: its address often carries the account, which its port may tell too. */
@Composable
internal fun Guide.name(): String = host?.let(SourceAddress::hostNameOf) ?: stringResource(Res.string.sources_guide)

/** Whether [standing] says that something failed. */
internal val KeptSource.isInTrouble: Boolean get() = lacksSecrets || source.failure != null

internal val Guide.isInTrouble: Boolean get() = url == null || failure != null

/** What is wrong with the source, its kind when nothing is. */
@Composable
internal fun KeptSource.standing(): String = stringResource(
    when {
        lacksSecrets -> Res.string.sources_to_retype
        source.failure != null -> Res.string.sources_failing
        source.shrunk_to != null -> Res.string.sources_shrunk
        else -> source.type.label
    },
)

@Composable
internal fun Guide.standing(): String = stringResource(
    when {
        url == null -> Res.string.sources_guide_to_retype
        failure != null -> Res.string.sources_failing
        else -> Res.string.sources_guide
    },
)

@Composable
internal fun KeptSource.lines(kept: KeptSources, isRefreshing: Boolean, onRefresh: () -> Unit, onForm: (FormRequest) -> Unit, onAsk: (Ask) -> Unit): List<SourceLine> {
    val formats = LocalFormats.current
    val isXtream = source.type == SourceType.XTREAM
    val state = listOfNotNull(
        lastUpdate(source.last_checked_at ?: source.last_refreshed_at),
        pluralStringResource(Res.plurals.sources_channels, channels, formats.number(channels)),
        source.failure?.let { stringResource(it.toldOf(source.address()?.hostName) ?: it.listText) },
        source.shrunk_to?.let { pluralStringResource(Res.plurals.sources_shrunk_to, it.toInt(), formats.number(it)) },
    ).joinToString("\n")
    val guides = kept.guidesOf(source.id)
    return listOfNotNull(
        if (lacksSecrets) SourceLine(Res.string.sources_to_retype, state) { onForm(FormRequest.Renew(source.id)) }
        else SourceLine(Res.string.sources_refresh, state, stringResource(Res.string.sources_refreshing).takeIf { isRefreshing }, onRefresh),
        SourceLine(
            if (source.type == SourceType.M3U) Res.string.sources_list_address else Res.string.sources_account,
            listOfNotNull(
                listOfNotNull(stringResource(source.type.label), source.address()?.hostName).joinToString(" · "),
                source.max_connections.takeIf { isXtream }?.let { pluralStringResource(Res.plurals.sources_streams, it.toInt(), formats.number(it)) },
                subscription.takeIf { isXtream }?.let { subscriptionText(it) },
            ).joinToString("\n"),
        ) { if (source.type == SourceType.M3U) onForm(FormRequest.Renew(source.id)) else onAsk(Ask.ADDRESS) },
        SourceLine(Res.string.sources_guides, guides.map { it.name() }.joinToString(", ").ifEmpty { null }, formats.number(guides.size)) { onAsk(Ask.GUIDES) },
        SourceLine(Res.string.sources_interval, value = everyHours(source.refresh_interval_ms.milliseconds)) { onAsk(Ask.INTERVAL) },
        SourceLine(Res.string.sources_connections, stringResource(Res.string.sources_connections_about), formats.number(source.max_connections)) { onAsk(Ask.CONNECTIONS) }.takeIf { !isXtream },
        SourceLine(Res.string.sources_offset, stringResource(Res.string.sources_offset_about), offsetText(source.offset_minutes.toInt())) { onAsk(Ask.OFFSET) },
        SourceLine(Res.string.sources_format, value = formatText(source.stream_format_override)) { onAsk(Ask.FORMAT) }.takeIf { isXtream },
        SourceLine(Res.string.sources_rename) { onAsk(Ask.NAME) },
        SourceLine(Res.string.sources_delete) { onAsk(Ask.DELETE) },
    )
}

@Composable
internal fun Guide.lines(kept: KeptSources, isRefreshing: Boolean, onRefresh: () -> Unit, onAsk: (Ask) -> Unit): List<SourceLine> {
    val from = announcedBy?.let { by -> kept.sources.firstOrNull { it.source.id == by } }
    val users = kept.sourcesOf(id)
    val address = SourceLine(
        if (url == null) Res.string.sources_guide_to_retype else Res.string.sources_guide_address,
        when {
            url == null -> stringResource(if (from != null) Res.string.sources_guide_lost else Res.string.sources_guide_own_lost)
            from != null -> stringResource(Res.string.sources_guide_announced, from.source.name)
            else -> stringResource(Res.string.sources_guide_own)
        },
    ) { onAsk(Ask.ADDRESS) }
    // Checked without success too: no update then.
    val updatedAt = lastCheckedAt.takeIf { failure == null } ?: lastRefreshedAt
    val state = listOfNotNull(lastUpdate(updatedAt), failure?.let { stringResource(it.toldOf(host?.let(SourceAddress::hostNameOf)) ?: it.guideText) }).joinToString("\n")
    val refresh = SourceLine(Res.string.sources_refresh, state, stringResource(Res.string.sources_refreshing).takeIf { isRefreshing }, onRefresh)
    return listOfNotNull(
        // Nothing can be asked of an address that cannot be read.
        refresh.takeIf { url != null },
        address,
        SourceLine(Res.string.sources_used_by, users.joinToString(", ") { it.source.name }.ifEmpty { null }, LocalFormats.current.number(users.size)) { onAsk(Ask.GUIDES) },
        SourceLine(Res.string.sources_interval, value = everyHours(refreshIntervalMs.milliseconds)) { onAsk(Ask.INTERVAL) },
        SourceLine(Res.string.sources_offset, stringResource(Res.string.sources_offset_about), offsetText(offsetMinutes)) { onAsk(Ask.OFFSET) },
        SourceLine(Res.string.sources_delete_guide) { onAsk(Ask.DELETE) },
    )
}

/** What keeps [host] from being reached now, when it is the system; null otherwise. */
@Composable
private fun RefreshFailure.toldOf(host: String?): StringResource? =
    if (isShutOff(host.takeIf { this == RefreshFailure.UNREACHABLE })) Res.string.home_network_closed else null

/** Null too for what is to be received again whole. */
@Composable
private fun lastUpdate(at: Long?): String {
    val formats = LocalFormats.current
    val instant = Instant.fromEpochMilliseconds(at ?: return stringResource(Res.string.sources_due))
    return stringResource(Res.string.sources_last, "${formats.date(instant, DAY)} ${formats.time(instant)}")
}

/** Null while the account was never read: nothing is known yet. */
@Composable
private fun subscriptionText(end: SubscriptionEnd): String? {
    val formats = LocalFormats.current
    return when (end) {
        SubscriptionEnd.Unread -> null
        SubscriptionEnd.Endless -> stringResource(Res.string.sources_subscription_endless)
        is SubscriptionEnd.Ends -> stringResource(Res.string.sources_subscription_ends, formats.date(end.at))
        is SubscriptionEnd.Expired -> end.at?.let { stringResource(Res.string.sources_subscription_expired_on, formats.date(it)) }
            ?: stringResource(Res.string.sources_subscription_expired)
    }
}

@Composable
internal fun everyHours(interval: Duration): String {
    val hours = interval.inWholeHours.toInt()
    return pluralStringResource(Res.plurals.sources_every_hours, hours, LocalFormats.current.number(hours))
}

/** Hours and minutes, with their sign. */
@Composable
internal fun offsetText(minutes: Int): String {
    if (minutes == 0) return stringResource(Res.string.sources_offset_none)
    val (hours, rest) = minutes.absoluteValue.let { it / 60 to it % 60 }
    return "${if (minutes < 0) "−" else "+"}$hours:${rest.toString().padStart(2, '0')}"
}

@Composable
internal fun formatText(chosen: XtreamStreamFormat?): String = when (chosen) {
    null -> stringResource(Res.string.sources_format_automatic)
    XtreamStreamFormat.TS -> "MPEG-TS"
    XtreamStreamFormat.HLS -> "HLS"
}

private const val DAY = "EEEdMMM"
