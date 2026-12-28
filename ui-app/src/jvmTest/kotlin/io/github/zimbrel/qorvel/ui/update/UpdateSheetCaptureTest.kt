package io.github.zimbrel.qorvel.ui.update

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.update_cancel
import io.github.zimbrel.qorvel.resources.update_close
import io.github.zimbrel.qorvel.resources.update_downloading
import io.github.zimbrel.qorvel.resources.update_error_network
import io.github.zimbrel.qorvel.resources.update_failed_title
import io.github.zimbrel.qorvel.resources.update_install
import io.github.zimbrel.qorvel.resources.update_later
import io.github.zimbrel.qorvel.resources.update_offer_message
import io.github.zimbrel.qorvel.resources.update_offer_title
import io.github.zimbrel.qorvel.resources.update_permission_message
import io.github.zimbrel.qorvel.resources.update_permission_open
import io.github.zimbrel.qorvel.resources.update_permission_title
import io.github.zimbrel.qorvel.resources.update_retry
import io.github.zimbrel.qorvel.resources.update_running_title
import io.github.zimbrel.qorvel.ui.capture
import kotlin.test.Test
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The messages of the in-app update, as a phone, a tablet and large texts show them. */
class UpdateSheetCaptureTest {
    @Composable
    private fun Said(title: StringResource, message: String, vararg actions: StringResource) =
        UpdatePanel(UpdateMessage(stringResource(title), message, actions.map { UpdateAction(stringResource(it)) {} }) {})

    private fun offer(name: String, width: Int, height: Int = 640, fontScale: Float = 1f, direction: LayoutDirection = LayoutDirection.Ltr) = capture("update-offer-$name", width, height, fontScale, direction) {
        Said(Res.string.update_offer_title, stringResource(Res.string.update_offer_message, "0.0.22", "64"), Res.string.update_install, Res.string.update_later)
    }

    private fun permission(name: String, width: Int, height: Int = 640, fontScale: Float = 1f) = capture("update-permission-$name", width, height, fontScale) {
        Said(Res.string.update_permission_title, stringResource(Res.string.update_permission_message), Res.string.update_permission_open, Res.string.update_later)
    }

    @Test fun offerAt360() = offer("360", 360)

    @Test fun offerAt600() = offer("600", 600, 960)

    @Test fun offerAt840() = offer("840", 840, 600)

    @Test fun offerInTextsTwiceAsLarge() = offer("360-text200", 360, fontScale = 2f)

    @Test fun offerFromRightToLeft() = offer("360-rtl", 360, direction = LayoutDirection.Rtl)

    @Test fun permissionAt360() = permission("360", 360)

    /** The buttons are reached by scrolling. */
    @Test fun permissionInTextsTwiceAsLarge() = permission("360-text200", 360, fontScale = 2f)

    /** The same for a phone held sideways. */
    @Test fun permissionSidewaysInTextsTwiceAsLarge() = permission("640-text200", 640, 360, 2f)

    @Test fun downloadAt360() = capture("update-download-360", 360) {
        Said(Res.string.update_running_title, stringResource(Res.string.update_downloading, "0.0.22"), Res.string.update_cancel)
    }

    @Test fun failureAt360() = capture("update-failure-360", 360) {
        Said(Res.string.update_failed_title, stringResource(Res.string.update_error_network), Res.string.update_retry, Res.string.update_close)
    }
}
