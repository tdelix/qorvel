package io.github.zimbrel.qorvel.tv

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A debug build takes SOURCE_DATE_EPOCH when set, a fixed date otherwise (app-tv/build.gradle.kts):
 * never the last commit, so a commit does not recompile app-tv nor miss the build cache.
 */
class BuildInfoDebugTest {

    @Test
    fun buildTimeIsTheFixedDebugDate() {
        val expected = System.getenv("SOURCE_DATE_EPOCH")?.trim()?.toLong() ?: FIXED_DEBUG_BUILD_TIME
        assertEquals(expected, BuildInfo.BUILD_TIME_EPOCH_SECONDS)
    }

    private companion object {
        // 2026-12-01T00:00:00Z, the debugBuildTime of app-tv/build.gradle.kts.
        const val FIXED_DEBUG_BUILD_TIME = 1_796_083_200L
    }
}
