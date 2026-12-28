package io.github.zimbrel.qorvel.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.update.UpdateOffer
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.update.UpdateSearch
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.StateFlow

/**
 * The in-app update in the settings.
 *
 * @param waiting the version that waits for an answer, null without one.
 * @param show opens what it asks, over what plays too.
 * @param search looks for a newer version now.
 * @param takesTestVersions whether the device is offered the test versions; changed from a child's profile with its pass alone.
 */
class UpdateSettings(
    val waiting: StateFlow<UpdateOffer?>,
    val show: () -> Unit,
    val search: () -> Deferred<UpdateSearch>,
    val takesTestVersions: suspend () -> Boolean,
    val takeTestVersions: (takes: Boolean, pass: PinPass?) -> Deferred<SettingEnd>,
)
