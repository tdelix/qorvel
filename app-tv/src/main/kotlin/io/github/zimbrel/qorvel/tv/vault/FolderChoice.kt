package io.github.zimbrel.qorvel.tv.vault

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.zimbrel.qorvel.core.device.Absence
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * A folder of the backups being chosen, which is done in another app: what the PIN opened stays open meanwhile, for that choice alone. One that takes
 * as long as an absence, or whose app never answered, is no way back to it.
 *
 * @param elapsed the time since the device started, its sleep included.
 */
class FolderChoice(elapsed: () -> Duration = { SystemClock.elapsedRealtime().milliseconds }) {
    private val absence = Absence(elapsed)

    /** From the way to the other app to its answer. */
    var isUnderWay = false
        private set
    private var isTooLate = false

    fun begins() {
        absence.left()
        isTooLate = false
        isUnderWay = true
    }

    /** The other app answered: false for too late, and nothing is to come of it. */
    fun ends(): Boolean {
        isUnderWay = false
        isTooLate = absence.isLongAtReturn()
        return !isTooLate
    }

    /** The app is back in front, once or for each who asks: whether the choice says nothing of who is there. */
    fun isLostAtReturn(): Boolean {
        if (isUnderWay) {
            isUnderWay = false
            isTooLate = true
        }
        return isTooLate
    }

    /** What was open is closed: the next return says nothing of this choice. */
    fun isOver() {
        isTooLate = false
    }
}

/** Has [onClose] called as the app is left, while [isOpenByPin]: whoever comes back may be somebody else. Not for the [choice] of a folder, null where none is made. */
@Composable
internal fun ClosesAsTheAppIsLeft(choice: FolderChoice?, isOpenByPin: Boolean, onClose: () -> Unit) {
    val isOpen by rememberUpdatedState(isOpenByPin)
    val close by rememberUpdatedState(onClose)
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (isOpen && choice?.isUnderWay != true) close() }
    // The answer of the other app comes before this.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { if (choice?.isLostAtReturn() == true && isOpen) close() }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { choice?.isOver() }
}
