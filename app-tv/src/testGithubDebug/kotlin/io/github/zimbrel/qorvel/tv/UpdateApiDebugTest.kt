package io.github.zimbrel.qorvel.tv

import io.github.zimbrel.qorvel.core.update.UpdateChecker
import org.junit.Assert.assertEquals
import org.junit.Test

/** The update API of the GitHub build, in debug. */
class UpdateApiDebugTest {

    /** A debug build always asks GitHub, whatever qorvel.updateApiUrl says: only a release may take another channel. */
    @Test
    fun updateApiIsGitHub() {
        assertEquals(UpdateChecker.GITHUB_API, BuildInfo.UPDATE_API_URL)
        assertEquals(UpdateChecker.GITHUB_API, Distribution.updateApiUrl)
    }
}
