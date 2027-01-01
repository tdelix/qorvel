package io.github.zimbrel.qorvel.ui.settings

import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import kotlinx.coroutines.Deferred

/**
 * The list of the channels, written to be read elsewhere.
 *
 * @param write writes it where [share] finds it.
 * @param share hands it over to another app, or to a folder, which the viewer chooses; false when there is none, or it does not take it.
 * @param savedAs the file [share] just made, null when it made none that the viewer is to find.
 */
class ChannelExport(val write: (PinPass?) -> Deferred<SettingEnd>, val share: suspend () -> Boolean, val savedAs: () -> String? = { null })
