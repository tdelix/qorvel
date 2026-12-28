package io.github.zimbrel.qorvel.tv.ui.text

import io.github.zimbrel.qorvel.tv.update.DownloadRefusal
import io.github.zimbrel.qorvel.tv.update.DownloadRefusal.NETWORK
import io.github.zimbrel.qorvel.tv.update.DownloadRefusal.NO_SPACE
import kotlinx.coroutines.test.runTest
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.getSystemResourceEnvironment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Why an update was not installed, in the user's words. */
@RunWith(RobolectricTestRunner::class)
class UpdateTextTest {

    private suspend fun text(reason: DownloadRefusal) = getString(getSystemResourceEnvironment(), refusalText(reason))

    @Test
    fun threeMessagesInEachLanguageWithoutAnyTechnicalName() = runTest {
        listOf("en", "fr", "nl", "de", "es").forEach { language ->
            RuntimeEnvironment.setQualifiers(language)
            val texts = DownloadRefusal.entries.associateWith { text(it) }
            // The refused files share one message; the network and the space have their own.
            val files = texts - NETWORK - NO_SPACE
            assertEquals(language, 1, files.values.toSet().size)
            assertEquals(language, 3, texts.values.toSet().size)
            texts.forEach { (reason, text) ->
                assertFalse("$language: $text", reason.name in text || "http" in text)
            }
        }
    }

    @Test
    @Config(qualifiers = "fr")
    fun theNetworkMessageAsksToTryAgain() = runTest {
        assertEquals("Le téléchargement a échoué. Vérifiez la connexion, puis réessayez.", text(NETWORK))
    }

    @Test
    fun aSizeIsRoundedUpToWholeMegabytes() {
        assertEquals(42, megabytes(41_500_000))
        assertEquals(1, megabytes(1))
        assertEquals(41, megabytes(41_000_000))
    }
}
