package io.github.zimbrel.qorvel.tv.ui.text

import android.database.sqlite.SQLiteDatabaseCorruptException
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.sources.EntryError
import io.github.zimbrel.qorvel.core.sources.InvalidEntry
import io.github.zimbrel.qorvel.core.sources.m3u.M3uException
import io.github.zimbrel.qorvel.core.sources.stalker.StalkerException
import io.github.zimbrel.qorvel.core.sources.xmltv.XmltvException
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamException
import io.github.zimbrel.qorvel.tv.player.StreamGate
import io.github.zimbrel.qorvel.tv.sources.ChannelUnavailable
import kotlinx.coroutines.test.runTest
import org.jetbrains.compose.resources.getSystemResourceEnvironment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Error messages are built outside Compose (a coroutine, a player callback) and translated too. */
@RunWith(RobolectricTestRunner::class)
class LoadFailureTextTest {

    @Test
    @Config(qualifiers = "fr")
    fun httpStatusInFrench() = runTest {
        assertEquals(
            "Chargement impossible : le serveur a répondu 404.",
            loadFailureMessage(NetException.HttpStatus(404), getSystemResourceEnvironment()),
        )
    }

    @Test
    @Config(qualifiers = "de")
    fun httpStatusInGerman() = runTest {
        assertEquals(
            "Laden nicht möglich: Der Server hat mit 404 geantwortet.",
            loadFailureMessage(NetException.HttpStatus(404), getSystemResourceEnvironment()),
        )
    }

    @Test
    @Config(qualifiers = "fr")
    fun timeoutsShareOneMessage() = runTest {
        val environment = getSystemResourceEnvironment()
        val expected = "Chargement impossible : le serveur ne répond pas à temps."
        assertEquals(expected, loadFailureMessage(NetException.ConnectTimeout(), environment))
        assertEquals(expected, loadFailureMessage(NetException.ReadTimeout(), environment))
        assertEquals(expected, loadFailureMessage(NetException.RequestTimeout(), environment))
    }

    /** Nothing was asked of the server: it is not to blame. */
    @Test
    @Config(qualifiers = "fr")
    fun aStreamThatStaysOpenIsSaidInWords() = runTest {
        assertEquals(
            "Chargement impossible pour l’instant : la lecture précédente se ferme encore.",
            loadFailureMessage(StreamGate.StillOpenException(), getSystemResourceEnvironment()),
        )
    }

    /** Nothing closes it: saying that it closes still would be false, and the only way out is to quit. */
    @Test
    @Config(qualifiers = "fr")
    fun aStreamNobodyWillTellClosedSaysHowToGetOut() = runTest {
        assertEquals(
            "La lecture précédente n’est peut-être pas terminée : choisissez « Quitter QorveL », puis rouvrez l’application.",
            loadFailureMessage(StreamGate.StillOpenForGoodException(), getSystemResourceEnvironment()),
        )
    }

    @Test
    @Config(qualifiers = "es")
    fun emptyListInSpanish() = runTest {
        assertEquals("No hay ningún canal en esta lista.", emptyListMessage(getSystemResourceEnvironment()))
    }

    @Test
    @Config(qualifiers = "en")
    fun anUnknownFailureNamesItsClass() = runTest {
        assertEquals(
            "Could not load the list (IllegalStateException).",
            loadFailureMessage(IllegalStateException("secret detail"), getSystemResourceEnvironment()),
        )
    }

    @Test
    @Config(qualifiers = "de")
    fun timeoutAndEmptyListInGerman() = runTest {
        val environment = getSystemResourceEnvironment()
        assertEquals(
            "Laden nicht möglich: Der Server antwortet nicht rechtzeitig.",
            loadFailureMessage(NetException.ReadTimeout(), environment),
        )
        assertEquals("Diese Liste enthält keinen Sender.", emptyListMessage(environment))
    }

    @Test
    @Config(qualifiers = "fr")
    fun anUnknownFailureInFrench() = runTest {
        assertEquals(
            "Chargement impossible (IllegalStateException).",
            loadFailureMessage(IllegalStateException("secret detail"), getSystemResourceEnvironment()),
        )
    }

    @Test
    @Config(qualifiers = "it")
    fun anUnsupportedLanguageFallsBackToEnglish() = runTest {
        assertEquals("There is no channel in this list.", emptyListMessage(getSystemResourceEnvironment()))
    }

    @Test
    @Config(qualifiers = "fr")
    fun everyFailureOfASourceHasItsOwnWordsWithoutItsClass() = runTest {
        val environment = getSystemResourceEnvironment()
        val failures = listOf(
            XtreamException.AuthRefused(), XtreamException.AccountExpired(null), XtreamException.AccountDisabled(),
            XtreamException.InvalidResponse(), StalkerException.AuthRefused(), StalkerException.InvalidResponse(),
            StalkerException.TooManyPages(), M3uException.ListTooLarge(), M3uException.NoSpace(), ChannelUnavailable(),
            SQLiteDatabaseCorruptException("secret detail"), XmltvException.Truncated(), XmltvException.NotXmltv(),
            M3uException.Unreadable(), M3uException.FileDamaged(), M3uException.FileUnavailable(),
        ) + EntryError.entries.map(::InvalidEntry)

        val messages = failures.map { loadFailureMessage(it, environment) }

        failures.zip(messages).forEach { (failure, message) ->
            assertFalse(message, failure::class.simpleName!! in message || message.startsWith("Chargement impossible ("))
        }
        assertEquals("Ce compte a expiré.", messages[1])
        assertEquals("Il n’y a pas assez de place libre sur cet appareil pour charger la liste.", messages[8])
        // The same words for the unreadable answer of any provider, and for a list too large of either.
        assertEquals(failures.size - 4, messages.toSet().size)
    }
}
