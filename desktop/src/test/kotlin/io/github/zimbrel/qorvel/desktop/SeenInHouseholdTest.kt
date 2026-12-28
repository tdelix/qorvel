package io.github.zimbrel.qorvel.desktop

import io.github.zimbrel.qorvel.core.vault.DeviceDescription
import kotlin.test.Test
import kotlin.test.assertEquals

/** What the other devices see of a computer. Fictive names only. */
class SeenInHouseholdTest {
    @Test
    fun itIsSeenByItsNameOnTheNetworkAndItsSystem() {
        assertEquals(DeviceDescription("DESK", "windows"), seenInHousehold({ mapOf("COMPUTERNAME" to "DESK")[it] }, { null }, "Windows 11"))
        assertEquals(DeviceDescription("desk", "linux"), seenInHousehold({ null }, { "desk\n" }, "Linux"))
        assertEquals(DeviceDescription("PC", "macos"), seenInHousehold({ "" }, { " \n" }, "Mac OS X"))
    }
}
