package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.sync.JournalWarning
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.core.vault.Doubt
import io.github.zimbrel.qorvel.core.vault.RestoreOutcome
import io.github.zimbrel.qorvel.core.vault.ShortCodes
import io.github.zimbrel.qorvel.core.vault.VaultMember
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.desktop_key_out_of_reach
import io.github.zimbrel.qorvel.resources.guide_close
import io.github.zimbrel.qorvel.resources.settings_section_people
import io.github.zimbrel.qorvel.resources.settings_title
import io.github.zimbrel.qorvel.resources.settings_vault
import io.github.zimbrel.qorvel.resources.source_has_vault
import io.github.zimbrel.qorvel.resources.sources_title
import io.github.zimbrel.qorvel.resources.twins_keep_both
import io.github.zimbrel.qorvel.resources.twins_merge
import io.github.zimbrel.qorvel.resources.twins_title
import io.github.zimbrel.qorvel.resources.vault_add_by_code
import io.github.zimbrel.qorvel.resources.vault_add_by_qr
import io.github.zimbrel.qorvel.resources.vault_add_start
import io.github.zimbrel.qorvel.resources.vault_check_ask
import io.github.zimbrel.qorvel.resources.vault_code_ask
import io.github.zimbrel.qorvel.resources.vault_code_differs
import io.github.zimbrel.qorvel.resources.vault_code_forgotten
import io.github.zimbrel.qorvel.resources.vault_code_no
import io.github.zimbrel.qorvel.resources.vault_code_same
import io.github.zimbrel.qorvel.resources.vault_code_yes
import io.github.zimbrel.qorvel.resources.vault_device_cut
import io.github.zimbrel.qorvel.resources.vault_device_guest
import io.github.zimbrel.qorvel.resources.vault_device_put_back
import io.github.zimbrel.qorvel.resources.vault_device_put_back_guest
import io.github.zimbrel.qorvel.resources.vault_device_put_back_no
import io.github.zimbrel.qorvel.resources.vault_device_put_back_yes
import io.github.zimbrel.qorvel.resources.vault_devices_cut
import io.github.zimbrel.qorvel.resources.vault_devices_keep
import io.github.zimbrel.qorvel.resources.vault_devices_leaving
import io.github.zimbrel.qorvel.resources.vault_devices_remove
import io.github.zimbrel.qorvel.resources.vault_guide_add
import io.github.zimbrel.qorvel.resources.vault_guide_aim
import io.github.zimbrel.qorvel.resources.vault_guide_join
import io.github.zimbrel.qorvel.resources.vault_guide_make_copied
import io.github.zimbrel.qorvel.resources.vault_guide_same
import io.github.zimbrel.qorvel.resources.vault_guide_show
import io.github.zimbrel.qorvel.resources.vault_guide_site_about
import io.github.zimbrel.qorvel.resources.vault_guide_site_typed
import io.github.zimbrel.qorvel.resources.vault_guide_storage
import io.github.zimbrel.qorvel.resources.vault_guide_title
import io.github.zimbrel.qorvel.resources.vault_guide_twins
import io.github.zimbrel.qorvel.resources.vault_host_ask
import io.github.zimbrel.qorvel.resources.vault_key_in_file
import io.github.zimbrel.qorvel.resources.vault_keys_not_kept
import io.github.zimbrel.qorvel.resources.vault_linked_address
import io.github.zimbrel.qorvel.resources.vault_missing
import io.github.zimbrel.qorvel.resources.vault_new_start
import io.github.zimbrel.qorvel.resources.vault_none_next
import io.github.zimbrel.qorvel.resources.vault_open_next
import io.github.zimbrel.qorvel.resources.vault_restore_devices
import io.github.zimbrel.qorvel.resources.vault_restore_kept
import io.github.zimbrel.qorvel.resources.vault_restore_removed
import io.github.zimbrel.qorvel.resources.vault_scan_start
import io.github.zimbrel.qorvel.resources.vault_shown_other
import io.github.zimbrel.qorvel.resources.vault_state_nearly_too_large
import io.github.zimbrel.qorvel.resources.vault_state_too_large
import io.github.zimbrel.qorvel.resources.vault_storage_address
import io.github.zimbrel.qorvel.resources.vault_storage_address_from
import io.github.zimbrel.qorvel.resources.vault_storage_address_wrong
import io.github.zimbrel.qorvel.resources.vault_storage_behind
import io.github.zimbrel.qorvel.resources.vault_storage_by_code
import io.github.zimbrel.qorvel.resources.vault_storage_by_words
import io.github.zimbrel.qorvel.resources.vault_storage_code
import io.github.zimbrel.qorvel.resources.vault_storage_connect
import io.github.zimbrel.qorvel.resources.vault_storage_from
import io.github.zimbrel.qorvel.resources.vault_storage_go
import io.github.zimbrel.qorvel.resources.vault_storage_join
import io.github.zimbrel.qorvel.resources.vault_storage_next
import io.github.zimbrel.qorvel.resources.vault_storage_refused
import io.github.zimbrel.qorvel.resources.vault_storage_full
import io.github.zimbrel.qorvel.resources.vault_storage_up_to_date
import io.github.zimbrel.qorvel.resources.vault_storage_yielding
import io.github.zimbrel.qorvel.resources.vault_words_forgotten
import io.github.zimbrel.qorvel.resources.vault_words_not_pasted
import io.github.zimbrel.qorvel.resources.vault_words_paste
import io.github.zimbrel.qorvel.resources.vault_words_try
import io.github.zimbrel.qorvel.resources.vault_words_wrong
import io.github.zimbrel.qorvel.tv.vault.Opening
import io.github.zimbrel.qorvel.tv.vault.StorageFlow
import io.github.zimbrel.qorvel.ui.BackSteps
import io.github.zimbrel.qorvel.ui.LocalBackSteps
import io.github.zimbrel.qorvel.ui.LocalSecretClipboard
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.comes
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.junit.Rule
import org.junit.rules.TestRule

/** A storage connected or joined with a finger, or with the keys of a computer. Its words, its codes and its address open nothing. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class VaultPaneTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val storages = FakeStorages()
    private val loop = SceneLoop()
    private val steps = BackSteps()
    private var held by mutableStateOf(HeldVault(VaultState.NONE, null))
    private var exchange by mutableStateOf(SyncState.STOPPED)
    private var warnings by mutableStateOf(emptySet<JournalWarning>())
    private var changed = 0
    private var left = 0
    private var nanos = 0L
    private val clipboard = FakeClipboard()
    private val flow = StorageFlow(CoroutineScope(loop), storages) { changed++ }
    private val making = NewVaultFlow(CoroutineScope(loop), { null }) {}
    private var isOnAComputer = false
    private val scene by lazy {
        ImageComposeScene(360, 2000, density = Density(1f), coroutineContext = loop) {
            UiAppTheme { CompositionLocalProvider(LocalBackSteps provides steps, LocalSecretClipboard provides clipboard, LocalHidesWords provides isOnAComputer) { VaultPane(held, exchange, flow, making, onClose = { left++ }, warnings = warnings) } }
        }
    }

    @AfterTest
    fun stop() = scene.close()

    private fun frames(count: Int = 6) = repeat(count) { loop.run(); nanos += 16_000_000; scene.render(nanos).close(); loop.run(); Thread.sleep(2) }

    private fun said(what: StringResource, vararg with: Any) = runBlocking { getString(what, *with) }

    private fun nodes() = scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = true) }

    private fun SemanticsNode.says() = config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString() ?: config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString { it.text }

    private fun shows(text: String) = nodes().any { text in it.says() }

    private fun until(text: String) {
        if (!comes({ frames(1) }) { shows(text) }) error("never: $text, but ${nodes().map { it.says() }}")
        frames()
    }

    private fun until(what: StringResource, vararg with: Any) = until(said(what, *with))

    private fun touch(text: String) {
        val node = nodes().firstOrNull { it.says() == text && SemanticsActions.OnClick in it.config } ?: error("no $text in ${nodes().map { it.says() }}")
        assertTrue(node.boundsInRoot.height >= 48f && node.boundsInRoot.width >= 48f, "$text is too small for a finger")
        checkNotNull(node.config[SemanticsActions.OnClick].action)()
        frames()
    }

    private fun touch(what: StringResource) = touch(said(what))

    private fun type(field: StringResource, text: String) {
        val node = nodes().first { SemanticsActions.SetText in it.config && said(field) in it.says() }
        checkNotNull(node.config[SemanticsActions.SetText].action)(AnnotatedString(text))
        frames()
    }

    private fun press(key: Key, character: Char? = null) {
        scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown, codePoint = character?.code ?: 0))
        scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp, codePoint = character?.code ?: 0))
        frames(3)
    }

    private fun back() {
        assertTrue(steps.back())
        frames()
    }

    private fun toTheAddress() {
        until(Res.string.vault_storage_join)
        touch(Res.string.vault_storage_join)
        type(Res.string.vault_storage_address, "Coffre.example.org/")
    }

    private fun toTheShortCode() {
        toTheAddress()
        touch(Res.string.vault_storage_by_code)
        until(Res.string.vault_code_ask)
    }

    private fun shortCode() = SHORT_CODE.forEach { touch("$it") }

    private fun toTheWords() {
        toTheAddress()
        touch(Res.string.vault_storage_by_words)
        until(Res.string.vault_check_ask, 1)
    }

    private fun words() = FakeStorages.WORDS.forEach { word ->
        touch(word.first().uppercase())
        if (nodes().none { it.says() == word && SemanticsActions.OnClick in it.config }) word.drop(1).forEach { if (nodes().none { node -> node.says() == word }) touch(it.uppercase()) }
        touch(word)
    }

    /** The storage has no room left, can make no more, or soon cannot: it says what to do. */
    @Test
    fun aStorageThatIsFullOrWillBeIsSaid() {
        held = HeldVault(VaultState.OPEN, "https://coffre.example.org")
        exchange = SyncState.UP_TO_DATE
        until(Res.string.vault_storage_up_to_date)
        val texts = mapOf(JournalWarning.STORAGE_FULL to said(Res.string.vault_storage_full), JournalWarning.STATE_TOO_LARGE to said(Res.string.vault_state_too_large), JournalWarning.STATE_NEARLY_TOO_LARGE to said(Res.string.vault_state_nearly_too_large))
        assertTrue(texts.values.none(::shows))
        for ((warning, text) in texts) {
            warnings = setOf(warning)
            until(text)
            assertEquals(listOf(text), texts.values.filter(::shows))
        }
    }

    /** Lost by the storage, withheld or changed: what is here stays, and it is told before the rest. */
    @Test
    fun whatDidNotComeFromTheOtherDevicesIsSaid() {
        held = HeldVault(VaultState.OPEN, "https://coffre.example.org")
        exchange = SyncState.UP_TO_DATE
        until(Res.string.vault_storage_up_to_date)
        val missing = said(Res.string.vault_missing)
        assertFalse(shows(missing))
        for (warning in listOf(JournalWarning.MISSING_ENTRY, JournalWarning.REFUSED_SNAPSHOT, JournalWarning.LATER_KEY)) {
            warnings = setOf(warning)
            until(missing)
            warnings = emptySet()
            assertTrue(comes({ frames(1) }) { !shows(missing) }, "$warning")
        }
    }

    @Test
    fun aPhoneJoinsByTheShortCodeOfAnotherDevice() {
        toTheShortCode()
        shortCode()
        until(Res.string.vault_code_same)
        assertEquals(listOf("https://coffre.example.org" to SHORT_CODE), storages.meetings)
        assertTrue(shows("042 917"))
        assertEquals(0, changed)
        touch(Res.string.vault_code_yes)
        assertEquals("yes", storages.answer)
        assertEquals(1, changed)
        exchange = SyncState.YIELDING
        until(Res.string.vault_storage_yielding)
        exchange = SyncState.UP_TO_DATE
        until("coffre.example.org")
        until(Res.string.vault_storage_up_to_date)
    }

    private fun assertTheHostIsAskedAbout(isKept: Boolean) {
        held = HeldVault(VaultState.OPEN, "https://coffre.example.org")
        exchange = SyncState.UP_TO_DATE
        storages.hosts.value = listOf(VaultMember("b2", "Chambre", "fire-tv", isActive = true, isThisOne = false, addedBy = null))
        until(Res.string.vault_host_ask, "Chambre")
        exchange = SyncState.KEYRING_BEHIND
        until(Res.string.vault_storage_behind)
        assertFalse(shows(said(Res.string.vault_host_ask, "Chambre")), "what the devices disagree about is settled first")
        exchange = SyncState.UP_TO_DATE
        until(Res.string.vault_host_ask, "Chambre")
        touch(if (isKept) Res.string.vault_devices_keep else Res.string.vault_devices_remove)
        assertEquals(listOf("b2" to !isKept), storages.settled)
        if (!isKept) until(Res.string.vault_devices_leaving)
        assertFalse(shows(said(Res.string.vault_host_ask, "Chambre")))
    }

    @Test
    fun theHostAskedToLeaveIsKept() = assertTheHostIsAskedAbout(isKept = true)

    @Test
    fun theHostAskedToLeaveIsTakenOutOnceThatIsSaidAgain() = assertTheHostIsAskedAbout(isKept = false)

    /** Without a keychain, whoever copies the files of the user copies the vault: it is known before there is one. */
    @Test
    fun aKeyThatIsInAFileIsSaidBeforeThereIsAVault() {
        until(Res.string.vault_storage_join)
        assertFalse(shows(said(Res.string.vault_key_in_file)))
        held = HeldVault(VaultState.NONE, null, isOfAComputer = true, isKeyInFile = true)
        until(Res.string.vault_key_in_file)
        held = held.copy(state = VaultState.UNREADABLE)
        until(Res.string.vault_key_in_file)
        held = held.copy(state = VaultState.OPEN)
        until(Res.string.vault_storage_connect)
        assertFalse(shows(said(Res.string.vault_key_in_file)))
    }

    @Test
    fun codesThatDifferAddNothing() {
        toTheShortCode()
        shortCode()
        until(Res.string.vault_code_same)
        touch(Res.string.vault_code_no)
        until(Res.string.vault_code_differs)
        assertEquals("no", storages.answer)
        assertEquals(0, changed)
    }

    /** Once nothing is to be kept any more: the other device is not to wait for one that is gone. */
    @Test
    fun theCodeAndTheWordsAreForgotten() {
        toTheShortCode()
        shortCode()
        until(Res.string.vault_code_same)
        flow.forget()
        until(Res.string.vault_code_forgotten)
        assertEquals("no", storages.answer)
        back()
        touch(Res.string.vault_storage_by_words)
        touch("A")
        flow.forget()
        until(Res.string.vault_words_forgotten)
        assertFalse(flow.words.isStarted)
    }

    /** As a note, or a paper that was read by a camera, has them. */
    @Test
    fun theWordsArePastedAllAtOnce() {
        toTheWords()
        clipboard.held = FakeStorages.WORDS.withIndex().joinToString("\n") { (index, word) -> "${index + 1}.  ${word.uppercase()}" }
        touch(Res.string.vault_words_paste)
        until(Res.string.vault_restore_devices)
        assertEquals(listOf("https://coffre.example.org" to FakeStorages.WORDS.joinToString(" ")), storages.finds)
    }

    @Test
    fun whatIsPastedIsNeverShownWhenItIsNot24Words() {
        toTheWords()
        for (wrong in listOf(null, "", "a fictive secret", FakeStorages.WORDS.drop(1).joinToString(" "), FakeStorages.WORDS.dropLast(1).joinToString(" ") + " fictive")) {
            clipboard.held = wrong
            touch(Res.string.vault_words_paste)
            until(Res.string.vault_words_not_pasted)
            assertFalse(shows("fictive"))
            assertFalse(flow.words.isStarted)
        }
        assertEquals(emptyList(), storages.finds)
        touch("A")
        touch(nodes().map { it.says() }.first { it.startsWith("ab") })
        until(Res.string.vault_check_ask, 2)
        assertFalse(shows(said(Res.string.vault_words_not_pasted)))
    }

    /** They exist, but do not go together: whoever has them on paper looks for the wrong one, and whoever copied another code pastes again. */
    @Test
    fun wordsThatDoNotGoTogetherAreLookedAtOrPastedAgain() {
        storages.refusal = Opening.WrongWords
        toTheWords()
        clipboard.held = FakeStorages.WORDS.reversed().joinToString(" ")
        touch(Res.string.vault_words_paste)
        until(Res.string.vault_words_wrong)
        storages.refusal = null
        clipboard.held = FakeStorages.WORDS.joinToString(" ")
        pressPaste()
        until(Res.string.vault_restore_devices)
        assertEquals(clipboard.held, storages.finds.last().second)
    }

    private fun pressPaste() {
        for (type in listOf(KeyEventType.KeyDown, KeyEventType.KeyUp)) scene.sendKeyEvent(KeyEvent(Key.V, type, isCtrlPressed = true))
        frames()
    }

    @Test
    fun theKeysOfAComputerPasteTheWords() {
        toTheWords()
        clipboard.held = FakeStorages.WORDS.joinToString(" ")
        pressPaste()
        frames()
        until(Res.string.vault_restore_devices)
    }

    @Test
    fun backGivesUpAWaitThenGoesBackToTheStart() {
        storages.gate = CompletableDeferred()
        toTheShortCode()
        shortCode()
        back()
        until(Res.string.vault_code_ask)
        back()
        until(Res.string.vault_storage_by_words)
        back()
        until(Res.string.vault_storage_join)
        assertFalse(steps.isOpen)
        assertEquals(0, left)
    }

    @Test
    fun aPhoneJoinsWithThe24WordsOnceTheDevicesWereLookedAt() {
        toTheWords()
        words()
        until(Res.string.vault_restore_devices)
        assertEquals(listOf("https://coffre.example.org" to FakeStorages.WORDS.joinToString(" ")), storages.finds)
        touch("Chambre · fire-tv, ${said(Res.string.vault_restore_removed)}")
        assertNull(storages.without)
        touch(Res.string.vault_storage_go)
        assertEquals(setOf("b2"), storages.without)
        assertEquals(false, storages.isInPlace)
        assertEquals(1, changed)
        assertTrue(storages.isClosed)
        assertFalse(flow.words.isStarted)
    }

    @Test
    fun aDeviceThatWasTakenOutIsKeptOnceThatIsConfirmed() {
        storages.returning = setOf("b2")
        toTheWords()
        words()
        until(Res.string.vault_restore_devices)
        val keep = "Chambre · fire-tv, ${said(Res.string.vault_restore_kept)}"
        touch(keep)
        until(Res.string.vault_device_put_back, "Chambre")
        touch(Res.string.vault_device_put_back_no)
        touch(Res.string.vault_storage_go)
        assertEquals(setOf("b2"), storages.without)
    }

    /** A former try had the storage refuse it: that is said as it is kept, and once this device has joined. */
    @Test
    fun aDeviceThatIsKeptWithoutItsAccessIsToBeAddedAgain() {
        storages.cut = setOf("b2")
        toTheWords()
        words()
        until(Res.string.vault_device_cut)
        touch(Res.string.vault_storage_go)
        until(Res.string.vault_devices_cut, "Chambre")
        assertEquals(emptySet(), storages.without)
    }

    /** When a device was in the wrong hands, those that it let in are as doubtful. */
    @Test
    fun whoeverADeviceLetInGoesWithItUnlessThatIsConfirmed() {
        storages.members = listOf(VaultMember("a1", "Salon", "android-tv", isActive = true, isThisOne = false, addedBy = null), VaultMember("b2", "Chambre", "fire-tv", isActive = true, isThisOne = false, addedBy = "a1"))
        toTheWords()
        words()
        until(Res.string.vault_restore_devices)
        assertFalse(shows(said(Res.string.vault_device_guest)))
        touch("Salon · android-tv, ${said(Res.string.vault_restore_removed)}")
        until(Res.string.vault_device_guest)
        assertEquals(setOf("a1", "b2"), flow.places.without)
        touch("Chambre · fire-tv, ${said(Res.string.vault_restore_kept)}")
        until(Res.string.vault_device_put_back, "Chambre")
        assertTrue(shows(said(Res.string.vault_device_put_back_guest)))
        touch(Res.string.vault_device_put_back_yes)
        touch(Res.string.vault_storage_go)
        assertEquals(setOf("a1") to mapOf("b2" to setOf(Doubt.GUEST)), storages.without to storages.confirmed)
    }

    @Test
    fun aWrongWordIsTypedAgainOnceItIsChosen() {
        storages.refusal = Opening.WrongWords
        toTheWords()
        words()
        until(Res.string.vault_words_wrong)
        touch("3. ${FakeStorages.WORDS[2]}")
        until(Res.string.vault_check_ask, 3)
        storages.refusal = null
        touch("Z")
        touch("O")
        press(Key.Enter)
        touch("zoo")
        until(Res.string.vault_words_try)
        assertEquals(1, storages.finds.size)
        touch(Res.string.vault_words_try)
        until(Res.string.vault_restore_devices)
        assertEquals("zoo", storages.finds.last().second.split(" ")[2])
    }

    /** Its screen may be shared, and no picture of it can be refused. */
    @Test
    fun aComputerShowsOneWordAtATime() {
        isOnAComputer = true
        storages.refusal = Opening.WrongWords
        toTheWords()
        words()
        until(Res.string.vault_words_wrong)
        val (first, third) = listOf(1, 3).map { "$it. ${FakeStorages.WORDS[it - 1]}" }
        FakeStorages.WORDS.forEachIndexed { at, word -> assertFalse(shows("${at + 1}. $word")) }
        touch("1. ••••")
        assertTrue(shows(first))
        touch("3. ••••")
        assertTrue(shows(third) && !shows(first), "the former one is hidden again")
        touch(third)
        until(Res.string.vault_check_ask, 3)
    }

    /** They reach what types, not what the app has for the same letters. */
    @Test
    fun theKeysOfAComputerTypeTheWordsAndTheCode() {
        toTheWords()
        press(Key.A, 'a')
        press(Key.B, 'b')
        press(Key.A, 'a')
        assertEquals("aba", flow.words.letters)
        press(Key.Backspace)
        assertEquals("ab", flow.words.letters)
        press(Key.A, 'a')
        press(Key.Enter)
        assertEquals(listOf("abandon"), flow.words.given)
        until(Res.string.vault_check_ask, 2)
        press(Key.F, 'f')
        assertEquals("f", flow.words.letters)
        repeat(3) { back() }
        touch(Res.string.vault_storage_by_code)
        SHORT_CODE.forEach { press(Key.Unknown, it.lowercaseChar()) }
        until(Res.string.vault_code_same)
        assertEquals(SHORT_CODE, storages.meetings.single().second)
    }

    @Test
    fun anAddressThatIsNoneIsAskedAgain() {
        until(Res.string.vault_storage_join)
        touch(Res.string.vault_storage_join)
        until(Res.string.vault_storage_address_from, said(Res.string.settings_vault))
        type(Res.string.vault_storage_address, "http://coffre.example.org")
        touch(Res.string.vault_storage_by_code)
        until(Res.string.vault_storage_address_wrong)
        assertEquals(emptyList<Pair<String, String>>(), storages.meetings.toList())
    }

    @Test
    fun aDeviceWithAVaultPutsItOnAStorageOnceTheOthersWereLookedAt() {
        held = HeldVault(VaultState.OPEN, null)
        until(Res.string.vault_storage_connect)
        touch(Res.string.vault_storage_connect)
        until(Res.string.vault_storage_from)
        type(Res.string.vault_storage_address, "coffre.example.org")
        type(Res.string.vault_storage_code, "fictive-code")
        touch(Res.string.vault_storage_next)
        words()
        until(Res.string.vault_restore_devices)
        assertEquals(emptyList<List<String>>(), storages.connections.toList())
        touch(Res.string.vault_storage_connect)
        assertEquals(listOf(listOf("https://coffre.example.org", "fictive-code", FakeStorages.WORDS.joinToString(" "))), storages.connections.toList())
        assertEquals(1, changed)
    }

    /** By the very names of the buttons, whatever the vault is at. */
    @Test
    fun howToLinkTheDevicesIsSaidStepByStep() {
        until(Res.string.vault_none_next)
        touch(Res.string.vault_guide_title)
        val vault = said(Res.string.settings_vault)
        val settings = said(Res.string.settings_title)
        val people = said(Res.string.settings_section_people)
        until(Res.string.vault_guide_make_copied, settings, people, vault, said(Res.string.vault_new_start))
        until(Res.string.vault_guide_storage, said(Res.string.vault_storage_connect))
        until(Res.string.vault_guide_show, settings, people, vault, said(Res.string.source_has_vault), said(Res.string.vault_storage_join))
        until(Res.string.vault_guide_aim, vault, said(Res.string.vault_add_start), said(Res.string.vault_scan_start))
        until(Res.string.vault_guide_join, settings, people, vault, said(Res.string.source_has_vault), said(Res.string.vault_storage_join), said(Res.string.vault_storage_by_code), said(Res.string.vault_shown_other))
        until(Res.string.vault_guide_add, vault, said(Res.string.vault_add_start), said(Res.string.vault_add_by_code))
        until(Res.string.vault_guide_same, said(Res.string.vault_code_yes))
        until(Res.string.vault_guide_twins, settings, people, said(Res.string.sources_title), said(Res.string.twins_title), said(Res.string.twins_merge), said(Res.string.twins_keep_both))
        until(Res.string.vault_guide_site_about, vault, said(Res.string.vault_add_start), said(Res.string.vault_add_by_qr))
        until(Res.string.vault_guide_site_typed, said(Res.string.vault_add_by_code))
        assertFalse(shows("coffre.example.org"))
        back()
        until(Res.string.vault_none_next)
        held = HeldVault(VaultState.OPEN, "https://coffre.example.org")
        exchange = SyncState.UP_TO_DATE
        until(Res.string.vault_storage_up_to_date)
        assertFalse(shows(said(Res.string.vault_none_next)))
        touch(Res.string.vault_guide_title)
        until(Res.string.vault_linked_address, "coffre.example.org")
        touch(Res.string.guide_close)
        until(Res.string.vault_storage_up_to_date)
        assertEquals(0, left)
    }

    /** Nobody is told to do what is done. */
    @Test
    fun theNextStepIsSaidUntilTheVaultIsOnAStorage() {
        held = HeldVault(VaultState.OPEN, null)
        until(Res.string.vault_open_next)
        held = HeldVault(VaultState.OPEN, "https://coffre.example.org")
        exchange = SyncState.UP_TO_DATE
        until(Res.string.vault_storage_up_to_date)
        assertFalse(shows(said(Res.string.vault_open_next)))
    }

    /** The yes of a joining that failed was for one that is out already, and says nothing of whoever let it in being taken out since. */
    @Test
    fun whatIsNewOfAKeptDeviceIsAskedBeforeTheVaultGoesToAStorage() {
        storages.returning = setOf("b2")
        storages.members = listOf(VaultMember("a1", "Salon", "android-tv", isActive = true, isThisOne = false, addedBy = null), VaultMember("b2", "Chambre", "fire-tv", isActive = true, isThisOne = false, addedBy = "a1"))
        storages.outcome = RestoreOutcome.NOT_PUBLISHED
        toTheWords()
        words()
        until(Res.string.vault_restore_devices)
        touch("Chambre · fire-tv, ${said(Res.string.vault_restore_kept)}")
        until(Res.string.vault_device_put_back, "Chambre")
        touch(Res.string.vault_device_put_back_yes)
        touch(Res.string.vault_storage_go)
        assertEquals(mapOf("b2" to setOf(Doubt.RETURNING)), storages.confirmed)
        repeat(3) { flow.back() }
        held = HeldVault(VaultState.OPEN, null)
        until(Res.string.vault_storage_connect)
        touch(Res.string.vault_storage_connect)
        type(Res.string.vault_storage_address, "coffre.example.org")
        type(Res.string.vault_storage_code, "fictive-code")
        touch(Res.string.vault_storage_next)
        words()
        until(Res.string.vault_restore_devices)
        touch("Salon · android-tv, ${said(Res.string.vault_restore_removed)}")
        touch(Res.string.vault_storage_connect)
        until(Res.string.vault_device_put_back, "Chambre")
        assertEquals(emptyList<List<String>>(), storages.connections.toList())
        touch(Res.string.vault_device_put_back_yes)
        touch(Res.string.vault_storage_connect)
        assertEquals(1 to setOf("a1"), storages.connections.size to storages.without)
    }

    @Test
    fun aDeviceThatTheStorageDoesNotKnowAnyMoreTakesAnotherPlace() {
        held = HeldVault(VaultState.OPEN, "https://coffre.example.org")
        exchange = SyncState.REFUSED
        until(Res.string.vault_storage_refused)
        touch(Res.string.vault_storage_join)
        assertEquals("coffre.example.org", "${flow.address.text}")
        touch(Res.string.vault_storage_by_code)
        shortCode()
        until(Res.string.vault_code_same)
        touch(Res.string.vault_code_yes)
        assertEquals(1, changed)
    }

    /** What Android keeps and what the keychain of a computer keeps are not told alike. */
    @Test
    fun keysThatCannotBeKeptAreToldOfAsTheDeviceKeepsThem() {
        held = HeldVault(VaultState.KEYS_NOT_KEPT, null)
        until(Res.string.vault_keys_not_kept)
        assertFalse(shows(said(Res.string.vault_storage_join)))
        held = HeldVault(VaultState.KEYS_NOT_KEPT, null, isOfAComputer = true)
        until(Res.string.desktop_key_out_of_reach)
    }

    private companion object {
        val SHORT_CODE = ShortCodes.CHARACTERS.takeLast(ShortCodes.LENGTH)
    }
}
