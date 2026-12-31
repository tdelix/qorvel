package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * What came of the last thing that was asked about the devices, until the user goes on from there. It outlives the screen that asked, which is closed as the app is left by whoever gave a PIN: it is
 * told to whoever opens it next, who gives it again. In memory alone.
 */
@Stable
class Untold {
    var said: List<Said> by mutableStateOf(emptyList())
    private var told: List<Said> = emptyList()

    /** A screen that tells it opens: what one that opened before told already is told no more. */
    fun open() {
        if (said === told) said = emptyList()
        told = said
    }
}
