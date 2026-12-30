package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.model.SourceType
import kotlin.time.Instant

/** A source whose subscription ends at [endsAt], [daysLeft] local days from now: 0 for later today. */
data class EndingSubscription(val sourceName: String, val endsAt: Instant, val daysLeft: Int)

/**
 * What the app tells as it opens of the subscriptions that end soon, once a local day for the whole device. Only what the
 * accounts said when they were last read: nothing is asked of a provider for it.
 *
 * @param dayOf the number of the local day an instant falls on, the time zone of the device applied.
 */
class SubscriptionNotices(private val settings: DeviceSettingStore, private val dayOf: (Instant) -> Long) {

    /** Those of [sources] that end within [NOTICE_DAYS] local days at [now], the nearest end first; none when told already today. */
    fun take(sources: List<Source>, now: Instant): List<EndingSubscription> {
        val today = dayOf(now)
        // A day still to come was kept by a clock set ahead and put right since: only today silences them.
        if (settings.get(KEY)?.toLongOrNull() == today) return emptyList()
        return sources.filter { it.type == SourceType.XTREAM }.mapNotNull { source ->
            val end = (source.subscriptionEnd(now) as? SubscriptionEnd.Ends)?.at ?: return@mapNotNull null
            val days = dayOf(end) - today
            if (days <= NOTICE_DAYS) EndingSubscription(source.name, end, days.toInt()) else null
        }.sortedBy { it.endsAt }
    }

    /** They were shown at [now]: not again that local day. Counted when shown, so that an app ended before an answer does not insist. */
    fun told(now: Instant) = settings.put(KEY, dayOf(now).toString())

    private companion object {
        const val KEY = "subscription_notice_day"
        const val NOTICE_DAYS = 7
    }
}
