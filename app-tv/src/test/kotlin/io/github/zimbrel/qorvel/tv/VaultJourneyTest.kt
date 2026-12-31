package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.performTextInput
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.core.vault.InvitationReading
import io.github.zimbrel.qorvel.core.vault.FreshKeys
import io.github.zimbrel.qorvel.core.vault.PutOutcome
import io.github.zimbrel.qorvel.core.vault.SeenDevices
import io.github.zimbrel.qorvel.core.vault.ShownWords
import io.github.zimbrel.qorvel.core.vault.VaultMember
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.core.vault.WordsCheck
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.vault.CodeOrigin
import io.github.zimbrel.qorvel.tv.vault.CodeShowing
import io.github.zimbrel.qorvel.tv.vault.FakeHouseholdDevices
import io.github.zimbrel.qorvel.tv.vault.FakeWords
import io.github.zimbrel.qorvel.tv.vault.FoundReading
import io.github.zimbrel.qorvel.tv.vault.HouseholdStorage
import io.github.zimbrel.qorvel.tv.vault.Meeting
import io.github.zimbrel.qorvel.tv.vault.Storages
import io.github.zimbrel.qorvel.tv.vault.VaultAccess
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What a household does on its first evening, from the list of the channels to a second device, with the keys of the remote over the whole app. Its words, its codes and its storage open nothing. */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [37], qualifiers = "fr-w960dp-h540dp-land-television-notnight-xhdpi")
class VaultJourneyTest : ProfilesAppTest() {
    private var state = VaultState.NONE
    private var origin: String? = null
    private val exchange = MutableStateFlow(SyncState.STOPPED)
    private val connections = mutableListOf<List<String>>()
    private val devices = FakeHouseholdDevices(FakeHouseholdDevices.TV)

    private val storages = object : Storages {
        override val hosts = flowOf(emptyList<VaultMember>())

        override suspend fun settleHost(host: String, isToLeave: Boolean) = Unit

        override suspend fun connect(origin: String, code: String, words: String, seen: SeenDevices?, without: Set<String>): PutOutcome {
            connections += listOf(origin, code, words)
            this@VaultJourneyTest.origin = origin
            exchange.value = SyncState.UP_TO_DATE
            return PutOutcome.Done
        }

        override suspend fun connect(origin: String, code: String, keys: FreshKeys) = connect(origin, code, "no word", null, emptySet())

        override suspend fun find(origin: String, words: String, isInPlace: Boolean): FoundReading = error("there is a vault here")

        override suspend fun meet(origin: String, code: String, isInPlace: Boolean): Meeting = error("there is a vault here")

        override suspend fun originOf(qrCode: String): CodeOrigin = error("there is a vault here")

        override suspend fun scan(qrCode: String, isInPlace: Boolean): Meeting = error("there is a vault here")

        override suspend fun showCode(isInPlace: Boolean): CodeShowing = error("there is a vault here")
    }

    private fun startWithTheVault() = app.start(
        offersVault = true,
        vaultOf = { real ->
            object : VaultAccess by real {
                override suspend fun state() = state

                override suspend fun prepare(pass: PinPass?): ShownWords {
                    val words = FakeWords()
                    return object : ShownWords by words {
                        override suspend fun confirm(typed: List<String>) = words.confirm(typed).also { if (it == WordsCheck.MADE) state = VaultState.OPEN }
                    }
                }

                override val storage = HouseholdStorage({ storages }, { origin }, exchange, MutableStateFlow(emptySet()))
                override val devices = { _: PinPass? -> this@VaultJourneyTest.devices }
            }
        },
    )

    private fun isOn(text: String) = compose.onAllNodes(isFocused() and hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun shows(text: String) = compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    private fun to(text: String, key: Remote) {
        repeat(6) { if (!isOn(text)) press(key) }
        compose.waitUntil(TIMEOUT_MS) { isOn(text) }
    }

    private fun typeHere(text: String) {
        compose.onNode(isFocused() and hasSetTextAction()).performTextInput(text)
        compose.waitForIdle()
    }

    private fun isAt(word: String) = compose.onAllNodes(isFocused() and hasText(word)).fetchSemanticsNodes().isNotEmpty()

    private fun word(word: String) {
        fun key(key: Remote, times: Int = 1) = repeat(times) { press(key) }
        var at = 0
        for (letter in word) {
            val to = letter - 'a'
            // The last row is one letter short: up before the sides, down after them.
            key(Remote.UP, maxOf(0, at / 9 - to / 9))
            key(if (to % 9 > at % 9) Remote.RIGHT else Remote.LEFT, abs(to % 9 - at % 9))
            key(Remote.DOWN, maxOf(0, to / 9 - at / 9))
            key(Remote.OK)
            at = to
            if (isAt(word)) break
        }
        if (!isAt(word)) key(Remote.DOWN, 3 - at / 9)
        repeat(4) { if (!isAt(word)) key(Remote.LEFT) }
        key(Remote.OK)
    }

    private fun journey() {
        graph = startWithTheVault()
        showPortal()
        openSettings("Profils et sources")
        press(Remote.RIGHT)
        awaitFocus("Profils")
        downTo("Coffre")
        press(Remote.OK)
        awaitFocus("Créer un coffre")
        press(Remote.OK)
        shows("Mot 1 sur 24")
        repeat(24) { press(Remote.OK) }
        shows("Tapez le mot 3")
        for (asked in listOf(3, 11, 24)) word(FakeWords.WORDS[asked - 1])
        awaitFocus("Connecter un stockage")
        press(Remote.OK)
        shows("Il vous faut son adresse et son code de création.")
        awaitFocus("Connecter un stockage")
        press(Remote.OK)
        typeHere("coffre.example.org")
        press(Remote.DOWN)
        typeHere("fictive-code")
        press(Remote.DOWN)
        awaitFocus("Continuer")
        press(Remote.OK)
        shows("Cet appareil se synchronise par coffre.example.org")
        assertEquals(listOf(listOf("https://coffre.example.org", "fictive-code", "no word")), connections)
        awaitFocus("Ajouter un appareil")
        press(Remote.OK)
        shows("Comment l’autre appareil rejoint-il le coffre ?")
        to("Avec un QR code", Remote.RIGHT)
        press(Remote.OK)
        shows("En attente de l’autre appareil")
        back()
        awaitFocus("Avec un code court")
        press(Remote.OK)
        shows("K7MP2 QX4Z9")
        devices.coming.complete(InvitationReading.Met(devices.Guest("Téléphone")))
        shows("« Téléphone » affiche-t-il ce même code ?")
        to("Oui, c’est le même", Remote.RIGHT)
        press(Remote.OK)
        shows("« Téléphone » a sa place dans le coffre.")
        press(Remote.OK)
        awaitFocus("Ajouter un appareil")
        back()
        awaitFocus("Ajouter un appareil")
        to("Fermer", Remote.RIGHT)
        press(Remote.OK)
        awaitFocus("Stockage")
        back()
        awaitFocus("Coffre")
    }

    @Test
    fun aVaultIsMadeThenPutOnAStorageThenADeviceIsAdded() = journey()

    @Test
    fun theSameInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        journey()
    }
}
