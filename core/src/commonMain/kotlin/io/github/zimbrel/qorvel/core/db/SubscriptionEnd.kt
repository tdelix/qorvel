package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.model.Subscription
import kotlin.time.Instant

/** The end of the subscription of a source, as it reads at a given time. */
sealed interface SubscriptionEnd {
    /** Its account was never read: nothing is known. */
    data object Unread : SubscriptionEnd

    /** Its account has no end date. */
    data object Endless : SubscriptionEnd

    data class Ends(val at: Instant) : SubscriptionEnd

    /** Ended [at], null when the provider refused the account as expired without a date. */
    data class Expired(val at: Instant?) : SubscriptionEnd
}

/** What is known of the end of the subscription of this source at [now]. */
fun Source.subscriptionEnd(now: Instant): SubscriptionEnd {
    val end = subscription_end?.let(Instant::fromEpochMilliseconds)
    return when (subscription) {
        null -> SubscriptionEnd.Unread
        Subscription.ENDLESS -> SubscriptionEnd.Endless
        Subscription.ENDS -> if (end == null || end <= now) SubscriptionEnd.Expired(end) else SubscriptionEnd.Ends(end)
        Subscription.EXPIRED -> SubscriptionEnd.Expired(end)
    }
}
