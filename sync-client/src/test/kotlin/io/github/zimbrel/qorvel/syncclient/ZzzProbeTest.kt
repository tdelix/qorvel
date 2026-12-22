package io.github.zimbrel.qorvel.syncclient

import java.io.File
import java.lang.management.ManagementFactory
import java.lang.management.MemoryType
import org.junit.Assert.fail
import org.junit.Test

class ZzzProbeTest {
    @Test
    fun probe() {
        val peak = ManagementFactory.getMemoryPoolMXBeans().filter { it.type == MemoryType.HEAP }.joinToString(",") { "${it.name.take(8)}=${it.peakUsage.used / 1048576}" }
        val before = (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / 1048576
        repeat(3) { System.gc(); Thread.sleep(100) }
        val after = (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / 1048576
        fail("max=${Runtime.getRuntime().maxMemory() / 1048576}MiB peakByPool(MiB)=$peak usedBeforeGc=${before} usedAfterGc=${after} fds=${File("/proc/self/fd").list()?.size} threads=${Thread.activeCount()}")
    }
}
