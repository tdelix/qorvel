package io.github.zimbrel.qorvel.core.catchup

import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.time.Instant

class ReplaySlotTest {

    @Test
    fun aSlotEndsAfterItStarts() {
        val start = Instant.fromEpochSeconds(1_797_250_800)

        assertFailsWith<IllegalArgumentException> { ReplaySlot(start, start) }
        assertFailsWith<IllegalArgumentException> { ReplaySlot(start, Instant.fromEpochSeconds(1_797_250_799)) }
    }
}
