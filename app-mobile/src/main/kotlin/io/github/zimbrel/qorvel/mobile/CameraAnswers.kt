package io.github.zimbrel.qorvel.mobile

import io.github.zimbrel.qorvel.ui.CameraPermission

/**
 * What the user makes of each question about the camera. Android says of a no whether it was the first one, after which it asks once more; it does not tell one that is for good since long, for which
 * it shows no question at all, from a question that was closed without an answer. That one is asked again at the next touch, and the settings come only once that touch led to nothing either.
 */
internal class CameraAnswers {
    private var wasRefusedOnce = false

    /** How many questions in a row left nothing to tell a no from none. */
    private var unclear = 0

    /** Before the question. [wasRefusedOnce]: whether there was a first no. */
    fun asking(wasRefusedOnce: Boolean) {
        this.wasRefusedOnce = wasRefusedOnce
    }

    /** Once it is over, [isRefusedOnce] being what Android says now. */
    fun after(isGiven: Boolean, isRefusedOnce: Boolean): CameraPermission {
        val isUnclear = !isGiven && !isRefusedOnce && !wasRefusedOnce
        unclear = if (isUnclear) unclear + 1 else 0
        return when {
            isGiven -> CameraPermission.GIVEN
            isRefusedOnce || unclear == 1 -> CameraPermission.REFUSED
            else -> CameraPermission.BLOCKED
        }
    }
}
