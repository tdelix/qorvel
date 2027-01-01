package io.github.zimbrel.qorvel.tv.vault

import androidx.activity.ComponentDialog
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.backup.AutomaticBackupState
import io.github.zimbrel.qorvel.core.backup.DevicesFrom
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ProfilePins
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.core.sync.JournalWarning
import io.github.zimbrel.qorvel.core.sync.KeyringIssue
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.core.sync.TakeBackOutcome
import io.github.zimbrel.qorvel.core.vault.HouseholdDevices
import io.github.zimbrel.qorvel.core.vault.InvitationReading
import io.github.zimbrel.qorvel.core.vault.LetInOutcome
import io.github.zimbrel.qorvel.core.vault.FreshKeys
import io.github.zimbrel.qorvel.core.vault.PutOutcome
import io.github.zimbrel.qorvel.core.vault.SeenDevices
import io.github.zimbrel.qorvel.core.vault.ShownWords
import io.github.zimbrel.qorvel.core.vault.VaultMember
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.tv.profiles.AskedPin
import io.github.zimbrel.qorvel.tv.profiles.PIN_FIELD_TAG
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource

/** What the settings show of the vault, whose words open nothing. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-land-television-xhdpi")
class VaultHostTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val remote by lazy { RemoteRobot(compose) }
    private val words = FakeWords()
    private val vault = object : VaultAccess {
        /** Each state it is read in; it cannot be read once there is none left. */
        val states = ArrayDeque<VaultState>()
        var reads = 0
        var prepared = 0

        override var storage: HouseholdStorage? = null
        override var backups: HouseholdBackups? = null
        override var devices: ((PinPass?) -> HouseholdDevices)? = null
        override val untold = Untold()

        /** The PIN of an adult that a vault asks for, by [right]. */
        var right: PinPass? = null
        val askedFor = mutableListOf<PinPass?>()

        override suspend fun pinToEnter(pass: PinPass?): AskedPin? {
            askedFor += pass
            return right?.takeIf { it != pass }?.let { its -> AskedPin(ViewerProfile(its.profileId, "Mamie", null, hasPin = true), PinSource({ PinAttempt.Right(its) }, { Duration.ZERO })) }
        }

        override suspend fun state(): VaultState {
            reads++
            return states.removeFirst()
        }

        override suspend fun prepare(pass: PinPass?): ShownWords {
            prepared++
            return words
        }
    }
    private val restores = FakeRestores().apply { from = DevicesFrom.STORAGE }
    private var origin: String? = null
    private val exchange = MutableStateFlow(SyncState.STOPPED)
    private val warnings = MutableStateFlow(emptySet<JournalWarning>())
    private val connections = mutableListOf<List<String>>()

    /** What comes of the vault that goes to the storage, then that it is done. */
    private val puts = ArrayDeque<PutOutcome>()
    private var isBroken = false
    private var answer: CompletableDeferred<Unit>? = null
    private val time = TestTimeSource()
    private val began = time.markNow()
    private val elapsed = { began.elapsedNow() }

    /** Each gives this device its place there, as the real ones do. */
    private val storages = object : Storages {
        override suspend fun connect(origin: String, code: String, words: String, seen: SeenDevices?, without: Set<String>): PutOutcome {
            connections += listOf(origin, code, words)
            return (puts.removeFirstOrNull() ?: PutOutcome.Done).also { if (it == PutOutcome.Done) this@VaultHostTest.origin = origin }
        }

        override suspend fun connect(origin: String, code: String, keys: FreshKeys): PutOutcome {
            assertFalse(words.keys.isClosed)
            assertEquals(words.keys, keys)
            connections += listOf(origin, code)
            answer?.await()
            if (isBroken) throw IllegalStateException("fictive")
            return (puts.removeFirstOrNull() ?: PutOutcome.Done).also { if (it == PutOutcome.Done) this@VaultHostTest.origin = origin }
        }

        override suspend fun find(origin: String, words: String, isInPlace: Boolean): FoundReading = restores.read(origin, words).also { this@VaultHostTest.origin = origin }

        override suspend fun meet(origin: String, code: String, isInPlace: Boolean): Meeting = error("no short code here")

        override suspend fun originOf(qrCode: String): CodeOrigin = error("a TV has no camera")

        override suspend fun scan(qrCode: String, isInPlace: Boolean): Meeting = error("a TV has no camera")

        override suspend fun showCode(isInPlace: Boolean) = CodeShowing.Shown(FakeQrToRead())

        override val hosts = flowOf(emptyList<VaultMember>())

        override suspend fun settleHost(host: String, isToLeave: Boolean) = Unit
    }
    private var failed = 0
    private var left = 0

    private fun open(vararg states: VaultState) {
        vault.states += states
        remote.open { VaultHost(vault, pass = null, onFailed = { failed++ }, onTop = { left++ }, elapsed) }
    }

    private fun openWithAStorage(vararg states: VaultState) {
        vault.storage = HouseholdStorage({ storages }, { origin }, exchange, warnings)
        open(*states)
    }

    private fun type(text: String) {
        compose.onNode(isFocused() and hasSetTextAction()).performTextInput(text)
        compose.waitForIdle()
    }

    private fun make() {
        remote.ok()
        remote.ok(24)
        listOf("window", "garden", "act").forEach(remote::word)
    }

    @Test
    fun itIsReadAgainOnceOneIsMade() {
        open(VaultState.NONE, VaultState.OPEN)
        assertEquals("it opens on what there is", 1, vault.reads)
        assertEquals("nothing is made by itself", 0, vault.prepared)
        make()
        remote.shows("Votre coffre est sur cet appareil")
        remote.showsNot("n’ouvrent pas ce coffre")
        assertEquals(2, vault.reads)
        assertTrue(words.isClosed)
        remote.back()
        assertEquals(1, left)
        assertEquals(0, failed)
    }

    /** It is written: nobody is to be told that nothing was. */
    @Test
    fun whatIsMadeIsSaidThoughItCannotBeReadAgain() {
        open(VaultState.NONE)
        make()
        remote.shows("Votre coffre est sur cet appareil")
        assertEquals(2, vault.reads)
        assertEquals(0, failed)
    }

    @Test
    fun whatCannotBeReadIsToldOnce() {
        open()
        assertEquals(1, failed)
        assertEquals(0, vault.prepared)
    }

    /** The whole way of the first device: its vault, then its storage, and how the exchange with it goes. */
    @Test
    fun aVaultThatWasMadeGoesToAStorageThenSaysHowItGoes() {
        openWithAStorage(VaultState.NONE, VaultState.OPEN, VaultState.OPEN)
        make()
        remote.shows("Votre coffre est sur cet appareil")
        remote.focusIsOn("Connecter un stockage")
        remote.ok()
        remote.focusIsOn("Connecter un stockage")
        remote.ok()
        type("coffre.example.org")
        remote.press(Key.DirectionDown)
        type("fictive-code")
        remote.press(Key.DirectionDown)
        remote.ok()
        assertEquals("no word is typed", listOf(listOf("https://coffre.example.org", "fictive-code")), connections)
        assertTrue(words.keys.isClosed)
        assertEquals("what there is now is read", 3, vault.reads)
        remote.shows("coffre.example.org")
        remote.shows("Aucune synchronisation en ce moment.")
        exchange.value = SyncState.UP_TO_DATE
        compose.waitForIdle()
        remote.shows("Tout est synchronisé.")
        remote.back()
        remote.shows("Votre coffre est sur cet appareil")
        assertEquals("one step at a time", 0, left)
        remote.back()
        assertEquals(1, left)
    }

    /** A vault was made, and the remote is on what leads to a storage. */
    private fun made() {
        openWithAStorage(VaultState.NONE, *Array(6) { VaultState.OPEN })
        make()
        remote.focusIsOn("Connecter un stockage")
        assertFalse(words.keys.isClosed)
    }

    /** From what starts it. */
    private fun connect() {
        remote.focusIsOn("Connecter un stockage")
        remote.ok()
        type("coffre.example.org")
        remote.press(Key.DirectionDown)
        type("fictive-code")
        remote.press(Key.DirectionDown)
        remote.ok()
    }

    /** With the remote on what leads to a storage. */
    private fun assertTheWordsAreAskedFor() {
        assertTrue("nothing is left of them", words.keys.isClosed)
        remote.focusIsOn("Connecter un stockage")
        remote.ok()
        remote.shows("vos 24 mots.")
        connect()
        remote.shows("Tapez le mot 1")
        FakeWords.WORDS.forEach(remote::word)
        assertEquals(listOf(listOf("https://coffre.example.org", "fictive-code", FakeWords.WORDS.joinToString(" "))), connections)
    }

    private fun leaveTheAppAndComeBack() {
        remote.controller.pause().stop().restart().start().resume()
        compose.waitForIdle()
    }

    @Test
    fun whatIsWrongIsCorrectedWithoutTypingTheWords() {
        made()
        remote.ok()
        remote.shows("Vos 24 mots ne sont pas redemandés si vous le connectez maintenant.")
        val wrong = listOf(PutOutcome.NotAStorage, PutOutcome.CodeRefused, PutOutcome.NoAnswer, PutOutcome.UnusableOrigin)
        puts += wrong
        connect()
        for (at in wrong.indices) {
            assertEquals(at + 1, connections.size)
            remote.showsNot("Tapez le mot")
            remote.shows("Adresse du stockage")
            remote.showsNot(AGAIN)
            assertFalse(words.keys.isClosed)
            remote.press(Key.DirectionDown, 2)
            remote.ok()
        }
        remote.shows("Cet appareil se synchronise par coffre.example.org")
        assertTrue(words.keys.isClosed)
    }

    @Test
    fun theWordsAreAskedForOnceTheStorageWasLeft() {
        made()
        remote.ok()
        remote.back()
        assertTheWordsAreAskedFor()
    }

    @Test
    fun theWordsAreAskedForOnceTheAddressWasLeft() {
        made()
        remote.ok(2)
        type("coffre")
        remote.back()
        assertTrue(words.keys.isClosed)
        remote.back()
        assertTheWordsAreAskedFor()
    }

    @Test
    fun theWordsAreAskedForOnceSomethingElseWasLookedAt() {
        vault.backups = HouseholdBackups({ FakeBackups(BackupPlace.Own) }) { restores }
        made()
        remote.press(Key.DirectionRight)
        remote.ok()
        assertTrue(words.keys.isClosed)
        remote.back()
        remote.press(Key.DirectionLeft)
        assertTheWordsAreAskedFor()
    }

    @Test
    fun theWordsAreAskedForOnceTheAppWasLeft() {
        made()
        leaveTheAppAndComeBack()
        assertTheWordsAreAskedFor()
    }

    /** What was typed of the code goes with them. */
    @Test
    fun theWordsAreAskedForOnceTheAppWasLeftAtTheAddress() {
        made()
        remote.ok(2)
        type("coffre.example.org")
        leaveTheAppAndComeBack()
        assertTrue(words.keys.isClosed)
        remote.shows(AGAIN)
        remote.press(Key.DirectionDown)
        type("fictive-code")
        remote.press(Key.DirectionDown)
        remote.ok()
        remote.shows("Tapez le mot 1")
        assertEquals(0, connections.size)
    }

    /** What they made is written: nobody is there any more to go on with it. */
    @Test
    fun nothingIsKeptOfWordsThatWereLeftAsTheyWereLookedAt() {
        words.gate = CompletableDeferred()
        openWithAStorage(VaultState.NONE, *Array(6) { VaultState.OPEN })
        make()
        remote.controller.pause().stop()
        words.gate!!.complete(Unit)
        remote.controller.restart().start().resume()
        compose.waitForIdle()
        remote.focusIsOn("Connecter un stockage")
        remote.ok()
        remote.shows("vos 24 mots.")
        connect()
        remote.shows("Tapez le mot 1")
        assertEquals(0, connections.size)
    }

    /** As a PIN that is asked for again closes it. */
    @Test
    fun theWordsAreAskedForOnceTheVaultWasClosed() {
        vault.storage = HouseholdStorage({ storages }, { origin }, exchange, warnings)
        vault.states += listOf(VaultState.NONE) + List(6) { VaultState.OPEN }
        remote.open { if (isOpen) VaultHost(vault, pass = null, onFailed = { failed++ }, onTop = { isOpen = false }) }
        make()
        remote.back()
        assertFalse(isOpen)
        assertTrue(words.keys.isClosed)
        openAgain()
        assertTheWordsAreAskedFor()
    }

    /** Nothing of them is in what the system keeps of the screen. */
    @Test
    fun theWordsAreAskedForOnceTheScreenIsMadeAgain() {
        made()
        remote.controller.recreate()
        remote.open { VaultHost(vault, pass = null, onFailed = { failed++ }, onTop = { left++ }, elapsed) }
        assertTheWordsAreAskedFor()
    }

    @Test
    fun theWordsAreAskedForWhenTheVaultIsAnotherOne() = assertTheWordsAreAskedForAfter(PutOutcome.OtherWords)

    @Test
    fun theWordsAreAskedForWhenTheStorageHasItAlready() = assertTheWordsAreAskedForAfter(PutOutcome.Exists)

    private fun assertTheWordsAreAskedForAfter(outcome: PutOutcome) {
        made()
        puts += outcome
        remote.ok()
        connect()
        assertTrue(words.keys.isClosed)
        remote.shows(AGAIN)
        remote.showsNot("Tapez le mot")
        remote.press(Key.DirectionDown, 2)
        remote.ok()
        remote.shows("Tapez le mot 1")
        assertEquals(1, connections.size)
    }

    /** The storage is found by then: whoever has the remote may not be the one who wrote the words down. */
    @Test
    fun theWordsAreAskedForOnceTheirTimeIsOver() {
        made()
        remote.ok(2)
        type("coffre.example.org")
        remote.press(Key.DirectionDown)
        type("fictive-code")
        remote.press(Key.DirectionDown)
        time += KeptKeys.LONGEST
        remote.ok()
        assertTrue(words.keys.isClosed)
        remote.shows(AGAIN)
        remote.press(Key.DirectionDown, 2)
        remote.ok()
        remote.shows("Tapez le mot 1")
        assertEquals(0, connections.size)
    }

    /** With nobody to touch anything. */
    @Test
    fun theirTimeIsOverByItself() {
        made()
        remote.ok()
        remote.shows("Vos 24 mots ne sont pas redemandés")
        time += KeptKeys.LONGEST - 1.milliseconds
        compose.mainClock.advanceTimeBy(KeptKeys.LOOK_EVERY.inWholeMilliseconds + 100)
        compose.waitForIdle()
        assertFalse(words.keys.isClosed)
        time += 1.milliseconds
        compose.mainClock.advanceTimeBy(KeptKeys.LOOK_EVERY.inWholeMilliseconds + 100)
        compose.waitForIdle()
        assertTrue(words.keys.isClosed)
        remote.shows("vos 24 mots.")
        remote.showsNot(AGAIN)
        remote.back()
        assertTheWordsAreAskedFor()
    }

    /** What is asked for goes on; another try has the words typed. */
    private fun answeredOnceTheirTimeIsOver(outcome: PutOutcome) {
        made()
        puts += outcome
        answer = CompletableDeferred()
        remote.ok()
        connect()
        assertEquals(1, connections.size)
        time += KeptKeys.LONGEST
        compose.mainClock.advanceTimeBy(KeptKeys.LOOK_EVERY.inWholeMilliseconds + 100)
        compose.waitForIdle()
        assertFalse("they are in use", words.keys.isClosed)
        answer!!.complete(Unit)
        compose.waitForIdle()
        assertTrue(words.keys.isClosed)
    }

    @Test
    fun aConnectionThatIsUnderWayAsTheirTimeIsOverGoesToItsEnd() {
        answeredOnceTheirTimeIsOver(PutOutcome.Done)
        remote.shows("Cet appareil se synchronise par coffre.example.org")
    }

    @Test
    fun aConnectionThatIsRefusedOnceTheirTimeIsOverHasTheWordsTyped() {
        answeredOnceTheirTimeIsOver(PutOutcome.CodeRefused)
        remote.shows(AGAIN)
        remote.press(Key.DirectionDown, 2)
        remote.ok()
        remote.shows("Tapez le mot 1")
        assertEquals(1, connections.size)
    }

    /** A profile that may not any more, for one. */
    @Test
    fun theWordsAreAskedForOnceTheConnectionFailed() {
        made()
        isBroken = true
        remote.ok()
        connect()
        assertTrue(words.keys.isClosed)
        remote.press(Key.DirectionDown, 2)
        remote.ok()
        remote.shows("Tapez le mot 1")
        assertEquals(1, connections.size)
    }

    /** The second one: it makes no vault, and has that of the others from then on. */
    @Test
    fun aDeviceWithoutAVaultJoinsTheOneOfTheStorage() {
        openWithAStorage(VaultState.NONE, VaultState.OPEN)
        remote.press(Key.DirectionRight)
        remote.focusIsOn("Rejoindre mon coffre")
        remote.ok(2)
        remote.press(Key.DirectionDown, 2)
        remote.focusIsOn("Code court ou 24 mots")
        remote.ok()
        type("coffre.example.org")
        remote.press(Key.DirectionDown)
        remote.press(Key.DirectionRight)
        remote.focusIsOn("Avec mes 24 mots")
        remote.ok()
        FakeWords.WORDS.forEach(remote::word)
        remote.press(Key.DirectionDown, 2)
        remote.focusIsOn("Rejoindre le coffre")
        remote.ok()
        remote.shows("coffre.example.org")
        remote.back()
        remote.shows("Votre coffre est sur cet appareil")
        assertEquals(0, vault.prepared)
    }

    private fun isAsked() = compose.onAllNodes(hasTestTag(PIN_FIELD_TAG)).fetchSemanticsNodes().isNotEmpty()

    private fun givePin() {
        compose.onNode(hasTestTag(PIN_FIELD_TAG)).performTextReplacement("2468")
        compose.onNode(hasTestTag(PIN_FIELD_TAG)).performImeAction()
        compose.waitForIdle()
        assertFalse(isAsked())
    }

    private fun cancel() {
        compose.runOnIdle { (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertFalse(isAsked())
    }

    @Test
    fun aDeviceWithoutAVaultAsksForThePinOfTheAdultFirst() {
        val passes = mutableListOf<PinPass?>()
        val right = pass()
        vault.right = right
        vault.backups = HouseholdBackups { pass -> restores.also { passes += pass } }
        open(*Array(4) { VaultState.NONE })
        assertTrue(isAsked())
        givePin()
        remote.focusIsOn("Créer un coffre")
        assertEquals("what is read is read with it", right, passes.last())
        assertEquals(0, left)

        leaveTheAppAndComeBack()
        assertTrue("whoever comes back may be somebody else", isAsked())
        cancel()
        assertEquals(1, left)
    }

    @Test
    fun aVaultThatIsThereAsksForNothing() {
        vault.right = pass()
        openWithAStorage(VaultState.OPEN)
        remote.focusIsOn("Connecter un stockage")
        remote.ok()
        assertFalse(isAsked())
        assertEquals(emptyList<PinPass?>(), vault.askedFor)
    }

    /** From there it may join another vault in the place of the one it was put out of. */
    @Test
    fun aDeviceThatLostItsPlaceAsksForThePinOfTheAdultBeforeTheStorage() {
        var given: () -> PinPass? = { null }
        val right = pass()
        vault.right = right
        exchange.value = SyncState.REFUSED
        origin = "https://coffre.example.org"
        vault.storage = HouseholdStorage({ by -> storages.also { given = by } }, { origin }, exchange, warnings)
        open(*Array(4) { VaultState.OPEN })
        remote.focusIsOn("Stockage")
        remote.ok()
        assertTrue(isAsked())
        cancel()
        remote.focusIsOn("Stockage")
        assertEquals(0, left)
        remote.ok()
        givePin()
        remote.shows("Rejoindre mon coffre")
        assertEquals(right, given())
    }

    /** What was typed stays as the PIN is given, for the vault that is there to be joined in the place of the one that is here. */
    @Test
    fun aVaultThatIsOnTheStorageAlreadyAsksForThePinOfTheAdult() {
        var given: () -> PinPass? = { null }
        val right = pass()
        vault.right = right
        vault.storage = HouseholdStorage({ by -> storages.also { given = by } }, { origin }, exchange, warnings)
        open(*Array(6) { VaultState.OPEN })
        remote.focusIsOn("Connecter un stockage")
        remote.ok()
        fun toTheVaultThatIsThere() {
            puts += PutOutcome.Exists
            assertFalse(isAsked())
            connect()
            FakeWords.WORDS.forEach(remote::word)
            assertTrue(isAsked())
        }
        toTheVaultThatIsThere()
        cancel()
        assertTrue(restores.vaults.single().isClosed)
        assertNull(given())
        remote.focusIsOn("Connecter un stockage")
        remote.ok()

        toTheVaultThatIsThere()
        givePin()
        remote.shows("Ce coffre est déjà sur le stockage")
        assertEquals(right, given())
        assertFalse(restores.vaults.last().isClosed)
        assertEquals(2, restores.vaults.size)
    }

    /** The one that comes brings its own adults, whose PIN whoever has it may know. */
    @Test
    fun aDeviceIsAddedWithThePinOfTheAdult() {
        val passes = mutableListOf<PinPass?>()
        val household = FakeHouseholdDevices()
        val right = pass()
        vault.right = right
        vault.devices = { pass -> household.also { passes += pass } }
        origin = "https://coffre.example.org"
        openWithAStorage(*Array(6) { VaultState.OPEN })
        remote.focusIsOn("Ajouter un appareil")
        remote.ok()
        assertTrue(isAsked())
        cancel()
        remote.focusIsOn("Ajouter un appareil")
        assertEquals(0, left)

        // From the list of the devices too.
        remote.press(Key.DirectionRight, 2)
        remote.focusIsOn("Appareils")
        remote.ok()
        remote.focusIsOn("Ajouter un appareil")
        remote.ok()
        assertTrue(isAsked())
        cancel()
        remote.focusIsOn("Ajouter un appareil")
        assertEquals(listOf<PinPass?>(null), passes)
        remote.ok()
        givePin()
        remote.shows("Comment l’autre appareil rejoint-il le coffre ?")
        assertEquals(listOf(null, right), passes)

        remote.back()
        remote.focusIsOn("Ajouter un appareil")
        remote.ok()
        assertFalse("it was given", isAsked())
        remote.shows("Comment l’autre appareil rejoint-il le coffre ?")
        leaveTheAppAndComeBack()
        remote.focusIsOn("Ajouter un appareil")
        remote.ok()
        assertTrue("whoever comes back may be somebody else", isAsked())
    }

    /** The same question is there after the PIN: that it was right is said, until it is answered or the app is left, after which the PIN is asked for again. */
    @Test
    fun aRightPinIsSaidBeforeADeviceComesBack() {
        val household = FakeHouseholdDevices()
        val issue = KeyringIssue(KeyringIssue.Kind.RETURNED, setOf("b2"))
        household.shown.value = household.shown.value.copy(issue = issue)
        val right = pass()
        vault.right = right
        val devices: HouseholdDevices = household
        vault.devices = { pass -> devices.givenBy { listOfNotNull(pass) } }
        openWithAStorage(*Array(9) { VaultState.OPEN })
        repeat(2) { if (!isOn("Appareils")) remote.press(Key.DirectionRight) }
        remote.focusIsOn("Appareils")
        remote.ok()
        fun yes() {
            if (!isOn("Oui, le laisser revenir")) remote.press(Key.DirectionRight)
            remote.focusIsOn("Oui, le laisser revenir")
            remote.ok()
        }
        fun no() {
            if (!isOn("Non")) remote.press(Key.DirectionLeft)
            remote.focusIsOn("Non")
        }
        yes()
        remote.showsNot("Code PIN accepté.")
        cancel()
        remote.showsNot("Code PIN accepté.")
        yes()
        givePin()
        remote.shows("Code PIN accepté.")
        leaveTheAppAndComeBack()
        remote.showsNot("Code PIN accepté.")

        yes()
        givePin()
        remote.shows("Code PIN accepté.")
        yes()
        remote.showsNot("Code PIN accepté.")
        assertEquals(listOf(issue), household.allowed)

        leaveTheAppAndComeBack()
        yes()
        givePin()
        remote.shows("Code PIN accepté.")
        no()
        remote.ok()
        remote.focusIsOn("Reprendre le coffre")
        remote.showsNot("Code PIN accepté.")
    }

    /** It is another device in the vault. To refuse it, or to take the vault back with the words, asks for nothing. */
    @Test
    fun aDeviceComesBackWithThePinOfTheAdult() {
        val household = FakeHouseholdDevices()
        val issue = KeyringIssue(KeyringIssue.Kind.RETURNED, setOf("b2"))
        household.shown.value = household.shown.value.copy(issue = issue)
        val right = pass()
        vault.right = right
        val devices: HouseholdDevices = household
        vault.devices = { pass -> devices.givenBy { listOfNotNull(pass) } }
        openWithAStorage(*Array(6) { VaultState.OPEN })
        repeat(2) { if (!isOn("Appareils")) remote.press(Key.DirectionRight) }
        remote.focusIsOn("Appareils")
        remote.ok()
        remote.focusIsOn("Non")
        remote.press(Key.DirectionRight)
        remote.focusIsOn("Oui, le laisser revenir")
        remote.ok()
        assertTrue(isAsked())
        cancel()
        remote.focusIsOn("Oui, le laisser revenir")
        assertEquals(emptyList<KeyringIssue>(), household.allowed)
        assertEquals(0, left)

        remote.ok()
        givePin()
        remote.shows("Retiré du coffre, puis revenu : Téléphone.")
        remote.showsNot("Comment l’autre appareil rejoint-il le coffre ?")
        assertEquals("it is said yes to again", emptyList<KeyringIssue>(), household.allowed)
        if (!isOn("Oui, le laisser revenir")) remote.press(Key.DirectionRight)
        remote.focusIsOn("Oui, le laisser revenir")
        remote.ok()
        assertFalse("it was given", isAsked())
        assertEquals(listOf(issue), household.allowed)
        assertEquals(listOf(listOf(right)), household.givenBy)

        leaveTheAppAndComeBack()
        if (!isOn("Non")) remote.press(Key.DirectionLeft)
        remote.focusIsOn("Non")
        remote.ok()
        remote.focusIsOn("Reprendre le coffre")
        remote.ok()
        remote.shows("Tapez le mot 1")
        assertFalse(isAsked())
    }

    /** The keys of the device are gone: the way back is there too. */
    @Test
    fun aVaultThatCannotBeReadIsTakenBackFromTheStorage() {
        openWithAStorage(VaultState.UNREADABLE)
        remote.focusIsOn("Rejoindre mon coffre")
        remote.ok(2)
        remote.shows("visez ce code")
    }

    /** The whole way, on a device that has no vault: the backup, its words, its devices, then the vault that is there from then on. */
    @Test
    fun aDeviceWithoutAVaultTakesOneBackFromABackup() {
        val passes = mutableListOf<PinPass?>()
        val backups = FakeRestores()
        vault.backups = HouseholdBackups { pass -> backups.also { passes += pass } }
        open(VaultState.NONE, VaultState.OPEN)
        remote.press(Key.DirectionRight)
        remote.focusIsOn("Reprendre une sauvegarde")
        remote.ok()
        remote.focusIsOn("qorvel-3f0c7a52.qorvel")
        remote.ok()
        FakeWords.WORDS.forEach(remote::word)
        remote.press(Key.DirectionDown, 2)
        remote.focusIsOn("Restaurer le coffre")
        remote.ok()
        remote.shows("Votre coffre est sur cet appareil")
        assertEquals(setOf("a1", "b2"), backups.vaults.single().without)
        assertEquals("what there is now is read", 2, vault.reads)
        assertEquals("one for all the screen", listOf<PinPass?>(null), passes)
        assertEquals(0, vault.prepared)
    }

    @Test
    fun whatIsWrongWithTheStorageIsSaidAsItComesAndGoes() {
        openWithAStorage(VaultState.OPEN)
        remote.showsNot(MISSING)
        warnings.value = setOf(JournalWarning.MISSING_ENTRY)
        compose.waitForIdle()
        remote.shows(MISSING)
        warnings.value = setOf(JournalWarning.STORAGE_FULL)
        compose.waitForIdle()
        remote.shows("plus de place pour ce coffre")
        remote.showsNot(MISSING)
        warnings.value = emptySet()
        compose.waitForIdle()
        remote.showsNot("plus de place pour ce coffre")
        remote.focusIsOn("Connecter un stockage")
    }

    /** A key that was taken away: nothing is kept any more, and whoever passes here is told, then led to another folder. */
    @Test
    fun backupsThatStoppedAreSaidAndTheirFolderIsChanged() {
        val kept = FakeBackups(BackupPlace.Gone)
        vault.backups = HouseholdBackups({ kept }) { restores }
        openWithAStorage(VaultState.OPEN)
        remote.showsNot("n’a pas pu être écrite")
        kept.automatic.value = AutomaticBackupState(FakeBackups.WRITTEN_AT, AutomaticBackupState.Failure.FOLDER)
        compose.waitForIdle()
        remote.shows("La dernière sauvegarde automatique n’a pas pu être écrite.")
        remote.focusIsOn("Connecter un stockage")
        remote.press(Key.DirectionRight)
        remote.focusIsOn("Sauvegarde")
        remote.ok()
        remote.shows("Dernière sauvegarde automatique : 14 juil. 2026")
        remote.shows("Le dossier que vous aviez choisi ne répond plus. Choisissez-en un autre.")
        remote.showsNot("plein, absent ou fermé")
        remote.press(Key.DirectionDown)
        remote.focusIsOn("Choisir un dossier")
        remote.press(Key.DirectionRight)
        remote.focusIsOn("Utiliser le dossier de l’app")
        remote.ok()
        remote.shows("Dossier : celui de l’app")
        kept.automatic.value = AutomaticBackupState(FakeBackups.WRITTEN_AT)
        remote.back()
        remote.showsNot("n’a pas pu être écrite")
        remote.focusIsOn("Sauvegarde")
        assertEquals("one step at a time", 0, left)
        remote.back()
        assertEquals(1, left)
    }

    /** Each Back goes one step back, the remote on what led there. */
    @Test
    fun theDevicesAreBehindTheVaultAndGiveItBack() {
        val passes = mutableListOf<PinPass?>()
        val household = FakeHouseholdDevices()
        vault.devices = { pass -> household.also { passes += pass } }
        vault.backups = HouseholdBackups({ FakeBackups(BackupPlace.Own) }) { restores }
        openWithAStorage(VaultState.OPEN)
        remote.focusIsOn("Connecter un stockage")
        remote.press(Key.DirectionRight, 2)
        remote.focusIsOn("Appareils")
        remote.ok()
        remote.shows("Les appareils de ce coffre")
        remote.focusIsOn("Ajouter un appareil")
        remote.ok()
        remote.shows("Comment l’autre appareil rejoint-il le coffre ?")
        remote.back()
        remote.focusIsOn("Ajouter un appareil")
        remote.back()
        remote.focusIsOn("Appareils")
        remote.press(Key.DirectionLeft, 2)
        remote.ok()
        remote.back()
        remote.focusIsOn("Connecter un stockage")
        assertEquals("one for all the screen", listOf<PinPass?>(null), passes)
        assertEquals(0, left)
        remote.back()
        assertEquals(1, left)
    }

    /** Whoever has none is told on which device to make one. */
    @Test
    fun theDeviceToStartWithIsSaidBeforeAVaultIsMade() {
        openWithAStorage(VaultState.NONE)
        remote.shows("Commencez par l’appareil qui a vos sources")
        remote.focusIsOn("Créer un coffre")
    }

    @Test
    fun nothingIsSaidOfAStorageWhereNothingLeadsToOne() {
        open(VaultState.NONE, VaultState.OPEN)
        remote.showsNot("code de création")
        make()
        remote.showsNot(NEXT)
    }

    @Test
    fun theNextStepIsSaidAsLongAsTheVaultIsOnNoStorage() {
        openWithAStorage(VaultState.OPEN, VaultState.OPEN)
        remote.shows(NEXT)
        remote.shows("C’est facultatif, le coffre marche sans.")
        remote.focusIsOn("Connecter un stockage")
        remote.ok(2)
        remote.shows("L’adresse et le code de création viennent de la personne qui a installé le stockage.")
        type("coffre.example.org")
        remote.press(Key.DirectionDown)
        type("fictive-code")
        remote.press(Key.DirectionDown)
        remote.ok()
        FakeWords.WORDS.forEach(remote::word)
        remote.shows("Cet appareil se synchronise par coffre.example.org")
        remote.focusIsOn("Fermer")
        remote.ok()
        remote.focusIsOn("Stockage")
        remote.showsNot(NEXT)
    }

    /** Once the vault is on a storage, another device is what comes next: its address is there to be copied. */
    @Test
    fun aLinkedDeviceLeadsToAnotherOneFirst() {
        vault.devices = { FakeHouseholdDevices() }
        origin = "https://coffre.example.org"
        openWithAStorage(VaultState.OPEN)
        remote.showsNot(NEXT)
        remote.shows("Adresse du stockage, à recopier sur l’autre appareil : coffre.example.org")
        remote.focusIsOn("Ajouter un appareil")
        remote.ok()
        remote.shows("Comment l’autre appareil rejoint-il le coffre ?")
        remote.back()
        remote.back()
        for (state in listOf(SyncState.REFUSED, SyncState.KEYRING_BEHIND)) {
            exchange.value = state
            compose.waitForIdle()
            remote.showsNot("Ajouter un appareil")
        }
        assertEquals(0, left)
    }

    private fun exchangeIs(state: SyncState) {
        exchange.value = state
        compose.waitForIdle()
    }

    private fun openLinked() {
        exchange.value = SyncState.UP_TO_DATE
        vault.devices = { FakeHouseholdDevices() }
        origin = "https://coffre.example.org"
        openWithAStorage(VaultState.OPEN)
        remote.focusIsOn("Ajouter un appareil")
    }

    /** The storage may turn the device out at any time, with the remote on what goes then. */
    @Test
    fun theRemoteIsNotLostWithTheWayToAddADevice() {
        openLinked()
        for (state in listOf(SyncState.REFUSED, SyncState.KEYRING_BEHIND)) {
            exchangeIs(state)
            remote.focusIsOn("Stockage")
            exchangeIs(SyncState.UP_TO_DATE)
            remote.focusIsOn("Stockage")
            remote.press(Key.DirectionLeft)
            remote.focusIsOn("Ajouter un appareil")
        }
    }

    private fun isOn(name: String) = compose.onAllNodes(isFocused() and hasText(name)).fetchSemanticsNodes().isNotEmpty()

    /** Whoever is on another one stays there, the last one included. */
    @Test
    fun theRemoteStaysWhereItIsAsTheWayToAddADeviceComesAndGoes() {
        openLinked()
        for (name in listOf("Stockage", "Appareils", "Comment relier mes appareils")) {
            // The row may take two lines.
            repeat(2) { if (!isOn(name)) remote.press(Key.DirectionRight) }
            if (!isOn(name)) remote.press(Key.DirectionDown)
            remote.focusIsOn(name)
            exchangeIs(SyncState.REFUSED)
            remote.focusIsOn(name)
            exchangeIs(SyncState.UP_TO_DATE)
            remote.focusIsOn(name)
        }
    }

    /** Read on the way from the vault to its storage, it costs nobody the 24 words. */
    @Test
    fun howToLinkTheDevicesIsReadWithoutForgettingTheWords() {
        made()
        remote.press(Key.DirectionRight)
        remote.focusIsOn("Comment relier mes appareils")
        remote.ok()
        remote.shows("D’abord, une seule fois")
        remote.back()
        remote.focusIsOn("Comment relier mes appareils")
        assertFalse(words.keys.isClosed)
        remote.press(Key.DirectionLeft)
        remote.ok()
        remote.shows("Vos 24 mots ne sont pas redemandés")
    }

    @Test
    fun howToLinkTheDevicesIsReadBeforeThereIsAVault() {
        openWithAStorage(VaultState.NONE)
        remote.press(Key.DirectionRight, 2)
        remote.focusIsOn("Comment relier mes appareils")
        remote.ok()
        remote.shows("ouvrez «\u00a0Coffre\u00a0» et choisissez «\u00a0Créer un coffre\u00a0»")
        remote.back()
        remote.focusIsOn("Créer un coffre")
        assertEquals(0, left)
    }

    @Test
    fun aDeviceIsAddedFromTheStorage() {
        val passes = mutableListOf<PinPass?>()
        val household = FakeHouseholdDevices()
        vault.devices = { pass -> household.also { passes += pass } }
        origin = "https://coffre.example.org"
        openWithAStorage(VaultState.OPEN)
        remote.press(Key.DirectionRight)
        remote.focusIsOn("Stockage")
        remote.ok()
        remote.focusIsOn("Ajouter un appareil")
        remote.press(Key.DirectionRight)
        remote.focusIsOn("Fermer")
        remote.ok()
        remote.focusIsOn("Stockage")
        remote.ok(2)
        remote.shows("Comment l’autre appareil rejoint-il le coffre ?")
        remote.focusIsOn("Avec un code court")
        remote.back()
        remote.shows("Les appareils de ce coffre")
        remote.focusIsOn("Ajouter un appareil")
        remote.back()
        remote.shows("Cet appareil se synchronise par")
        remote.focusIsOn("Ajouter un appareil")
        remote.back()
        remote.focusIsOn("Stockage")
        remote.press(Key.DirectionRight)
        remote.ok()
        remote.shows("Les appareils de ce coffre")
        assertEquals("one for all the screen", listOf<PinPass?>(null), passes)
        assertEquals(0, left)
    }

    /** What stopped the exchange is settled first. */
    @Test
    fun nothingIsAddedFromTheStorageBeforeTheDevicesAreSettled() {
        val household = FakeHouseholdDevices()
        household.shown.value = household.shown.value.copy(issue = KeyringIssue(KeyringIssue.Kind.LEFT_OUT, setOf("b2")))
        vault.devices = { household }
        origin = "https://coffre.example.org"
        openWithAStorage(VaultState.OPEN)
        remote.press(Key.DirectionRight)
        remote.ok(2)
        remote.shows("Les appareils de ce coffre")
        remote.focusIsOn("Reprendre le coffre")
        household.shown.value = household.shown.value.copy(issue = null)
        compose.waitForIdle()
        remote.shows("Les appareils de ce coffre")
        remote.focusIsOn("Ajouter un appareil")
    }

    /** The devices led to the storage: going on to them takes that way back, and not one more. */
    @Test
    fun aDeviceIsAddedOnceTheDevicesLedToAStorage() {
        val household = FakeHouseholdDevices(FakeHouseholdDevices.TV).apply { shown.value = shown.value.copy(origin = null) }
        vault.devices = { household }
        openWithAStorage(VaultState.OPEN, VaultState.OPEN)
        remote.press(Key.DirectionRight)
        remote.ok(3)
        remote.focusIsOn("Connecter un stockage")
        remote.ok()
        type("coffre.example.org")
        remote.press(Key.DirectionDown)
        type("fictive-code")
        remote.press(Key.DirectionDown)
        remote.ok()
        FakeWords.WORDS.forEach(remote::word)
        household.shown.value = household.shown.value.copy(origin = "https://coffre.example.org")
        remote.focusIsOn("Ajouter un appareil")
        remote.ok()
        remote.focusIsOn("Avec un code court")
        remote.back()
        remote.focusIsOn("Ajouter un appareil")
        remote.back()
        remote.focusIsOn("Appareils")
        assertEquals(0, left)
    }

    /** What is missing is said, and leads there: once there is one, the devices are where they were left. */
    @Test
    fun withoutAStorageTheDevicesSaySoAndLeadToOne() {
        val household = FakeHouseholdDevices(FakeHouseholdDevices.TV).apply { shown.value = shown.value.copy(origin = null) }
        vault.devices = { household }
        openWithAStorage(VaultState.OPEN, VaultState.OPEN)
        remote.press(Key.DirectionRight)
        remote.ok()
        remote.shows("Salon · Android TV · Cet appareil")
        remote.shows("Cet appareil est le seul du coffre.")
        remote.focusIsOn("Ajouter un appareil")
        remote.ok()
        remote.shows("Un autre appareil rejoint le coffre par un stockage. Connectez-en un d’abord.")
        remote.focusIsOn("Connecter un stockage")
        remote.ok()
        remote.shows("Stockage")
        remote.focusIsOn("Connecter un stockage")
        remote.back()
        remote.focusIsOn("Ajouter un appareil")
        remote.back()
        remote.focusIsOn("Appareils")
        assertEquals(0, left)
    }

    @Test
    fun whoeverGaveAPinChoosesAFolderToo() {
        val passes = mutableListOf<PinPass?>()
        val kept = FakeBackups(BackupPlace.Gone)
        vault.backups = HouseholdBackups({ pass -> kept.also { passes += pass } }) { restores }
        vault.states += VaultState.OPEN
        val pass = pass()
        remote.open { VaultHost(vault, pass, onFailed = { failed++ }, onTop = { left++ }) }
        remote.focusIsOn("Sauvegarde")
        remote.ok()
        remote.shows("Choisir un dossier")
        assertEquals(listOf<PinPass?>(pass), passes)
    }

    private var isOpen by mutableStateOf(true)

    /** Whoever gave a PIN is at the devices of [household]: the vault is closed as the app is left, as where it is opened from. */
    private fun atTheDevicesWithAPin(household: FakeHouseholdDevices) {
        vault.devices = { household }
        vault.states += List(5) { VaultState.OPEN }
        val pass = pass()
        remote.open {
            LifecycleEventEffect(Lifecycle.Event.ON_STOP) { isOpen = false }
            if (isOpen) VaultHost(vault, pass, onFailed = { failed++ }, onTop = { isOpen = false })
        }
        remote.focusIsOn("Appareils")
        remote.ok()
    }

    /** What [happens] while the app is left comes after the vault was closed. */
    private fun leaveTheApp(happens: () -> Unit = {}) {
        remote.controller.pause().stop()
        happens()
        remote.controller.restart().start().resume()
        compose.waitForIdle()
        assertFalse("the PIN is asked for again", isOpen)
    }

    private fun openAgain() {
        isOpen = true
        compose.waitForIdle()
    }

    private fun sayYesTo(household: FakeHouseholdDevices, outcome: LetInOutcome) {
        remote.focusIsOn("Ajouter un appareil")
        remote.ok(2)
        household.coming.complete(InvitationReading.Met(household.Guest(outcomes = arrayOf(outcome))))
        compose.waitForIdle()
        household.gate = CompletableDeferred()
        remote.press(Key.DirectionRight)
        remote.focusIsOn("Oui, c’est le même")
        remote.ok()
    }

    @Test
    fun whatCameOfAYesIsToldOnceThePinIsGivenAgain() {
        val household = FakeHouseholdDevices()
        atTheDevicesWithAPin(household)
        sayYesTo(household, LetInOutcome.ADMITTED)
        leaveTheApp { household.gate!!.complete(Unit) }
        openAgain()
        remote.shows("« Chambre » a sa place dans le coffre.")
        remote.back()
        remote.focusIsOn("Appareils")
        remote.ok()
        remote.focusIsOn("Ajouter un appareil")
        remote.showsNot("a sa place dans le coffre")
    }

    /** The answer comes once the vault is open again. */
    @Test
    fun aYesThatWasNotAnsweredIsToldOnceThePinIsGivenAgain() {
        val household = FakeHouseholdDevices()
        atTheDevicesWithAPin(household)
        sayYesTo(household, LetInOutcome.UNANSWERED)
        leaveTheApp()
        openAgain()
        remote.focusIsOn("Appareils")
        household.gate!!.complete(Unit)
        compose.waitForIdle()
        remote.shows("L’ajout de « Chambre » n’a pas abouti.")
        remote.showsNot("Oui, c’est le même")
        remote.focusIsOn("Ajouter un appareil")
    }

    @Test
    fun whatTheWordsDidIsToldOnceThePinIsGivenAgain() = signedAsTheAppIsLeft(TakeBackOutcome.Taken, "Vous avez repris le coffre.")

    @Test
    fun wordsThatWereNotAnsweredAreToldOnceThePinIsGivenAgain() = signedAsTheAppIsLeft(null, "Le stockage n’a pas répondu. Le coffre est peut-être déjà repris")

    private fun signedAsTheAppIsLeft(outcome: TakeBackOutcome?, text: String) {
        val household = FakeHouseholdDevices()
        household.outcome = outcome
        household.signing = CompletableDeferred()
        household.shown.value = household.shown.value.copy(issue = KeyringIssue(KeyringIssue.Kind.LEFT_OUT, setOf("b2")))
        atTheDevicesWithAPin(household)
        remote.focusIsOn("Reprendre le coffre")
        remote.ok()
        FakeWords.WORDS.forEach(remote::word)
        remote.press(Key.DirectionDown, 2)
        remote.focusIsOn("Reprendre le coffre")
        remote.ok()
        assertEquals(1, household.takenBack.size)
        leaveTheApp { household.signing!!.complete(Unit) }
        openAgain()
        remote.shows(text)
    }

    @Test
    fun wordsThatWereForgottenAreToldOnceThePinIsGivenAgain() {
        val household = FakeHouseholdDevices()
        household.gate = CompletableDeferred()
        household.shown.value = household.shown.value.copy(issue = KeyringIssue(KeyringIssue.Kind.LEFT_OUT, setOf("b2")))
        atTheDevicesWithAPin(household)
        remote.ok()
        FakeWords.WORDS.forEach(remote::word)
        leaveTheApp { household.gate!!.complete(Unit) }
        openAgain()
        remote.shows("Les mots tapés ont été oubliés quand vous avez quitté l’app.")
        assertEquals(0, household.takenBack.size)
    }

    @Test
    fun nothingLeadsToAStorageWhereThereIsNone() {
        open(VaultState.OPEN)
        remote.showsNot("Stockage")
        remote.showsNot("Sauvegarde")
        remote.showsNot("Appareils")
    }

    /** As a PIN gives it: nothing else does. */
    private fun pass(): PinPass {
        val driver = DriverFactory(ApplicationProvider.getApplicationContext(), "pins.db").createDriver()
        try {
            val database = createDatabase(driver)
            val profile = ProfileStore(database, Clock.System).run { ensureDefault(); all().single().id }
            val pins = ProfilePins(database, Clock.System, { 1.hours }, Dispatchers.Unconfined) { digits, salt, _ -> digits + salt }
            return runBlocking { checkNotNull(pins.create(profile, checkNotNull(Pin.of("2468")))) }
        } finally {
            driver.close()
        }
    }

    private companion object {
        const val NEXT = "Étape suivante, pour relier vos autres appareils : connecter un stockage."
        const val AGAIN = "Par sécurité, vos 24 mots sont finalement nécessaires."
        const val MISSING = "n’est pas arrivé ici"
    }
}
