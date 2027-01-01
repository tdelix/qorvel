package io.github.zimbrel.qorvel.tv.sources

import androidx.compose.runtime.Composable
import io.github.zimbrel.qorvel.core.db.EndingSubscription
import io.github.zimbrel.qorvel.core.db.SubscriptionEnd
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.sources_subscription_endless
import io.github.zimbrel.qorvel.resources.sources_subscription_ends
import io.github.zimbrel.qorvel.resources.sources_subscription_expired
import io.github.zimbrel.qorvel.resources.sources_subscription_expired_on
import io.github.zimbrel.qorvel.resources.subscription_notice_ends
import io.github.zimbrel.qorvel.resources.subscription_notice_today
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import java.util.TimeZone
import kotlin.time.Instant

/** Null while the account was never read: nothing is known yet. [date] is how a day is written. */
@Composable
fun subscriptionText(end: SubscriptionEnd, date: (Instant) -> String): String? = when (end) {
    SubscriptionEnd.Unread -> null
    SubscriptionEnd.Endless -> stringResource(Res.string.sources_subscription_endless)
    is SubscriptionEnd.Ends -> stringResource(Res.string.sources_subscription_ends, date(end.at))
    is SubscriptionEnd.Expired -> end.at?.let { stringResource(Res.string.sources_subscription_expired_on, date(it)) }
        ?: stringResource(Res.string.sources_subscription_expired)
}

/** A line of the notice of the subscriptions that end soon; [name] is how the source is written. */
@Composable
fun endingText(ending: EndingSubscription, date: (Instant) -> String, name: String = ending.sourceName): String =
    if (ending.daysLeft == 0) stringResource(Res.string.subscription_notice_today, name)
    else pluralStringResource(Res.plurals.subscription_notice_ends, ending.daysLeft, name, date(ending.endsAt), ending.daysLeft)

/** The number of the local day [at] falls on, in the time zone the device is in now. */
fun localDay(at: Instant): Long {
    val millis = at.toEpochMilliseconds()
    return Math.floorDiv(millis + TimeZone.getDefault().getOffset(millis), DAY_MS)
}

private const val DAY_MS = 86_400_000L
