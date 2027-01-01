package io.github.zimbrel.qorvel.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.db.EndingSubscription
import io.github.zimbrel.qorvel.core.model.Subscription
import io.github.zimbrel.qorvel.core.refresh.RefreshFailure
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/** The management of the saved sources, over the real data, at 360, 600 and 840 dp, at 130 % text and from right to left. */
class SourcesScreenCaptureTest {
    private val support = TestAppData()
    private val data get() = support.data

    @AfterTest
    fun stop() = support.close()

    private fun twoSources(): List<String> = runBlocking {
        val sources = data.sources.await()
        listOf(
            sources.add("Salon", null, SourceSecrets.M3u("http://list.example.invalid/a.m3u")),
            sources.add("Cinema", null, SourceSecrets.M3u("http://other.example.invalid/b.m3u")),
        )
    }

    private fun addGuide(): String = runBlocking {
        check(data.sourceManager.addGuide("http://guide.example.invalid/g.xml", null).await() == SettingEnd.DONE)
        data.sourceManager.kept.first()!!.guides.single().id
    }

    private fun guideScreen(name: String, width: Int, ask: GuideAsk? = null, height: Int = 640, direction: LayoutDirection = LayoutDirection.Ltr) =
        capture(name, width, height, 1f, direction) { SourcesScreenAt(data.sourceManager, data.sourceFlow, {}, Modifier, null, null, null, guideAdded, ask) }

    private lateinit var guideAdded: String

    private fun screen(name: String, width: Int, id: String? = null, ask: SourceAsk? = null, fontScale: Float = 1f, direction: LayoutDirection = LayoutDirection.Ltr, height: Int = 640) =
        capture(name, width, height, fontScale, direction) { SourcesScreenAt(data.sourceManager, data.sourceFlow, {}, Modifier, null, id, ask) }

    @Test fun theListAt360() { twoSources(); screen("sources-list-360", 360) }

    @Test fun theListWithWhatIsThereTwice() { twoSources(); capture("sources-list-twins-360", 360) { SourcesScreenAt(data.sourceManager, data.sourceFlow, {}, Modifier, null, null, null, onTwins = {}) } }

    @Test fun theListAt840() { twoSources(); screen("sources-list-840", 840) }

    @Test fun oneSourceAt360() = screen("sources-detail-360", 360, twoSources()[0], height = 720)

    @Test fun oneSourceAt600() = screen("sources-detail-600", 600, twoSources()[0], height = 720)

    @Test fun oneSourceAt130PercentText() = screen("sources-detail-360-130", 360, twoSources()[0], fontScale = 1.3f, height = 900)

    @Test fun oneSourceFromRightToLeft() = screen("sources-detail-360-rtl", 360, twoSources()[0], direction = LayoutDirection.Rtl, height = 720)

    /** The account said that it is over, and its last list was refused. */
    private fun panel(): String = runBlocking {
        val entry = SourceEntry.Xtream("http://panel.example.invalid", "fictive", "fictive").resolve()
        val id = data.sources.await().add("Panel", entry.addresses.single(), entry.secrets)
        data.database.await().sourceQueries.run {
            updateAccount(2, null, Subscription.EXPIRED, 1_798_000_000_000, id)
            updateOutcome(RefreshFailure.ACCOUNT_EXPIRED, 12, id)
        }
        id
    }

    @Test fun oneSubscriptionAt360() = screen("sources-subscription-360", 360, panel(), height = 900)

    @Test fun oneSubscriptionAt130PercentText() = screen("sources-subscription-360-130", 360, panel(), fontScale = 1.3f, height = 1200)

    private fun ending(name: String, width: Int = 360, fontScale: Float = 1f, direction: LayoutDirection = LayoutDirection.Ltr, height: Int = 400) = capture(name, width, height, fontScale, direction) {
        Box(contentAlignment = Alignment.BottomCenter) {
            SubscriptionPanel(listOf(EndingSubscription("Salon", Instant.fromEpochSeconds(1_798_000_000), 0), EndingSubscription("Cinema", Instant.fromEpochSeconds(1_798_300_000), 3)), onClose = {})
        }
    }

    @Test fun theEndsThatAreNearAt360() = ending("subscriptions-ending-360")

    @Test fun theEndsThatAreNearAt130PercentText() = ending("subscriptions-ending-360-130", fontScale = 1.3f)

    @Test fun theEndsThatAreNearFromRightToLeft() = ending("subscriptions-ending-360-rtl", direction = LayoutDirection.Rtl)

    @Test fun theEndsThatAreNearOnAComputer() = ending("subscriptions-ending-1000", 1000)

    /** Over the picture, on a phone held sideways. */
    @Test fun theEndsThatAreNearOverThePicture() = ending("subscriptions-ending-740x360", 740, height = 360)

    @Test fun theEndsThatAreNearOverThePictureWithTheLargestTexts() = ending("subscriptions-ending-740x360-200", 740, fontScale = 2f, height = 360)

    @Test fun theUpdateIntervalAsked() = screen("sources-interval-360", 360, twoSources()[0], SourceAsk.INTERVAL, height = 640)

    @Test fun theNameAsked() = screen("sources-name-360", 360, twoSources()[0], SourceAsk.NAME, height = 400)

    private fun address(name: String, width: Int = 360, height: Int = 560, fontScale: Float = 1f, direction: LayoutDirection = LayoutDirection.Ltr) = screen(name, width, panel(), SourceAsk.ADDRESS, fontScale, direction, height)

    @Test fun whatAnotherAddressDoesIsSaidAt360() = address("sources-address-360")

    @Test fun whatAnotherAddressDoesIsSaidWithTheLargestTexts() = address("sources-address-360-200", height = 900, fontScale = 2f)

    @Test fun whatAnotherAddressDoesIsSaidFromRightToLeft() = address("sources-address-360-rtl", direction = LayoutDirection.Rtl)

    @Test fun whatAnotherAddressDoesIsSaidOnATablet() = address("sources-address-840", 840)

    @Test fun theDeletionAsksAndSaysWhatIsLost() = screen("sources-delete-360", 360, twoSources()[0], SourceAsk.DELETE, height = 500)

    @Test fun theListWithItsGuidesAt360() { twoSources(); guideAdded = addGuide(); screen("sources-guides-list-360", 360, height = 760) }

    @Test fun oneGuideAt360() { twoSources(); guideAdded = addGuide(); guideScreen("guide-detail-360", 360, height = 640) }

    @Test fun oneGuideFromRightToLeft() { twoSources(); guideAdded = addGuide(); guideScreen("guide-detail-360-rtl", 360, height = 640, direction = LayoutDirection.Rtl) }

    @Test fun theSourcesAGuideServes() { twoSources(); guideAdded = addGuide(); guideScreen("guide-links-360", 360, GuideAsk.LINKS, 400) }

    @Test fun theGuidesOfASource() { val ids = twoSources(); guideAdded = addGuide(); screen("sources-guides-of-360", 360, ids[0], SourceAsk.GUIDES, height = 400) }

    @Test fun theAddressOfANewGuideAsked() = capture("guide-add-360", 360, 360) { SourcesScreenAt(data.sourceManager, data.sourceFlow, {}, Modifier, null, null, null, firstAdding = true) }

    @Test fun theDeletionOfAGuideSaysWhatIsLost() { twoSources(); guideAdded = addGuide(); guideScreen("guide-delete-360", 360, GuideAsk.DELETE, 460) }
}
