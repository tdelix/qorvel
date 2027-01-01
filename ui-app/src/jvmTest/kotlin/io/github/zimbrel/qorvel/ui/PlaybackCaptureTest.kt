package io.github.zimbrel.qorvel.ui

import io.github.zimbrel.qorvel.ui.live.IdleWarning
import kotlin.test.Test
import kotlin.time.Duration.Companion.seconds

/** What is said before the playback stops by itself. */
class PlaybackCaptureTest {
    @Test fun warningAt360() = capture("idle-warning-360", 360) { IdleWarning(42.seconds, {}) }

    @Test fun warningInTheSmallWindow() = capture("idle-warning-small-240", 240, 135) { IdleWarning(42.seconds, {}, isSmall = true) }
}
