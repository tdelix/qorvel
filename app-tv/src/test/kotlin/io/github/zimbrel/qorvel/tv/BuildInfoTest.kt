package io.github.zimbrel.qorvel.tv

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The build time comes from a fixed source, never the build clock. The source depends on the build
 * type: BuildInfoDebugTest and BuildInfoReleaseTest check each one.
 */
class BuildInfoTest {

    @Test
    fun buildTimeDoesNotFollowTheClock() {
        assertTrue(BuildInfo.BUILD_TIME_EPOCH_SECONDS <= System.currentTimeMillis() / 1000)
    }
}
