package io.github.zimbrel.qorvel.tv.device

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.view.Window
import androidx.metrics.performance.JankStats
import io.github.zimbrel.qorvel.core.device.LevelProposals

/** Counts the frames of a window while it is [enable]d, and tells them to the proposals. */
internal fun interface FrameTracker {
    fun enable(isEnabled: Boolean)
}

/**
 * Measures the frames of the activity in front for [proposals], and only while they are wanted (see [LevelProposals.isWanted]): the
 * tracker is switched off while something plays, at the lightest level, while a proposal waits and while a refusal sleeps, and as
 * soon as the activity is stopped, so that nothing is measured, and nothing runs, when the app is not on screen. [trackerFor] makes the
 * tracker of a window; one that fails to be made leaves the app unmeasured, never broken.
 *
 * [refresh] is called on the main thread when what is wanted may have changed.
 */
internal class JankWatch(
    private val proposals: LevelProposals,
    private val trackerFor: (Window) -> FrameTracker = { window -> jankStatsOn(window, proposals) },
) : Application.ActivityLifecycleCallbacks {

    private var window: Window? = null
    private var tracker: FrameTracker? = null
    private var isStarted = false

    override fun onActivityStarted(activity: Activity) {
        isStarted = true
        if (window !== activity.window) {
            window = activity.window
            tracker = try {
                trackerFor(activity.window)
            } catch (_: Exception) {
                null
            }
        }
        refresh()
    }

    override fun onActivityStopped(activity: Activity) {
        if (window === activity.window) {
            isStarted = false
            tracker?.enable(false)
        }
    }

    /** Measures when the activity is in front and the frames are wanted, and stops when not. */
    fun refresh() {
        tracker?.enable(isStarted && proposals.isWanted())
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}

/** JankStats on [window], its frames going to [proposals] from its own thread. */
private fun jankStatsOn(window: Window, proposals: LevelProposals): FrameTracker {
    val stats = JankStats.createAndTrack(window) { frame -> proposals.onFrame(frame.isJank, frame.frameStartNanos / NANOS_PER_MILLI) }
    return FrameTracker { isEnabled -> stats.isTrackingEnabled = isEnabled }
}

private const val NANOS_PER_MILLI = 1_000_000L
