package io.github.zimbrel.qorvel.mobile

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.model.Subscription
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A subscription that ends soon, told by the phone. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "en-rUS-w740dp-h360dp-land", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class SubscriptionTogetherTest : OpenedAppTest() {
    override fun prepare() {
        super.prepare()
        runBlocking {
            val panel = SourceEntry.Xtream("http://panel.example.invalid:8080", "fictive-user", "fictive-password").resolve()
            val id = graph.data.sources.await().add("Panel", panel.addresses.single(), panel.secrets)
            graph.data.database.await().sourceQueries.updateAccount(1, null, Subscription.ENDS, (Clock.System.now() + 3.days).toEpochMilliseconds(), id)
        }
    }

    private fun isTold() = isAsked("Subscription ending soon")

    private fun lock() {
        controller.pause().stop()
        compose.waitForIdle()
    }

    private fun unlock() {
        controller.restart().resume()
        compose.waitForIdle()
    }

    /** Sideways, the picture alone is there: it is told over it. */
    @Test
    fun itIsToldOverThePictureAndAgainOnceThePhoneIsUnlocked() {
        watch()
        waitFor("it is told") { isTold() }
        assertTrue("the picture goes on", engine.state.value == PlaybackState.Playing)
        assertFalse("Settings" in words())
        lock()
        unlock()
        waitFor("it is told still") { isTold() }
        compose.onNode(hasText("OK") and hasClickAction()).performClick()
        waitFor("it is answered") { !isTold() }
        lock()
        unlock()
        moment()
        assertFalse("once a day", isTold())
    }

    /** One after the other: the reminder whose time comes meanwhile is told once the subscription is answered, and has all its time. */
    @Test
    fun aReminderWhoseTimeComesUnderItIsToldOnceItIsAnswered() {
        remind()
        watch()
        waitFor("it is told") { isTold() }
        application.ahead = 2.hours + 1.minutes
        moment()
        assertTrue(isTold())
        assertFalse("${words()}", isReminded())
        compose.onNode(hasText("OK") and hasClickAction()).performClick()
        waitFor("the reminder is told") { isReminded() }
        assertFalse(isTold())
    }

    /** A programme of the second channel, in two hours by the clock of the app. */
    private fun remind() = runBlocking {
        val start = Clock.System.now() + 2.hours
        val list = graph.data.effectiveList(ListGrouping.PROVIDER).first { !it?.groups.isNullOrEmpty() }!!
        graph.data.remind(list.channels.entries.single { it.value.name == "Channel 2" }.key, ListedProgramme(start, start + 2.hours, "Night Film")).await()
    }

    private fun isReminded() = words().any { "Night Film" in it }
}
