package io.github.zimbrel.qorvel.tv

import io.github.zimbrel.qorvel.core.update.UpdateChecker
import org.junit.Assert.assertEquals
import org.junit.Test

/** The update API of the GitHub build, in release. */
class UpdateApiReleaseTest {

    /** Without -Pqorvel.updateApiUrl, which only release.yml passes, a release asks GitHub. */
    @Test
    fun updateApiIsGitHubWithoutTheProperty() {
        assertEquals(UpdateChecker.GITHUB_API, BuildInfo.UPDATE_API_URL)
        assertEquals(UpdateChecker.GITHUB_API, Distribution.updateApiUrl)
    }
}
