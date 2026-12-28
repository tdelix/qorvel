package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.epg.GuideMatch
import io.github.zimbrel.qorvel.core.epg.GuideMatchMethod
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelCorrections
import io.github.zimbrel.qorvel.core.overlay.GuideChannel
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.fieldsByRecord
import io.github.zimbrel.qorvel.core.overlay.toField
import kotlin.time.Duration.Companion.minutes

/**
 * The guides the user chose, put in `epg_match` before those found: whatever shows a guide reads that table alone. The one found stays
 * under the choice, and comes back when it is taken back.
 *
 * A choice holds as long as a guide of the source carries the channel chosen. Otherwise it is kept, and does nothing: the guide may have
 * left with the source that announced it, be one of another device, or come back.
 *
 * Every call is to run in a transaction of its caller.
 */
internal class GuideCorrections(private val database: QorvelDatabase) {
    private val matches = database.epgMatchQueries

    /** The choices for the channels of [sourceId], whether they hold or not. */
    fun of(sourceId: String): Map<Channel, GuideChannel> = buildMap {
        database.fieldsByRecord(OverlayRecord.ChannelMeta.prefixOf(sourceId)).forEach { (record, fields) ->
            if (record is OverlayRecord.ChannelMeta) ChannelCorrections.of(fields).guide?.let { put(record.channel, it) }
        }
    }

    /** The days of replay of [channel], null when its source does not deliver it. */
    fun replayDaysOf(channel: Channel): Int? =
        matches.selectReplay(channel.sourceId, channel.key).executeAsOneOrNull()?.let { replayDays(it.has_catchup != 0L, it.catchup_days) }

    /** The choice for [channel] changed: what shows follows, and a guide that kept no programmes for it is due now, without the usual wait. */
    fun follow(channel: Channel) {
        val fields = database.overlayFieldQueries.selectByRecord(OverlayRecord.ChannelMeta(channel).encode()).executeAsList()
        val chosen = ChannelCorrections.of(fields.map { it.toField() }.associateBy { it.field }).guide
        val kept = chosen?.let(::shownOf)
        apply(channel, chosen)
        val shown = chosen?.let(::shownOf)
        if (shown != null && kept?.covers(shown) != true) database.epgSourceQueries.expireNow(chosen.guideId)
        // The guide tells the country and the theme.
        database.askClassification(channel.sourceId)
    }

    /** What the lists need of [channel], null when none shows it. */
    private fun shownOf(channel: GuideChannel): KeptWindow? = matches.selectShownAs(channel.guideId, channel.xmltvId).executeAsList()
        .map { KeptWindow.of(replayDays(it.has_catchup != 0L, it.catchup_days), it.offset_minutes.minutes) }.reduceOrNull(KeptWindow::plus)

    /** Puts [chosen] before what was found for [channel], or leaves that alone when it does not hold; tells whether it does. */
    fun apply(channel: Channel, chosen: GuideChannel?): Boolean {
        val (sourceId, key) = channel
        val row = matches.selectOne(sourceId, key).executeAsOneOrNull()
        val found = if (row?.method == GuideMatchMethod.MANUAL) row.found() else row?.run { GuideMatch(epg_source_id, xmltv_id, method, score.toInt()) }
        val holds = chosen != null && isCarried(sourceId, chosen.guideId, chosen.xmltvId) && replayDaysOf(channel) != null
        when {
            holds -> matches.replaceChosen(
                sourceId, key, chosen.guideId, chosen.xmltvId, GuideMatchMethod.MANUAL, found?.guideId, found?.xmltvId, found?.method, found?.score?.toLong(),
            )
            row?.method != GuideMatchMethod.MANUAL -> Unit
            else -> {
                matches.deleteOne(sourceId, key)
                // Its guide may have left since; the match that follows looks for another.
                if (found != null && isCarried(sourceId, found.guideId, found.xmltvId)) {
                    matches.insert(sourceId, key, found.guideId, found.xmltvId, found.method, found.score.toLong())
                }
            }
        }
        return holds
    }

    /** Whether a guide of the source has the channel [xmltvId]. */
    private fun isCarried(sourceId: String, guideId: String, xmltvId: String): Boolean =
        matches.selectCarried(sourceId, guideId, xmltvId).executeAsOneOrNull() != null

    private fun Epg_match.found(): GuideMatch? {
        val guideId = found_epg_source_id ?: return null
        return GuideMatch(guideId, found_xmltv_id ?: return null, found_method ?: return null, (found_score ?: return null).toInt())
    }
}

/** The deepest replay programmes are kept for, and what a replay that does not tell its depth is given. */
private const val MAX_REPLAY_DAYS = 7L

/** For how many days past programmes are to be kept for a channel. */
internal fun replayDays(hasReplay: Boolean, days: Long?): Int = if (hasReplay) (days ?: MAX_REPLAY_DAYS).coerceIn(0, MAX_REPLAY_DAYS).toInt() else 0
