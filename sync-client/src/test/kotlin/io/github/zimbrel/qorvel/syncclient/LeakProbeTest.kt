package io.github.zimbrel.qorvel.syncclient

import io.github.zimbrel.qorvel.spec.store.Sealed
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.fail
import org.junit.Test

class LeakProbeTest {
    private fun used(): Long {
        repeat(3) { System.gc(); Thread.sleep(50) }
        return (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / 1024
    }

    private fun fds() = File("/proc/self/fd").list()?.size ?: -1

    @Test
    fun probe() = runBlocking {
        val lines = mutableListOf<String>()
        lines += "max=${Runtime.getRuntime().maxMemory() / 1048576}MiB start used=${used()}KiB fds=${fds()} threads=${Thread.activeCount()}"
        for (round in 1..4) {
            repeat(25) {
                val server = TestServer()
                val store = server.store()
                store.append(listOf(Sealed.entry()))
                store.readSince(null, 10)
                server.stop()
            }
            lines += "after ${round * 25} servers: used=${used()}KiB fds=${fds()} threads=${Thread.activeCount()}"
        }
        fail(lines.joinToString(" | "))
    }
}
