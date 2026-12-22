package io.github.zimbrel.qorvel.tv.logo

import io.github.zimbrel.qorvel.core.device.RenderLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LogoBudgetTest {

    @Test
    fun eachLevelHasItsBounds() {
        assertEquals(LogoBudget(decodePx = 64, memoryBytes = 2 * MIB, diskBytes = 16 * MIB, downloads = 2), LogoBudget.of(RenderLevel.LIGHT))
        assertEquals(LogoBudget(decodePx = 128, memoryBytes = 8 * MIB, diskBytes = 48 * MIB, downloads = 3), LogoBudget.of(RenderLevel.STANDARD))
        assertEquals(LogoBudget(decodePx = 256, memoryBytes = 32 * MIB, diskBytes = 128 * MIB, downloads = 3), LogoBudget.of(RenderLevel.RICH))
    }

    /** OkHttp runs 5 requests at a time to one host: those left are for the channel played and the imports. */
    @Test
    fun noLevelTakesAllTheConnectionsOfAProvider() {
        RenderLevel.entries.forEach { assertTrue(it.name, LogoBudget.of(it).downloads <= 3) }
    }

    private companion object {
        const val MIB = 1024L * 1024
    }
}
