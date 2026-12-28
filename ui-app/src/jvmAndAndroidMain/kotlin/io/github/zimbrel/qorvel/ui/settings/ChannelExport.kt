package io.github.zimbrel.qorvel.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import kotlinx.coroutines.Deferred

/**
 * The list of the channels, written to be read elsewhere.
 *
 * @param write writes it where [share] finds it.
 * @param share hands it over to another app, which the viewer chooses; false when there is none.
 */
class ChannelExport(val write: (PinPass?) -> Deferred<SettingEnd>, val share: () -> Boolean)
