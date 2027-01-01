package io.github.zimbrel.qorvel.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.db.EndingSubscription
import io.github.zimbrel.qorvel.core.model.Subscription
import io.github.zimbrel.qorvel.core.refresh.RefreshFailure
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.core.vault.DeviceDescription
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.load_error_account_refused
import io.github.zimbrel.qorvel.resources.refresh_not_a_guide
import io.github.zimbrel.qorvel.resources.sources_shrunk_to
import io.github.zimbrel.qorvel.resources.sources_streams
import io.github.zimbrel.qorvel.resources.sources_subscription_endless
import io.github.zimbrel.qorvel.resources.sources_subscription_ends
import io.github.zimbrel.qorvel.resources.sources_subscription_expired_on
import io.github.zimbrel.qorvel.resources.subscription_notice_close
import io.github.zimbrel.qorvel.resources.subscription_notice_ends
import io.github.zimbrel.qorvel.resources.subscription_notice_title
import io.github.zimbrel.qorvel.resources.vault_storage_join
import io.github.zimbrel.qorvel.ui.vault.Hands
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.PluralStringResource
import org.jetbrains.compose.resources.getPluralString
import org.junit.Rule
import org.junit.rules.TestRule

/** What a phone or a PC tells of the subscriptions and of the updates that failed. Fictive values only. */
@OptIn(ExperimentalComposeUiApi::class)
class SubscriptionsTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val now = Instant.parse("2026-12-31T10:00:00Z")
    private var at = now
    private val support = TestAppData(clock = object : Clock { override fun now() = at })
    private val data get() = support.data
    private val loop = SceneLoop()
    private var scene: ImageComposeScene? = null
    private val hands = Hands(loop) { scene!! }

    @AfterTest
    fun stop() {
        scene?.close()
        support.close()
    }

    private fun show(content: @Composable () -> Unit) {
        scene?.close()
        scene = ImageComposeScene(400, 1400, density = Density(1f), coroutineContext = loop) { UiAppTheme { content() } }
    }

    private fun panel(name: String = "Panel", type: Subscription? = Subscription.ENDS, endsAfter: Duration? = 3.days, streams: Long = 2, data: AppData = this.data): String = runBlocking {
        val entry = SourceEntry.Xtream(ADDRESS, USER, PASSWORD).resolve()
        val id = data.sources.await().add(name, entry.addresses.single(), entry.secrets)
        data.database.await().sourceQueries.updateAccount(streams, null, type, endsAfter?.let { now + it }?.toEpochMilliseconds(), id)
        id
    }

    private fun open(source: String? = null, guide: String? = null) = show { SourcesScreenAt(data.sourceManager, data.sourceFlow, {}, Modifier, null, source, null, guide) }

    private fun plural(what: PluralStringResource, count: Int, vararg with: Any) = runBlocking { getPluralString(what, count, *with) }

    private fun day(after: Duration) = UiFormats().date(now + after)

    private fun Hands.keepsTheAccountToItself() = listOf(ADDRESS.substringAfter("//"), USER, PASSWORD).forEach { secret -> assertFalse(nodes().any { secret in it.says() }, "said on the screen") }

    @Test
    fun aSubscriptionSaysItsEndAndItsStreams() = hands.run {
        open(panel())
        until(plural(Res.plurals.sources_streams, 2, 2))
        until(Res.string.sources_subscription_ends, day(3.days))
        keepsTheAccountToItself()

        open(panel("Endless", Subscription.ENDLESS, null, streams = 1))
        until(plural(Res.plurals.sources_streams, 1, 1))
        until(Res.string.sources_subscription_endless)

        open(panel("Over", Subscription.EXPIRED, (-3).days))
        until(Res.string.sources_subscription_expired_on, day((-3).days))

        open(panel("Unread", null, null))
        until(plural(Res.plurals.sources_streams, 2, 2))
        assertFalse(shows(Res.string.sources_subscription_endless))
    }

    @Test
    fun whyAnUpdateFailedIsSaid() = hands.run {
        val id = panel()
        val queries = runBlocking { data.database.await() }.sourceQueries
        queries.updateOutcome(RefreshFailure.ACCOUNT_REFUSED, null, id)
        open(id)
        until(Res.string.load_error_account_refused)
        keepsTheAccountToItself()
        queries.updateOutcome(null, 12, id)
        until(plural(Res.plurals.sources_shrunk_to, 12, 12))
        assertFalse(shows(Res.string.load_error_account_refused))
    }

    @Test
    fun whyAGuideFailedIsSaid() = hands.run {
        val guide = runBlocking {
            panel()
            // Not as the screen adds one, which downloads it at once: that failure would take the place of the one below.
            data.guides.await().add("http://guide.example.invalid/$PASSWORD.xml")
        }
        runBlocking { data.database.await() }.epgSourceQueries.updateFailed(now.toEpochMilliseconds(), 1, RefreshFailure.ANSWER, guide)
        open(guide = guide)
        until(Res.string.refresh_not_a_guide)
        keepsTheAccountToItself()
    }

    private var isTelling = false

    private fun notice(isCovered: () -> Boolean = { false }) = show { isTelling = SubscriptionNotice(data, isCovered()) }

    private val title get() = plural(Res.plurals.subscription_notice_title, 1)

    private fun Hands.isQuiet() = comes({ frames(1) }) { !isTelling } && !shows(title)

    @Test
    fun oneThatEndsSoonIsToldOnceADay() = hands.run {
        panel()
        panel("Far", endsAfter = 20.days)
        notice()
        until(title)
        until(plural(Res.plurals.subscription_notice_ends, 3, "\u2068Panel\u2069", day(3.days), 3))
        assertFalse(shows("Far"))
        assertTrue(isTelling, "whatever else is to be told waits")
        keepsTheAccountToItself()
        touch(Res.string.subscription_notice_close)
        assertTrue(isQuiet())
        assertTrue(comes({ frames(1) }) { runBlocking { data.subscriptionsToTell() }.isEmpty() })

        notice()
        assertTrue(isQuiet(), "told of today already")
        at = now + 1.days
        notice()
        until(title)
    }

    @Test
    fun nothingIsToldOfOneThatEndsLater() = hands.run {
        panel(endsAfter = 9.days)
        notice()
        assertTrue(isQuiet())
    }

    /** The day is counted once it shows: a screen that is locked before the answer is not one. */
    @Test
    fun itIsThereAgainAsTheAppComesBackUntilItIsAnswered() = hands.run {
        panel()
        var isInFront by mutableStateOf(true)
        show { if (isInFront) SubscriptionNotice(data, false) }
        until(title)
        assertTrue(comes({ frames(1) }) { runBlocking { data.subscriptionsToTell() }.isEmpty() }, "counted already")
        isInFront = false
        frames()
        assertFalse(shows(title))
        isInFront = true
        until(title)
        touch(Res.string.subscription_notice_close)
        isInFront = false
        frames()
        isInFront = true
        frames(30)
        assertFalse(shows(title))
    }

    /** The days are counted again before it shows: those of the day before are never said. */
    @Test
    fun leftWithoutAnAnswerUntilTheDayAfterItSaysTheDaysThatAreLeftThen() = hands.run {
        fun left(days: Int) = plural(Res.plurals.subscription_notice_ends, days, "\u2068Panel\u2069", day(3.days), days)
        panel()
        var isInFront by mutableStateOf(true)
        show { if (isInFront) SubscriptionNotice(data, false) }
        until(left(3))
        assertTrue(comes({ frames(1) }) { runBlocking { data.subscriptionsToTell() }.isEmpty() }, "counted already")
        isInFront = false
        frames()
        at = now + 1.days
        isInFront = true
        assertTrue(comes({ frames(1); assertFalse(shows(left(3)), "of the day before") }) { shows(left(2)) })
        touch(Res.string.subscription_notice_close)
        assertTrue(comes({ frames(1) }) { runBlocking { data.subscriptionsToTell() }.isEmpty() }, "that day is counted too")
    }

    /** Nothing is over the words of a vault, nor over its codes. */
    @Test
    fun itWaitsUntilThePageOfTheVaultIsLeft() = hands.run {
        val household = TestAppData(seenInHousehold = { DeviceDescription("Phone", "android") }, clock = support.clock, screens = CoroutineScope(loop))
        household.use { app ->
            runBlocking {
                app.data.database.await()
                app.data.viewers.current.first { it != null }
                panel(data = app.data)
            }
            val steps = BackSteps()
            show {
                CompositionLocalProvider(LocalBackSteps provides steps) { AppRootAt(app.data, Modifier, AppPage.VAULT, offersProfiles = true) }
                SubscriptionNotice(app.data, false)
            }
            until(Res.string.vault_storage_join)
            frames(30)
            assertFalse(shows(title))
            assertTrue(steps.back())
            until(title)
            scene?.close()
            scene = null
        }
    }

    /** Nothing is over a question. */
    @Test
    fun itWaitsWhileSomethingCoversTheScreens() = hands.run {
        panel()
        var isCovered by mutableStateOf(true)
        notice { isCovered }
        frames(30)
        assertFalse(shows(title))
        isCovered = false
        until(title)
    }

    @Test
    fun aChildIsToldNothing() = hands.run {
        val ending = listOf(EndingSubscription("Panel", now + 3.days, 3))
        var shown = 0
        var isChild by mutableStateOf<Boolean?>(null)
        show { isTelling = SubscriptionsToldOf({ ending }, { shown++ }, mayBegin = true, isChild) }
        frames(10)
        assertTrue(isTelling, "nobody is known to watch yet")
        isChild = true
        assertTrue(isQuiet())
        isChild = false
        frames(10)
        assertFalse(shows(title), "as the profile is changed for that of an adult")
        assertEquals(0, shown)
    }

    private companion object {
        const val ADDRESS = "http://panel.example.invalid:8080"
        const val USER = "fictive-user"
        const val PASSWORD = "fictive-password"
    }
}
