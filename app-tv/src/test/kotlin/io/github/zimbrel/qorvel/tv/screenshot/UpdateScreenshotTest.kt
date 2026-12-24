package io.github.zimbrel.qorvel.tv.screenshot

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.update.UpdateCheck
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.update.UpdateDialogs
import io.github.zimbrel.qorvel.tv.update.FakeInstaller
import io.github.zimbrel.qorvel.tv.update.FakePermission
import io.github.zimbrel.qorvel.tv.update.FakeUpdateFiles
import io.github.zimbrel.qorvel.tv.update.OFFER
import io.github.zimbrel.qorvel.tv.update.UpdateFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Test
import kotlin.time.Duration

/** The update offered over a screen: the dialog every step of the update shares. */
class UpdateScreenshotTest : ScreenshotTest() {

    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val flow = UpdateFlow(scope, FakeUpdateFiles(), FakeInstaller(), FakePermission(), { Duration.ZERO }) { UpdateCheck.Offer(OFFER) }

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun theOffer() = screenshots("update-offer") {
        AppScreen { UpdateDialogs(flow, playing = false) }
    }

    /** An offer that comes over a channel that plays: a short notice, no window. */
    @Test
    fun theNoticeOverAPlayback() = screenshots("update-notice") {
        AppScreen { UpdateDialogs(flow, playing = true) }
    }

    /** Laid out from right to left, as Arabic and Hebrew will be; the longest texts, the German ones, stand for theirs. */
    @Test
    fun theOfferFromRightToLeft() = screenshot("update-offer-rtl") {
        InterfaceLanguage("de") {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                AppScreen { UpdateDialogs(flow, playing = false) }
            }
        }
    }
}
