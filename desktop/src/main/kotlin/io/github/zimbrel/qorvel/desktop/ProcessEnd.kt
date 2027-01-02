package io.github.zimbrel.qorvel.desktop

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import kotlin.system.exitProcess

/**
 * Ends the process without an error. Java does all it has to; the libraries of the system are then not asked to clean up: those that draw on the
 * screen now and then wait there for ever, and the process, its window gone, would keep the data from the next launch.
 */
internal fun endProcess(): Nothing {
    try {
        // The last one said is the first to run, and it is given the code of the end.
        Native.load("c", EndOfC::class.java).on_exit(NativeLibrary.getInstance("c").getFunction("_exit"), null)
    } catch (_: LinkageError) {
        // Another C library than that of Linux distributions.
    }
    exitProcess(0)
}

@Suppress("FunctionName")
private interface EndOfC : Library {
    fun on_exit(action: Pointer, argument: Pointer?): Int
}
