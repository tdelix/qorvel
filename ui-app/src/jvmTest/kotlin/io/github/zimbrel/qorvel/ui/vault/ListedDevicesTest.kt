package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.backup.DevicesFrom
import io.github.zimbrel.qorvel.core.backup.VaultDevice
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.core.sync.DevicesAtStake
import io.github.zimbrel.qorvel.core.sync.KeyringIssue
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.core.sync.TakeBackOutcome
import io.github.zimbrel.qorvel.core.sync.TakeBackReading
import io.github.zimbrel.qorvel.core.vault.DevicesShown
import io.github.zimbrel.qorvel.core.vault.InvitationReading
import io.github.zimbrel.qorvel.core.vault.LetInOutcome
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.core.vault.TakenOut
import io.github.zimbrel.qorvel.core.vault.WordsFault
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.ask_cancel
import io.github.zimbrel.qorvel.resources.pin_ok
import io.github.zimbrel.qorvel.resources.vault_issue_returned_pin_right
import io.github.zimbrel.qorvel.resources.vault_add_ask
import io.github.zimbrel.qorvel.resources.vault_add_by_code
import io.github.zimbrel.qorvel.resources.vault_add_done
import io.github.zimbrel.qorvel.resources.vault_add_no_storage
import io.github.zimbrel.qorvel.resources.vault_add_same
import io.github.zimbrel.qorvel.resources.vault_add_start
import io.github.zimbrel.qorvel.resources.vault_backup_former_keep
import io.github.zimbrel.qorvel.resources.vault_code_no
import io.github.zimbrel.qorvel.resources.vault_code_yes
import io.github.zimbrel.qorvel.resources.vault_device_same_name
import io.github.zimbrel.qorvel.resources.vault_devices_added_by
import io.github.zimbrel.qorvel.resources.vault_devices_added_by_words
import io.github.zimbrel.qorvel.resources.vault_devices_alone
import io.github.zimbrel.qorvel.resources.vault_devices_clock
import io.github.zimbrel.qorvel.resources.vault_devices_keep
import io.github.zimbrel.qorvel.resources.vault_devices_leaving
import io.github.zimbrel.qorvel.resources.vault_devices_let_in
import io.github.zimbrel.qorvel.resources.vault_devices_no_storage
import io.github.zimbrel.qorvel.resources.vault_devices_not_this
import io.github.zimbrel.qorvel.resources.vault_devices_out
import io.github.zimbrel.qorvel.resources.vault_devices_remove
import io.github.zimbrel.qorvel.resources.vault_devices_remove_ask
import io.github.zimbrel.qorvel.resources.vault_devices_remove_lost
import io.github.zimbrel.qorvel.resources.vault_devices_remove_set
import io.github.zimbrel.qorvel.resources.vault_devices_remove_what
import io.github.zimbrel.qorvel.resources.vault_devices_removed
import io.github.zimbrel.qorvel.resources.vault_devices_this
import io.github.zimbrel.qorvel.resources.vault_devices_title
import io.github.zimbrel.qorvel.resources.vault_host_ask
import io.github.zimbrel.qorvel.resources.vault_issue_earlier
import io.github.zimbrel.qorvel.resources.vault_issue_left_out
import io.github.zimbrel.qorvel.resources.vault_issue_left_out_words
import io.github.zimbrel.qorvel.resources.vault_issue_returned
import io.github.zimbrel.qorvel.resources.vault_issue_returned_pin_needed
import io.github.zimbrel.qorvel.resources.vault_issue_returned_yes
import io.github.zimbrel.qorvel.resources.vault_issue_unreadable
import io.github.zimbrel.qorvel.resources.vault_issue_words_needed
import io.github.zimbrel.qorvel.resources.vault_open
import io.github.zimbrel.qorvel.resources.vault_restore_removed
import io.github.zimbrel.qorvel.resources.vault_storage_code
import io.github.zimbrel.qorvel.resources.vault_storage_connect
import io.github.zimbrel.qorvel.resources.vault_storage_join
import io.github.zimbrel.qorvel.resources.vault_storage_other_words
import io.github.zimbrel.qorvel.resources.vault_storage_refused
import io.github.zimbrel.qorvel.resources.vault_take_back_about
import io.github.zimbrel.qorvel.resources.vault_take_back_done
import io.github.zimbrel.qorvel.resources.vault_unreadable_start
import io.github.zimbrel.qorvel.resources.vault_words_forgotten
import io.github.zimbrel.qorvel.resources.vault_words_not_pasted
import io.github.zimbrel.qorvel.resources.vault_words_paste
import io.github.zimbrel.qorvel.resources.vault_words_try
import io.github.zimbrel.qorvel.tv.profiles.AskedPin
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import io.github.zimbrel.qorvel.tv.vault.FakeHouseholdDevices
import io.github.zimbrel.qorvel.tv.vault.StorageFlow
import io.github.zimbrel.qorvel.tv.vault.StorageGoal
import io.github.zimbrel.qorvel.tv.vault.Untold
import io.github.zimbrel.qorvel.ui.BackSteps
import io.github.zimbrel.qorvel.ui.LocalBackSteps
import io.github.zimbrel.qorvel.ui.LocalSecretClipboard
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.TestAppData
import io.github.zimbrel.qorvel.ui.UiAppTheme
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TestRule

/** The devices of the vault on a phone or a PC, looked at, taken out and taken back with a finger. Its words open nothing. */
@OptIn(ExperimentalComposeUiApi::class)
class ListedDevicesTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val devices = FakeHouseholdDevices()
    private val storages = FakeStorages()
    private val clipboard = FakeClipboard()
    private val loop = SceneLoop()
    private val steps = BackSteps()
    private val untold = Untold()
    private val scope = CoroutineScope(loop)
    private var exchange by mutableStateOf(SyncState.UP_TO_DATE)
    private val flow = StorageFlow(scope, storages) {}
    private val making = NewVaultFlow(scope, { null }) {}
    private val adding = DeviceAdding(scope, devices, untold)
    private val listed = ListedDevices(scope, devices, untold)

    /** That of an adult, once there is one. */
    private var pass: PinPass? = null
    private val given = mutableListOf<PinPass>()
    private val backIn = DevicesBackIn(scope, listed, untold) {
        pass?.takeIf { it !in given }?.let { AskedPin(ViewerProfile(it.profileId, "Granny", null, hasPin = true), PinSource({ _ -> PinAttempt.Right(it) }, { Duration.ZERO })) }
    }
    private var held by mutableStateOf(HeldVault(VaultState.OPEN, "https://coffre.example.org"))
    private val scene by lazy {
        ImageComposeScene(400, 1800, density = Density(1f), coroutineContext = loop) {
            UiAppTheme {
                CompositionLocalProvider(LocalBackSteps provides steps, LocalSecretClipboard provides clipboard) {
                    VaultPane(held, exchange, flow, making, onClose = {}, adding = adding, listed = listed, onReturn = backIn::letIn)
                    DevicesBackInPin(backIn) { given += it }
                }
            }
        }
    }
    private val hands = Hands(loop) { scene }

    @AfterTest
    fun stop() = scene.close()

    private fun Hands.open() {
        until(Res.string.vault_devices_title)
        touch(Res.string.vault_devices_title)
        frames()
    }

    private fun change(change: DevicesShown.() -> DevicesShown) {
        devices.shown.value = devices.shown.value.change()
    }

    private fun Hands.lineOf(name: String) = nodes().map { it.says() }.first { it.startsWith("$name · ") }

    /** Whether that line leads somewhere. */
    private fun Hands.leads(name: String) = nodes().first { it.says().startsWith("$name · ") }.config.contains(SemanticsActions.OnClick)

    private fun Hands.look(name: String) = touch(lineOf(name))

    private fun back() {
        assertTrue(steps.back())
        hands.frames()
    }

    @Test
    fun eachDeviceSaysWhoLetItInAndWhetherItIsThere() = hands.run {
        change { copy(members = listOf(FakeHouseholdDevices.PHONE.copy(id = "e5", name = "Former", isActive = false)) + members, isClockAhead = true) }
        open()
        val lines = nodes().map { it.says() }.filter { " · " in it }
        assertEquals(listOf("Salon", "Téléphone", "Cuisine", "Former"), lines.map { it.substringBefore(" · ") }, "this one first, those that are out last")
        assertTrue(said(Res.string.vault_devices_this) in lines[0] && said(Res.string.vault_devices_added_by_words) in lines[0] && said(Res.string.vault_devices_clock) in lines[0])
        assertTrue(said(Res.string.vault_devices_added_by, "Salon") in lines[1])
        assertTrue(said(Res.string.vault_devices_added_by, "Téléphone") in lines[2])
        assertTrue(said(Res.string.vault_devices_out) in lines[3])
        assertFalse(leads("Former"))
        back()
        until(Res.string.vault_open)
    }

    /** It is definitive: neither the line nor a touch too many is enough. */
    @Test
    fun aDeviceIsTakenOutOnceThatIsConfirmed() = hands.run {
        open()
        for (leave in listOf({ touch(Res.string.vault_devices_keep) }, { back() })) {
            look("Téléphone")
            until(Res.string.vault_devices_remove_ask, "Téléphone")
            assertTrue(shows(Res.string.vault_devices_remove_what) && shows(Res.string.vault_devices_remove_set) && shows(Res.string.vault_devices_remove_lost))
            assertFalse(shows(Res.string.vault_device_same_name))
            leave()
            until(Res.string.vault_add_start)
            assertEquals(emptyList(), devices.removals.toList())
        }
        look("Téléphone")
        touch(Res.string.vault_devices_remove)
        assertEquals(listOf("b2"), devices.removals.toList())
        until(Res.string.vault_devices_leaving)
        assertFalse(leads("Téléphone"))
        assertFalse(shows(Res.string.vault_devices_removed, "Téléphone"), "the storage took nothing yet")
        devices.settle()
        until(Res.string.vault_devices_removed, "Téléphone")
    }

    /** Whoever had it may have let another one in with it. */
    @Test
    fun thoseThatTheRemovedOneHadLetInAreAskedAbout() = hands.run {
        open()
        look("Téléphone")
        touch(Res.string.vault_devices_remove)
        until(Res.string.vault_devices_let_in, "Téléphone")
        touch(nodes().map { it.says() }.first { it.startsWith("Cuisine · ") })
        until(Res.string.vault_devices_remove_ask, "Cuisine")
        touch(Res.string.vault_devices_keep)
        until(Res.string.vault_devices_let_in, "Téléphone")
        touch(Res.string.vault_backup_former_keep)
        assertFalse(shows(Res.string.vault_devices_let_in, "Téléphone"))
        assertEquals(listOf("b2"), devices.removals.toList())
    }

    @Test
    fun theHostAskedToLeaveStaysOrLeavesAsTheUserSays() = hands.run {
        change { copy(hosts = listOf(FakeHouseholdDevices.PHONE)) }
        open()
        until(Res.string.vault_host_ask, "Téléphone")
        touch(Res.string.vault_devices_keep)
        assertFalse(shows(Res.string.vault_host_ask, "Téléphone"))
        assertEquals(emptyList(), devices.removals.toList())
        change { copy(hosts = listOf(FakeHouseholdDevices.PHONE)) }
        until(Res.string.vault_host_ask, "Téléphone")
        touch(Res.string.vault_devices_remove)
        assertEquals(listOf("b2"), devices.removals.toList())
    }

    /** Whoever comes back to the app may be somebody else. */
    @Test
    fun theQuestionIsGoneOnceTheAppWasLeft() = hands.run {
        open()
        look("Téléphone")
        until(Res.string.vault_devices_remove_ask, "Téléphone")
        listed.flow.forgetQuestion()
        frames()
        assertFalse(shows(Res.string.vault_devices_remove_ask, "Téléphone"))
        assertTrue(shows(Res.string.vault_add_start), "on the list")
    }

    @Test
    fun aNameThatAnotherDeviceBearsIsSaid() = hands.run {
        change { copy(members = members.map { if (it.isThisOne) it else it.copy(name = if (it.id == "b2") "Bedroom" else " bedroom") }) }
        open()
        look("Bedroom")
        until(Res.string.vault_device_same_name)
    }

    @Test
    fun thisDeviceDoesNotTakeItselfOut() = hands.run {
        open()
        look("Salon")
        until(Res.string.vault_devices_not_this)
        assertFalse(shows(Res.string.vault_devices_remove))
        back()
        until(Res.string.vault_add_start)
    }

    @Test
    fun nobodyIsTakenOutNorAddedWithoutAStorage() = hands.run {
        change { copy(origin = null) }
        held = HeldVault(VaultState.OPEN, null)
        open()
        touch(Res.string.vault_add_start)
        until(Res.string.vault_add_no_storage)
        back()
        look("Téléphone")
        until(Res.string.vault_devices_no_storage)
        assertFalse(shows(Res.string.vault_devices_remove))
        touch(Res.string.vault_storage_connect)
        until(Res.string.vault_storage_code)
        assertEquals(StorageGoal.CONNECT, flow.goal)
    }

    @Test
    fun aDeviceThatTheStorageDoesNotKnowAnyMoreChangesNothing() = hands.run {
        change { copy(isRefused = true) }
        exchange = SyncState.REFUSED
        open()
        until(Res.string.vault_storage_refused)
        for (name in listOf("Salon", "Téléphone", "Cuisine")) assertFalse(leads(name), name)
        assertFalse(shows(Res.string.vault_add_start))
        touch(Res.string.vault_storage_join)
        assertEquals(StorageGoal.RETURN, flow.goal)
    }

    @Test
    fun aDeviceAloneSaysSo() = hands.run {
        change { copy(members = members.take(1)) }
        open()
        until(Res.string.vault_devices_alone)
    }

    @Test
    fun whatChangedTheVaultIsSaidWithTheWayOutOfIt() = hands.run {
        exchange = SyncState.KEYRING_BEHIND
        open()
        for ((issue, text) in listOf(
            KeyringIssue(KeyringIssue.Kind.LEFT_OUT, setOf("b2")) to said(Res.string.vault_issue_left_out, "Téléphone"),
            KeyringIssue(KeyringIssue.Kind.LEFT_OUT) to said(Res.string.vault_issue_left_out_words),
            KeyringIssue(KeyringIssue.Kind.WORDS_NEEDED) to said(Res.string.vault_issue_words_needed),
            KeyringIssue(KeyringIssue.Kind.EARLIER) to said(Res.string.vault_issue_earlier),
            KeyringIssue(KeyringIssue.Kind.UNREADABLE) to said(Res.string.vault_issue_unreadable),
        )) {
            change { copy(issue = issue) }
            until(text)
            assertTrue(shows(Res.string.vault_unreadable_start))
            assertFalse(leads("Téléphone"))
            assertFalse(shows(Res.string.vault_add_start))
        }
    }

    @Test
    fun aDeviceComesBackOnlyOnceTheUserAgrees() = hands.run {
        change { copy(issue = KeyringIssue(KeyringIssue.Kind.RETURNED, setOf("b2"))) }
        open()
        until(Res.string.vault_issue_returned, "Téléphone")
        touch(Res.string.vault_code_no)
        until(Res.string.vault_unreadable_start)
        assertEquals(emptyList(), devices.allowed.toList())
        change { copy(issue = KeyringIssue(KeyringIssue.Kind.RETURNED, setOf("c3"))) }
        until(Res.string.vault_issue_returned, "Cuisine")
        // An adult got a PIN since.
        devices.isPinNeeded = true
        touch(Res.string.vault_issue_returned_yes)
        until(Res.string.vault_issue_returned_pin_needed)
        assertEquals(emptyList(), devices.allowed.toList())
        devices.isPinNeeded = false
        touch(Res.string.vault_issue_returned_yes)
        assertEquals(listOf(setOf("c3")), devices.allowed.map { it.devices })
    }

    /** It brings its own adults: one of this vault agrees first, then says yes again. */
    @Test
    fun whereAnAdultHasAPinADeviceComesBackOnlyOnceItIsGiven() = hands.run {
        pass = TestAppData().use { support ->
            runBlocking {
                support.data.database.await()
                support.data.viewers.createPin(Pin.of("2468")!!).await()
            }
        }
        change { copy(issue = KeyringIssue(KeyringIssue.Kind.RETURNED, setOf("b2"))) }
        open()
        touch(Res.string.vault_issue_returned_yes)
        until(Res.string.pin_ok)
        touch(Res.string.ask_cancel)
        assertFalse(shows(Res.string.pin_ok))
        touch(Res.string.vault_issue_returned_yes)
        until(Res.string.pin_ok)
        fill("2468")
        touch(Res.string.pin_ok)
        until(Res.string.vault_issue_returned_pin_right)
        assertEquals(emptyList(), devices.allowed.toList())
        touch(Res.string.vault_issue_returned_yes)
        assertEquals(1, devices.allowed.size)
        assertFalse(shows(Res.string.vault_issue_returned_pin_right))
    }

    private fun Hands.toTheWords() {
        change { copy(issue = KeyringIssue(KeyringIssue.Kind.LEFT_OUT, setOf("b2"))) }
        open()
        touch(Res.string.vault_unreadable_start)
    }

    /** Whoever took this device out loses its place, unless the user says otherwise. */
    @Test
    fun theVaultIsTakenBackWithoutTheOneThatTookThisDeviceOut() = hands.run {
        devices.reading = TakeBackReading.Found(DevicesAtStake("v1", AT_STAKE, DevicesFrom.STORAGE, takenOut = TakenOut("Téléphone", isByThere = true, setOf("b2"), byId = "b2")))
        toTheWords()
        FakeStorages.WORDS.forEach { type(it) }
        until(Res.string.vault_take_back_about)
        assertEquals(0, devices.takenBack.size, "nothing is signed before the devices are looked at")
        touch(Res.string.vault_unreadable_start)
        until(Res.string.vault_take_back_done)
        assertEquals(listOf(FakeStorages.WORDS.joinToString(" ") to setOf("b2")), devices.takenBack.toList())
    }

    @Test
    fun theWordsArePastedAllAtOnce() = hands.run {
        toTheWords()
        clipboard.held = "nothing"
        touch(Res.string.vault_words_paste)
        until(Res.string.vault_words_not_pasted)
        clipboard.held = FakeStorages.WORDS.joinToString("\n")
        touch(Res.string.vault_words_paste)
        until(Res.string.vault_take_back_about)
        touch("Cuisine · Fire TV, ${said(Res.string.vault_restore_removed)}")
        touch(Res.string.vault_unreadable_start)
        until(Res.string.vault_take_back_done)
        assertEquals(setOf("c3"), devices.takenBack.single().second)
    }

    @Test
    fun wordsThatTakeNothingBackSayWhyAndThoseThatAreWrongAreCorrected() = hands.run {
        devices.reading = TakeBackReading.Refused(TakeBackOutcome.OtherWords)
        toTheWords()
        FakeStorages.WORDS.forEach { type(it) }
        until(Res.string.vault_storage_other_words)
        assertTrue(shows(Res.string.vault_unreadable_start), "from the list again")
        devices.reading = TakeBackReading.Refused(TakeBackOutcome.WrongWords(WordsFault.WrongCount(1)))
        touch(Res.string.vault_unreadable_start)
        FakeStorages.WORDS.forEach { type(it) }
        until(Res.string.vault_words_try)
        assertEquals(0, devices.takenBack.size)
    }

    @Test
    fun theWordsAreForgottenOnceTheyAreToBe() = hands.run {
        toTheWords()
        type(FakeStorages.WORDS[0])
        listed.flow.forget()
        until(Res.string.vault_words_forgotten)
        assertFalse(listed.flow.takeBack.words.isStarted)
        assertTrue(shows(Res.string.vault_unreadable_start))
    }

    /** By the page that adds one, over the list, to which it comes back. */
    @Test
    fun aDeviceIsAddedFromTheList() = hands.run {
        open()
        touch(Res.string.vault_add_start)
        until(Res.string.vault_add_ask)
        touch(Res.string.vault_add_by_code)
        devices.coming.complete(InvitationReading.Met(devices.Guest()))
        until(Res.string.vault_add_same, "Chambre")
        touch(Res.string.vault_code_yes)
        until(Res.string.vault_add_done, "Chambre")
        touch(Res.string.vault_devices_title)
        assertTrue(leads("Chambre"))
        assertTrue(listed.isOpen)
    }

    /** What came in without its access is of no use there: the way to take it out is at hand, and asks first. */
    @Test
    fun aDeviceThatCameInByHalfIsTakenOutFromThere() = hands.run {
        until(Res.string.vault_add_start)
        touch(Res.string.vault_add_start)
        touch(Res.string.vault_add_by_code)
        devices.coming.complete(InvitationReading.Met(devices.Guest(outcomes = arrayOf(LetInOutcome.ADMITTED_WITHOUT_TOKEN))))
        until(Res.string.vault_add_same, "Chambre")
        touch(Res.string.vault_code_yes)
        until(Res.string.vault_devices_remove)
        touch(Res.string.vault_devices_remove)
        until(Res.string.vault_devices_remove_ask, "Chambre")
        assertEquals(emptyList(), devices.removals.toList())
        touch(Res.string.vault_devices_remove)
        assertEquals(listOf("d4"), devices.removals.toList())
    }

    private companion object {
        val AT_STAKE = listOf(VaultDevice("b2", "Téléphone", "Android"), VaultDevice("c3", "Cuisine", "Fire TV"))
    }
}
