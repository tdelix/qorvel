package io.github.zimbrel.qorvel.ui

import io.github.zimbrel.qorvel.core.device.StartScreen
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.Flow

/**
 * How this device plays, and how it asks to change it: [smallWindow] is null where the device has none. From a child's profile, its [pin] is asked for.
 * [offersTracks] where the player follows the languages the profile chooses for the audio and the subtitles.
 * [startScreen] is what was chosen to open on, null until something is; it is null itself where that is not offered. None chosen gives it back what it does until then.
 */
class PlaybackSettings(
    val idleStop: Flow<Int?>,
    val chooseIdleStop: (Int?, PinPass?) -> Deferred<SettingEnd>,
    val smallWindow: Flow<Boolean>?,
    val chooseSmallWindow: (Boolean, PinPass?) -> Deferred<SettingEnd>,
    val pin: PinSource? = null,
    val offersTracks: Boolean = false,
    val startScreen: Flow<StartScreen?>? = null,
    val chooseStartScreen: (StartScreen?, PinPass?) -> Deferred<SettingEnd> = { _, _ -> CompletableDeferred(SettingEnd.FAILED) },
) {
    constructor(data: AppData, hasSmallWindow: Boolean, pin: PinSource? = null, offersTracks: Boolean = false) : this(
        data.idleStop(), data::chooseIdleStop, if (hasSmallWindow) data.smallWindow() else null, data::chooseSmallWindow, pin, offersTracks, data.startScreen(), data::chooseStartScreen,
    )
}
