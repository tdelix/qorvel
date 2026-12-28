package io.github.zimbrel.qorvel.mobile

import android.app.Activity
import androidx.activity.ComponentActivity
import io.github.zimbrel.qorvel.ui.InterfaceQuestion

/** What the application that has these screens gives them. */
interface MobileApp {
    /** The one graph of the process; null where the app is open on the interface of the TV, which has its own. */
    val mobileGraph: MobileGraph?

    /** Whether the interface just opened is to be kept; null where nothing is tried. Nothing plays nor is asked of a provider as long as it is open. */
    val interfaceQuestion: InterfaceQuestion? get() = null

    /** Opens the app by its entry, in the place of [from] and of whatever is under it. */
    fun openEntry(from: Activity)

    /**
     * Opens the app anew, in another process, once nothing of this one is open at a provider and what it writes is written. [from] shows nothing any
     * more, and what played on it was stopped.
     */
    fun restart(from: ComponentActivity)
}

/** The one screen of an interface, as the application drives it when the interface changes. */
interface InterfaceScreen {
    /** Closes all that the app has open, as leaving it does, then has it opened anew. */
    fun restart()

    /** The user keeps the interface tried: the app goes on as after any start. */
    fun interfaceKept()
}
