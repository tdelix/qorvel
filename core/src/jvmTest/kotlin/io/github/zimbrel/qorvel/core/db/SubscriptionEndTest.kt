package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.model.Subscription
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds

class SubscriptionEndTest {

    private val driver = inMemoryDriver()
    private val store = SourceStore(createDatabase(driver), FixedClock(FIXED_INSTANT))
    private val source = store.get(store.add(SourceType.XTREAM, "Panel", SourceAddress("example.invalid")))!!
    private val now = FIXED_INSTANT

    @AfterTest
    fun closeDriver() = driver.close()

    private fun told(subscription: Subscription?, end: kotlin.time.Instant? = null) =
        source.copy(subscription = subscription, subscription_end = end?.toEpochMilliseconds()).subscriptionEnd(now)

    @Test
    fun anAccountNeverReadTellsNothing() {
        assertEquals(SubscriptionEnd.Unread, told(null))
    }

    @Test
    fun anAccountWithoutAnEndIsNotAnAccountNeverRead() {
        assertEquals(SubscriptionEnd.Endless, told(Subscription.ENDLESS))
    }

    @Test
    fun anEndToComeIsGivenAndOneReachedSinceIsExpired() {
        assertEquals(SubscriptionEnd.Ends(now + 10.days), told(Subscription.ENDS, now + 10.days))
        assertEquals(SubscriptionEnd.Expired(now), told(Subscription.ENDS, now))
        assertEquals(SubscriptionEnd.Expired(now - 1.milliseconds), told(Subscription.ENDS, now - 1.milliseconds))
    }

    /** The provider said so: whatever date it gave, even one to come. */
    @Test
    fun anAccountRefusedAsExpiredIsExpiredWithOrWithoutADate() {
        assertEquals(SubscriptionEnd.Expired(now - 3.days), told(Subscription.EXPIRED, now - 3.days))
        assertEquals(SubscriptionEnd.Expired(now + 3.days), told(Subscription.EXPIRED, now + 3.days))
        assertEquals(SubscriptionEnd.Expired(null), told(Subscription.EXPIRED))
    }
}
