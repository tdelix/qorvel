package io.github.zimbrel.qorvel.syncclient

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.JUnitCore

class TmpStressTest {
    @Test
    fun many() {
        val seen = java.util.TreeMap<String, Int>()
        val end = System.nanoTime() + 400_000_000_000L
        var runs = 0
        while (System.nanoTime() < end && runs < 220) {
            runs++
            JUnitCore().run(ClientConformanceTest::class.java).failures.forEach { f ->
                val causes = generateSequence(f.exception) { it.cause }.joinToString("<") { "${it.javaClass.simpleName}:${it.message?.take(90)}" }
                val at = f.exception.stackTrace.firstOrNull { "qorvel" in it.className || "qorvel" in it.className }
                val k = "${f.description.methodName} $causes at $at"
                seen[k] = (seen[k] ?: 0) + 1
            }
        }
        assertEquals("NONE in $runs", seen.entries.joinToString(" ;; ") { "${it.value}x ${it.key}" }.take(1500) + " in $runs")
    }
}
