package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.backup.ExportedFile
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.secret.SecretKey
import io.github.zimbrel.qorvel.core.vault.DeviceDescription
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.core.vault.WordsCheck
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.ask_cancel
import io.github.zimbrel.qorvel.resources.pin_ask
import io.github.zimbrel.qorvel.resources.pin_ok
import io.github.zimbrel.qorvel.resources.settings_section_people
import io.github.zimbrel.qorvel.resources.settings_vault
import io.github.zimbrel.qorvel.resources.vault_all_kept
import io.github.zimbrel.qorvel.resources.vault_all_void
import io.github.zimbrel.qorvel.resources.vault_backup_busy
import io.github.zimbrel.qorvel.resources.vault_backup_import
import io.github.zimbrel.qorvel.resources.vault_backup_imported
import io.github.zimbrel.qorvel.resources.vault_check_ask
import io.github.zimbrel.qorvel.resources.vault_leave_ask
import io.github.zimbrel.qorvel.resources.vault_leave_go
import io.github.zimbrel.qorvel.resources.vault_leave_stay
import io.github.zimbrel.qorvel.resources.vault_new_show
import io.github.zimbrel.qorvel.resources.vault_new_start
import io.github.zimbrel.qorvel.resources.vault_open
import io.github.zimbrel.qorvel.resources.vault_restore_go
import io.github.zimbrel.qorvel.resources.vault_storage_join
import io.github.zimbrel.qorvel.ui.AppPage
import io.github.zimbrel.qorvel.ui.AppRootAt
import io.github.zimbrel.qorvel.ui.BackSteps
import io.github.zimbrel.qorvel.ui.LocalBackSteps
import io.github.zimbrel.qorvel.ui.LocalDepartures
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.TestAppData
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.comes
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TestTimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.junit.Rule
import org.junit.rules.TestRule

/** The line of the vault in the settings: there where it is offered alone, and behind the PIN from a child's profile. Fictive values only. */
@OptIn(ExperimentalComposeUiApi::class)
class VaultFromTheSettingsTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val loop = SceneLoop()
    private val steps = BackSteps()
    private var support: TestAppData? = null
    private var scene: ImageComposeScene? = null
    private val departures = MutableStateFlow(0)
    private val time = TestTimeSource()
    private val began = time.markNow()
    private val hands = Hands(loop) { scene!! }

    @AfterTest
    fun stop() {
        scene?.close()
        support?.close()
    }

    private fun open(isOffered: Boolean = true, isChild: Boolean = false, isLocked: Boolean = false, page: AppPage = AppPage.PEOPLE, width: Int = 360): TestAppData {
        val support = TestAppData(seenInHousehold = if (isOffered) { { DeviceDescription("Phone", "android") } } else null, elapsed = { began.elapsedNow() }, screens = CoroutineScope(loop)).also { this.support = it }
        val viewers = support.data.viewers
        runBlocking {
            support.data.database.await()
            viewers.current.first { it != null }
            if (isLocked) checkNotNull(viewers.createPin(Pin.of(ADULTS)!!).await())
            if (isChild) {
                assertTrue(viewers.source.create("Child", Pin.of("1379")!!, null).await().isMade)
                assertTrue(viewers.use(viewers.all.first { all -> all.any { it.isChild } }.single { it.isChild }.id).await())
            }
        }
        scene = ImageComposeScene(width, 740, density = Density(1f), coroutineContext = loop) {
            UiAppTheme {
                // The settings are over the app, which knows who watches.
                if (viewers.current.collectAsState().value != null) CompositionLocalProvider(LocalBackSteps provides steps, LocalDepartures provides departures) { AppRootAt(support.data, Modifier, page, offersProfiles = true) }
            }
        }
        return support
    }

    private fun frames(count: Int = 6) = hands.frames(count)

    private fun nodes() = hands.nodes()

    /** As the child's profile is in use. */
    private fun givePin() {
        until(Res.string.pin_ask)
        hands.fill("1379")
        hands.touch(Res.string.pin_ok)
        until(Res.string.vault_new_start)
    }

    private fun with(what: StringResource) = runBlocking { getString(what) }.let { text -> nodes().filter { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == text } } }

    private fun until(what: StringResource) {
        assertTrue(comes({ frames(1) }) { with(what).isNotEmpty() }, "never: ${what.key}")
        frames()
    }

    private fun touch(what: StringResource) {
        checkNotNull(with(what).first { SemanticsActions.OnClick in it.config }.config[SemanticsActions.OnClick].action)()
        frames()
    }

    /** No picture is taken of its words nor of its codes. */
    @Test
    fun itsPageIsKeptOutOfThePicturesForAsLongAsItShows() {
        val data = open().data
        until(Res.string.settings_vault)
        assertFalse(data.hidesFromPictures.value)
        touch(Res.string.settings_vault)
        until(Res.string.vault_storage_join)
        assertTrue(data.hidesFromPictures.value)
        assertTrue(steps.back())
        frames()
        assertFalse(data.hidesFromPictures.value)
        assertTrue(with(Res.string.vault_storage_join).isEmpty())
    }

    @Test
    fun aChildGivesItsPin() {
        open(isChild = true)
        until(Res.string.settings_vault)
        touch(Res.string.settings_vault)
        until(Res.string.pin_ask)
        assertTrue(with(Res.string.vault_storage_join).isEmpty())
    }

    private fun toTheWords(isPinned: Boolean = true) {
        until(Res.string.settings_vault)
        touch(Res.string.settings_vault)
        if (isPinned) givePin() else until(Res.string.vault_new_start)
        touch(Res.string.vault_new_start)
        until(Res.string.vault_new_show)
        touch(Res.string.vault_new_show)
        hands.until("24. ")
    }

    private fun firstWord() = nodes().map { hands.run { it.says() } }.first { it.startsWith("1. ") }

    /** The PIN is given for as long as the app is there: whoever comes back may be the child, who sees nothing before it is given. */
    @Test
    fun aChildGivesItsPinAgainOnceTheAppWasLeftAndTheWordsAreThere() {
        val household = open(isChild = true).data.household!!
        toTheWords()
        val word = firstWord()
        departures.value++
        until(Res.string.settings_vault)
        assertFalse(hands.shows(word))
        assertFalse(household.isOnScreen.value)
        touch(Res.string.settings_vault)
        until(Res.string.pin_ask)
        assertFalse(hands.shows(word))
        time += 5.minutes
        hands.fill("1379")
        hands.touch(Res.string.pin_ok)
        hands.until(word)
        assertTrue(household.isOnScreen.value)
        assertEquals(VaultState.NONE, runBlocking { household.state() })
    }

    @Test
    fun aPinThatIsGivenTooLateShowsNoWord() {
        open(isChild = true)
        toTheWords()
        val word = firstWord()
        departures.value++
        until(Res.string.settings_vault)
        time += QorveLisit.LONGEST
        touch(Res.string.settings_vault)
        until(Res.string.pin_ask)
        hands.fill("1379")
        hands.touch(Res.string.pin_ok)
        until(Res.string.vault_all_void)
        assertFalse(hands.shows(word))
    }

    @Test
    fun anotherProfileHasTheWordsForgotten() {
        val support = open()
        val viewers = support.data.viewers
        toTheWords(isPinned = false)
        val household = support.data.household!!
        val first = viewers.current.value!!.profile.id
        val visit = household.visitOf(first)
        assertTrue(visit.making.words.size == 24)
        departures.value++
        frames(1)
        runBlocking {
            assertTrue(viewers.source.create("Other", null, null).await().isMade)
            assertTrue(viewers.use(viewers.all.first { it.size > 1 }.first { it.id != first }.id).await())
        }
        assertTrue(comes({ frames(1) }) { visit.making.words.isEmpty() })
        assertNotSame(visit, household.visitOf(first))
        assertTrue(household.visitOf(first).making.words.isEmpty())
    }

    /** Whoever goes to another page of the settings gives the words up, once they said so; the app that was left does not. */
    @Test
    fun thePageThatIsLeftOnPurposeForgetsTheWords() {
        val household = open(width = 1200).data.household!!
        toTheWords(isPinned = false)
        val visit = household.visitOf(support!!.data.viewers.current.value!!.profile.id)
        departures.value++
        frames()
        assertEquals(24, visit.making.words.size)
        assertFalse(visit.isAway)
        touch(Res.string.settings_section_people)
        until(Res.string.vault_leave_ask)
        assertEquals(24, visit.making.words.size)
        touch(Res.string.vault_leave_stay)
        hands.until("24. ")
        touch(Res.string.settings_section_people)
        touch(Res.string.vault_leave_go)
        assertTrue(visit.making.words.isEmpty())
        assertFalse(household.isOnScreen.value)
        // They may be in a password manager by now.
        touch(Res.string.settings_vault)
        until(Res.string.vault_all_void)
    }

    /** By the menu of the app, which is around the settings. */
    @Test
    fun anotherEntryIsGoneToOnceTheWordsAreGivenUp() {
        open()
        var gone = 0
        steps.leave { gone++ }
        assertEquals(1, gone, "nothing is lost yet")
        toTheWords(isPinned = false)
        steps.leave { gone++ }
        frames()
        until(Res.string.vault_leave_ask)
        assertTrue(steps.back())
        hands.until("24. ")
        // Asked for by Back, it leads to no other entry.
        assertTrue(steps.back())
        frames()
        touch(Res.string.vault_leave_stay)
        assertEquals(1, gone)
        steps.leave { gone++ }
        frames()
        touch(Res.string.vault_leave_go)
        assertEquals(2, gone)
        steps.leave { gone++ }
        assertEquals(3, gone, "there are no words left")
    }

    /** The page is another one by the time the vault is there: it says so, and not that its words are worth nothing. */
    @Test
    fun aVaultThatIsBeingMadeAsItsPageIsLeftIsThereOnTheNext() {
        val support = open(width = 1200)
        val household = support.data.household!!
        toTheWords(isPinned = false)
        val visit = household.visitOf(support.data.viewers.current.value!!.profile.id)
        // The secrets of a source are being written as the vault is asked for: its keys wait for them, while the database answers whoever reads.
        val reached = CountDownLatch(1)
        val gate = CountDownLatch(1)
        support.refuses = { sql ->
            if ("INTO source_secret" in sql) {
                reached.countDown()
                gate.await(20, TimeUnit.SECONDS)
            }
            false
        }
        val others = SceneLoop()
        CoroutineScope(others).launch { support.data.vault.await().put(SecretKey.of("source", "password"), "fictive") }
        try {
            assertTrue(comes({ others.run(); frames(1) }) { reached.count == 0L })
            touch(Res.string.vault_all_kept)
            // Nothing is asked: what is being made is lost by nothing.
            touch(Res.string.settings_section_people)
            assertFalse(household.isOnScreen.value)
            touch(Res.string.settings_vault)
            assertNotSame(visit, household.visitOf(visit.profile))
        } finally {
            gate.countDown()
        }
        frames(100)
        assertTrue(with(Res.string.vault_all_void).isEmpty())
        assertTrue(with(Res.string.vault_new_start).isEmpty())
        assertTrue(with(Res.string.vault_backup_busy).isNotEmpty(), "it is said that it goes on")
        others.run()
        until(Res.string.vault_open)
        frames(60)
        assertTrue(with(Res.string.vault_backup_busy).isEmpty())
        assertTrue(with(Res.string.vault_all_void).isEmpty())
        assertFalse(runBlocking { household.lostWords() })
    }

    /** The page is another one by the time it ends: the next one that opens says what came of it. */
    @Test
    fun whatCameOfABackupTakenIsToldThoughItsPageIsLeftMeanwhile() {
        val support = open(width = 1200)
        val household = support.data.household!!
        val words = runBlocking {
            household.prepare { true }!!.use { words -> words.words.toList().also { assertEquals(WordsCheck.MADE, words.confirmKept()) } }.also { assertIs<ExportedFile.Written>(household.backups()!!.export()) }
        }
        until(Res.string.settings_vault)
        touch(Res.string.settings_vault)
        until(Res.string.vault_backup_import)
        val importing = household.visitOf(support.data.viewers.current.value!!.profile.id).importing!!
        val reached = CountDownLatch(1)
        val gate = CountDownLatch(1)
        touch(Res.string.vault_backup_import)
        assertTrue(comes({ frames(1) }) { !importing.files.isNullOrEmpty() && !importing.work.isBusy })
        importing.choose(importing.files!!.first())
        support.refuses = {
            reached.countDown()
            gate.await(20, TimeUnit.SECONDS)
            false
        }
        try {
            words.forEach(importing::choose)
            assertTrue(comes({ loop.run() }) { reached.count == 0L })
            touch(Res.string.settings_section_people)
            assertFalse(household.isOnScreen.value)
        } finally {
            gate.countDown()
        }
        touch(Res.string.settings_vault)
        until(Res.string.vault_backup_imported)
        touch(Res.string.settings_section_people)
        touch(Res.string.settings_vault)
        until(Res.string.vault_backup_import)
        frames(60)
        assertTrue(with(Res.string.vault_backup_imported).isEmpty(), "it is told once")
    }

    @Test
    fun whoeverIsGoneWithTheAppOnTheScreenLeavesNoWord() {
        val support = open()
        toTheWords(isPinned = false)
        val word = firstWord()
        support.data.leftOnTheScreen()
        departures.value++
        until(Res.string.vault_all_void)
        assertFalse(hands.shows(word))
    }

    /** What the user copied opens nothing: it is said, though nothing of it was written. */
    @Test
    fun wordsThatTheProcessTookWithItAreToldOnce() {
        val support = open()
        val household = support.data.household!!
        runBlocking {
            assertFalse(household.lostWords())
            // Never closed: the process ended.
            val words = household.prepare { true }!!
            val written = support.data.database.await().deviceSettingQueries.selectByKey("vault_words_shown").executeAsOne().value_
            assertTrue(words.words.none { it in written })
        }
        until(Res.string.settings_vault)
        touch(Res.string.settings_vault)
        until(Res.string.vault_all_void)
        assertTrue(comes({ frames(1) }) { runBlocking { !household.lostWords() } })
    }

    /** A file that is chosen is there for the child who gives its PIN alone. */
    @Test
    fun aChildGivesItsPinAgainOnceTheAppWasLeftDuringARestore() {
        val support = open(isChild = true)
        File(support.folder, "backups").apply { mkdirs() }.resolve("fictive.qorvel").writeText("nothing")
        until(Res.string.settings_vault)
        touch(Res.string.settings_vault)
        givePin()
        touch(Res.string.vault_restore_go)
        hands.until("fictive.qorvel")
        hands.touch(nodes().map { hands.run { it.says() } }.first { "fictive.qorvel" in it })
        hands.type("abandon")
        hands.until(Res.string.vault_check_ask, 2)
        departures.value++
        until(Res.string.settings_vault)
        assertFalse(hands.shows(Res.string.vault_check_ask, 2))
        touch(Res.string.settings_vault)
        until(Res.string.pin_ask)
        assertFalse(hands.shows(Res.string.vault_check_ask, 2))
        hands.fill("1379")
        hands.touch(Res.string.pin_ok)
        hands.until(Res.string.vault_check_ask, 2)
    }

    private fun giveTheAdults() {
        until(Res.string.pin_ok)
        hands.fill(ADULTS)
        hands.touch(Res.string.pin_ok)
    }

    /** From the child's profile, its own PIN given: the words of a vault would give the adult another one. */
    @Test
    fun whereAnAdultHasAPinAVaultIsNotMadeWithoutIt() {
        open(isChild = true, isLocked = true)
        until(Res.string.settings_vault)
        touch(Res.string.settings_vault)
        givePin()
        assertTrue(with(Res.string.pin_ok).isEmpty(), "nothing is asked before a way is chosen")
        for (way in listOf(Res.string.vault_new_start, Res.string.vault_storage_join, Res.string.vault_restore_go)) {
            touch(way)
            until(Res.string.pin_ok)
            touch(Res.string.ask_cancel)
            until(Res.string.vault_new_start)
            assertTrue(with(Res.string.pin_ok).isEmpty())
        }
        touch(Res.string.vault_new_start)
        giveTheAdults()
        until(Res.string.vault_new_show)
        touch(Res.string.vault_new_show)
        hands.until("24. ")
    }

    /** Whoever comes back may be somebody else: the words wait behind the PIN, and make a vault once it is given again. */
    @Test
    fun thePinOfTheAdultIsAskedForAgainOnceTheAppWasLeft() {
        val household = open(isLocked = true).data.household!!
        until(Res.string.settings_vault)
        touch(Res.string.settings_vault)
        until(Res.string.vault_new_start)
        touch(Res.string.vault_new_start)
        giveTheAdults()
        until(Res.string.vault_new_show)
        touch(Res.string.vault_new_show)
        hands.until("24. ")
        val word = firstWord()
        departures.value++
        until(Res.string.pin_ok)
        assertFalse(hands.shows(word))
        giveTheAdults()
        hands.until(word)
        touch(Res.string.vault_all_kept)
        until(Res.string.vault_open)
        assertEquals(VaultState.OPEN, runBlocking { household.state() })
    }

    /** Words that were kept as the app was left make nothing either. */
    @Test
    fun whoeverIsNotAllowedAnyMoreMakesNoVault() {
        val household = open().data.household!!
        runBlocking {
            assertNull(household.prepare { false })
            var isAllowed = true
            household.prepare { isAllowed }!!.use { words ->
                isAllowed = false
                assertEquals(WordsCheck.REFUSED, words.confirmKept())
                assertEquals(WordsCheck.REFUSED, words.confirm(words.asked.map { words.words[it - 1] }))
                assertEquals(VaultState.NONE, household.state())
                isAllowed = true
                assertTrue(household.lostWords())
                assertEquals(WordsCheck.MADE, words.confirmKept())
                assertFalse(household.lostWords())
            }
            assertEquals(VaultState.OPEN, household.state())
        }
    }

    @Test
    fun nothingLeadsToAVaultThatIsNotOffered() {
        open(isOffered = false)
        frames(60)
        assertTrue(nodes().isNotEmpty())
        assertTrue(with(Res.string.settings_vault).isEmpty())
    }

    private companion object {
        const val ADULTS = "2468"
    }
}
