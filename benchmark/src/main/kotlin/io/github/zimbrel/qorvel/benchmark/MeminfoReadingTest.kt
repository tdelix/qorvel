package io.github.zimbrel.qorvel.benchmark

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

/** The memory of an app read from what the system says of it. Fictive figures. */
@RunWith(AndroidJUnit4::class)
class MeminfoReadingTest {

    private fun android7(name: String, total: Int, pid: Int = 4242) = """
        |** MEMINFO in pid $pid [$name] **
        |                   Pss  Private  Private  SwapPss     Heap     Heap     Heap
        |                 Total    Dirty    Clean    Dirty     Size    Alloc     Free
        |                ------   ------   ------   ------   ------   ------   ------
        |  Native Heap    30000    29000        0        0    40000    35000     5000
        |  Dalvik Heap    20000    19000        0        0    30000    25000     5000
        |        TOTAL   $total   150000    20000        7    70000    60000    10000
        |
        | App Summary
        |                       Pss(KB)
        |                        ------
        |           Java Heap:    19000
        |               TOTAL:   $total      TOTAL SWAP PSS:        7
    """.trimMargin()

    private fun report(vararg processes: String) = "Applications Memory Usage (in Kilobytes):\nUptime: 1 Realtime: 1\n\n" + processes.joinToString("\n\n")

    @Test
    fun theTotalOfAnAppIsItsPssInWholeMegabytes() = assertEquals(183, pssMb(report(android7(APP, 187_456)), APP))

    @Test
    fun soItIsOnARecentSystem() {
        val recent = report(android7(APP, 187_456)).lines().filterNot { it.trimStart().startsWith("TOTAL ") }.joinToString("\n")
            .replace("TOTAL:   187456      TOTAL SWAP PSS:        7", "TOTAL PSS:   187456            TOTAL RSS:   250000       TOTAL SWAP PSS:        7")
        assertEquals(183, pssMb(recent, APP))
    }

    @Test
    fun allTheProcessesOfAnAppCount() = assertEquals(200, pssMb(report(android7(APP, 153_600), android7("$APP:other", 51_200, pid = 4243)), APP))

    @Test
    fun anAppThatDoesNotRunHoldsNoMemoryRead() {
        val failure = assertThrows(IllegalStateException::class.java) { pssMb("No process found for: $APP", APP) }
        assertEquals("No memory read for $APP", failure.message)
    }

    private companion object {
        const val APP = "fictive.app"
    }
}
