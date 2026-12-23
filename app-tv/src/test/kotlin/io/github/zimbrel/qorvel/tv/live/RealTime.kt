package io.github.zimbrel.qorvel.tv.live

import android.os.Looper
import android.os.SystemClock
import androidx.compose.ui.test.junit4.ComposeTestRule
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Runs the main looper and the screen of [compose] until [done], their clocks kept to real time: the streams of a local server
 * and the real engine go at that pace, and a screen whose time ran ahead would see them stall. Running the looper until a
 * condition would move its clock on to the next delayed task, seconds ahead at times, and a frame would round each step up to
 * its 16 ms; only what is due runs here, and nothing else moves the screen's clock meanwhile, a look at it in [done] included.
 */
internal fun runInRealTime(compose: ComposeTestRule, timeoutMs: Long, done: () -> Boolean) {
    val autoAdvance = compose.mainClock.autoAdvance
    compose.mainClock.autoAdvance = false
    try {
        val start = System.nanoTime()
        var last = start
        val looper = shadowOf(Looper.getMainLooper())
        while (true) {
            looper.idle()
            if (done()) return
            val now = System.nanoTime()
            if (now - start > timeoutMs * NANOS_PER_MS) throw TimeoutException("not done in $timeoutMs ms")
            val passed = (now - last) / NANOS_PER_MS
            if (passed > 0) {
                last += passed * NANOS_PER_MS
                val looperAt = SystemClock.uptimeMillis()
                compose.mainClock.advanceTimeBy(passed, ignoreFrameDuration = true)
                // The screen's clock may move the looper's on with it, or not.
                val behind = passed - (SystemClock.uptimeMillis() - looperAt)
                if (behind > 0) looper.idleFor(behind, TimeUnit.MILLISECONDS)
            } else {
                Thread.sleep(1)
            }
        }
    } finally {
        compose.mainClock.autoAdvance = autoAdvance
    }
}

private const val NANOS_PER_MS = 1_000_000L
