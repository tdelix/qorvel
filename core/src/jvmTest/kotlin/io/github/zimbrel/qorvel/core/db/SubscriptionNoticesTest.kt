package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.model.Subscription
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/** What the app tells at its opening of the subscriptions that end soon, once a local day on the device. */
class SubscriptionNoticesTest {

    private val driver = inMemoryDriver()
    private val database = createDatabase(driver)
    private val clock = SettableClock()
    private val sources = SourceStore(database, clock)
    private val notices = SubscriptionNotices(DeviceSettingStore(database, clock), ::dayOf)

    @AfterTest
    fun closeDriver() = driver.close()

    /** The days of a box one hour ahead of UTC. */
    private fun dayOf(at: Instant): Long = Math.floorDiv(at.toEpochMilliseconds() + OFFSET_MS, DAY_MS)

    /** [hour] o'clock, local time, [days] after the local day of [clock]. */
    private fun localTime(days: Int, hour: Int): Instant =
        Instant.fromEpochMilliseconds((dayOf(clock.now()) + days) * DAY_MS - OFFSET_MS) + hour.hours

    private fun source(
        name: String,
        end: Instant?,
        subscription: Subscription? = Subscription.ENDS,
        type: SourceType = SourceType.XTREAM,
    ): Source = sources.get(sources.add(type, name, SourceAddress("$name.invalid")))!!
        .copy(subscription = subscription, subscription_end = end?.toEpochMilliseconds())

    private fun take(vararg kept: Source) = notices.take(kept.toList(), clock.now())

    @Test
    fun aSubscriptionEndingWithinSevenLocalDaysIsTold() {
        val end = localTime(7, 23)
        assertEquals(listOf(EndingSubscription("Panel", end, 7)), take(source("Panel", end)))
    }

    @Test
    fun oneEndingOnTheEighthDayIsNot() {
        assertEquals(emptyList(), take(source("Panel", localTime(8, 0))))
    }

    @Test
    fun oneEndingLaterTodayHasNoDayLeft() {
        clock.instant = localTime(0, 9)
        val end = localTime(0, 22)
        assertEquals(listOf(EndingSubscription("Panel", end, 0)), take(source("Panel", end)))
    }

    @Test
    fun withoutAnEndToComeNothingIsTold() {
        val soon = localTime(2, 12)
        assertEquals(
            emptyList(),
            take(
                source("endless", null, Subscription.ENDLESS),
                source("unread", null, subscription = null),
                source("refused", null, Subscription.EXPIRED),
                source("refused-dated", soon, Subscription.EXPIRED),
                source("reached", clock.now() - 1.hours),
            ),
        )
    }

    /** Only an Xtream account tells when it ends. */
    @Test
    fun aListOrAPortalIsNeverTold() {
        val soon = localTime(2, 12)
        assertEquals(emptyList(), take(source("list", soon, type = SourceType.M3U), source("portal", soon, type = SourceType.STALKER)))
    }

    @Test
    fun severalAreToldTheNearestEndFirst() {
        val told = take(source("Third", localTime(6, 8)), source("First", localTime(1, 8)), source("Second", localTime(3, 8)))
        assertEquals(listOf("First" to 1, "Second" to 3, "Third" to 6), told.map { it.sourceName to it.daysLeft })
    }

    @Test
    fun onceToldTheyAreNotAgainTheSameDayButAreTheNext() {
        val panel = source("Panel", localTime(5, 12))
        clock.instant = localTime(0, 8)
        assertEquals(1, take(panel).size)
        assertEquals(1, take(panel).size, "not told yet: the window may not have shown")
        notices.told(clock.now())
        clock.instant = localTime(0, 23)
        assertEquals(emptyList(), take(panel))
        clock.instant = localTime(1, 0)
        assertEquals(1, take(panel).size)
    }

    /** Reading counts nothing: a source whose account is read later that day is told at the next opening. */
    @Test
    fun nothingToTellLeavesTheDayUncounted() {
        assertEquals(emptyList(), take(source("Far", localTime(20, 12))))
        assertEquals(listOf("Near"), take(source("Near", localTime(2, 12))).map { it.sourceName })
    }

    /** A box whose clock was set ahead, then put right, would keep a day that has not come yet. */
    @Test
    fun aDayToldInTheFutureDoesNotSilenceThem() {
        val panel = source("Panel", localTime(5, 12))
        val now = clock.now()
        clock.instant = now + 30.days
        notices.told(clock.now())
        clock.instant = now
        assertEquals(1, take(panel).size)
    }

    private companion object {
        const val OFFSET_MS = 3_600_000L
        const val DAY_MS = 86_400_000L
    }
}
