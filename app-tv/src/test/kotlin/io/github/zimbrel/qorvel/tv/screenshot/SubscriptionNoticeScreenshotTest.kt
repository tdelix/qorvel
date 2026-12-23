package io.github.zimbrel.qorvel.tv.screenshot

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.db.EndingSubscription
import io.github.zimbrel.qorvel.tv.sources.SubscriptionNotice
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import org.junit.Test
import kotlin.time.Instant

/** The end of the subscriptions told as the app opens: one line a source, the nearest end first. Fictive names. */
class SubscriptionNoticeScreenshotTest : ScreenshotTest() {

    private val ending = listOf(
        EndingSubscription("Salon", Instant.parse("2026-12-12T21:00:00Z"), 0),
        EndingSubscription("Panneau du chalet", Instant.parse("2026-12-15T09:30:00Z"), 3),
        EndingSubscription("Sport", Instant.parse("2026-12-19T09:30:00Z"), 7),
    )

    @Test
    fun theNotice() = screenshots("subscription-notice") {
        AppScreen { SubscriptionNotice(ending, onShown = {}, onClose = {}) }
    }

    /** Laid out from right to left, as Arabic and Hebrew will be; the longest texts, the German ones, stand for theirs. */
    @Test
    fun theNoticeFromRightToLeft() = screenshot("subscription-notice-rtl") {
        InterfaceLanguage("de") {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                AppScreen { SubscriptionNotice(ending, onShown = {}, onClose = {}) }
            }
        }
    }
}
