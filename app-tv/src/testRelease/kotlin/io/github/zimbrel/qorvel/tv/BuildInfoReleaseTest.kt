package io.github.zimbrel.qorvel.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A release takes SOURCE_DATE_EPOCH when the build environment sets it, the last commit's date
 * otherwise (reproducible build). Tests inherit Gradle's environment and run from the
 * module directory, inside the repository.
 */
class BuildInfoReleaseTest {

    @Test
    fun buildTimeIsTheFixedSourcePassedToTheBuild() {
        val expected = System.getenv("SOURCE_DATE_EPOCH")?.trim()?.toLong() ?: lastCommitEpochSeconds()
        assertEquals(expected, BuildInfo.BUILD_TIME_EPOCH_SECONDS)
    }

    @Test
    fun buildTimeIsNotLaterThanTheLastCommit() {
        if (System.getenv("SOURCE_DATE_EPOCH") == null) {
            assertTrue(BuildInfo.BUILD_TIME_EPOCH_SECONDS <= lastCommitEpochSeconds())
        }
    }

    private fun lastCommitEpochSeconds(): Long {
        val process = ProcessBuilder("git", "log", "-1", "--format=%ct").redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText().trim()
        check(process.waitFor() == 0) { "git log failed: $output" }
        return output.toLong()
    }
}
