package io.github.zimbrel.qorvel.ui

import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.ui.live.IdleWarning
import kotlin.test.Test
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.flowOf

/** The settings of the playback, and what is said before it stops by itself. */
class PlaybackCaptureTest {
    private fun settings(hours: Int?, smallWindow: Boolean?) = PlaybackSettings(
        flowOf(hours), { _, _ -> CompletableDeferred(SettingEnd.DONE) }, smallWindow?.let { flowOf(it) }, { _, _ -> CompletableDeferred(SettingEnd.DONE) },
    )

    @Test fun at360() = capture("playback-360", 360) { PlaybackScreen(settings(4, smallWindow = true), {}) }

    /** The device has no small window, and playback never stops by itself. */
    @Test fun neverAt360InLargeTexts() = capture("playback-never-360-text130", 360, 740, fontScale = 1.3f) { PlaybackScreen(settings(null, smallWindow = null), {}) }

    @Test fun warningAt360() = capture("idle-warning-360", 360) { IdleWarning(42.seconds, {}) }

    @Test fun warningInTheSmallWindow() = capture("idle-warning-small-240", 240, 135) { IdleWarning(42.seconds, {}, isSmall = true) }
}
