package io.github.zimbrel.qorvel.tv.sources

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import io.github.zimbrel.qorvel.core.db.EndingSubscription
import io.github.zimbrel.qorvel.tv.HANG_GUARD_MS
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Instant

/** When the subscriptions are read: each start of the app, alone. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
class SubscriptionChecksTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    /** A start while the reading of the previous one is under way reads again: what was read before it may be of another day. */
    @Test
    fun aStartDuringAReadingReadsAgain() {
        val readings = CopyOnWriteArrayList<CompletableDeferred<List<EndingSubscription>>>()
        val found = CopyOnWriteArrayList<List<EndingSubscription>>()
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent {
            SubscriptionChecks(isOnScreen = true, isChild = false, read = { CompletableDeferred<List<EndingSubscription>>().also(readings::add).await() }) { found += it }
        }
        compose.waitUntil(HANG_GUARD_MS) { readings.size == 1 }

        activity.pause().stop()
        activity.restart().start().resume()
        // Read the day before: nothing to tell then.
        readings[0].complete(emptyList())
        compose.waitUntil(HANG_GUARD_MS) { readings.size == 2 }
        readings[1].complete(listOf(ENDING))
        compose.waitUntil(HANG_GUARD_MS) { found.isNotEmpty() }

        assertEquals(listOf(listOf(ENDING)), found)
        activity.pause().stop().destroy()
    }

    private companion object {
        val ENDING = EndingSubscription("Panel", Instant.fromEpochSeconds(1_700_000_000L), 2)
    }
}
