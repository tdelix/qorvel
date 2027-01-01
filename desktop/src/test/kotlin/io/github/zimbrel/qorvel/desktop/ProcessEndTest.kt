package io.github.zimbrel.qorvel.desktop

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import java.io.File
import java.nio.file.Files
import java.nio.file.Paths
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProcessEndTest {
    /** As the drivers of a screen were seen to do, now and then: the window was gone, and its process kept the data for ever. */
    @Test
    fun aLibraryThatWaitsAtTheEndDoesNotKeepTheProcess() {
        val left = Files.createTempFile("process-end", null).toFile()
        val process = ProcessBuilder(Paths.get(System.getProperty("java.home"), "bin", "java").toString(), "-cp", System.getProperty("java.class.path"), EndingProgram::class.java.name, left.path)
            .redirectErrorStream(true).start()
        try {
            assertTrue(process.waitFor(20, TimeUnit.SECONDS), "still there")
            assertEquals(0, process.exitValue(), process.inputStream.bufferedReader().readText())
            assertFalse(left.exists(), "Java does what it has to first")
        } finally {
            process.destroyForcibly()
            left.delete()
        }
    }
}

/** Ends with a library that never does. */
object EndingProgram {
    @Suppress("FunctionName")
    private interface C : Library {
        fun __cxa_atexit(action: Pointer, argument: Pointer?, library: Pointer?): Int
    }

    @JvmStatic
    fun main(args: Array<String>) {
        File(args.single()).deleteOnExit()
        check(Native.load("c", C::class.java).__cxa_atexit(NativeLibrary.getInstance("c").getFunction("pause"), null, null) == 0)
        endProcess()
    }
}
