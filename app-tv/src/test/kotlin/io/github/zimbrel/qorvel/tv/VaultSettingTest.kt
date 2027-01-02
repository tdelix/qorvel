package io.github.zimbrel.qorvel.tv

import android.view.WindowManager
import androidx.activity.ComponentDialog
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ProfilePins
import io.github.zimbrel.qorvel.core.sync.KeyringIssue
import io.github.zimbrel.qorvel.core.sync.TakeBackReading
import io.github.zimbrel.qorvel.core.vault.DevicesShown
import io.github.zimbrel.qorvel.core.vault.HouseholdDevices
import io.github.zimbrel.qorvel.core.vault.HouseholdVault
import io.github.zimbrel.qorvel.core.vault.InvitationReading
import io.github.zimbrel.qorvel.core.vault.LetInOutcome
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.core.vault.WordsCheck
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.vault.FakeHouseholdDevices
import io.github.zimbrel.qorvel.tv.vault.FakeWords
import io.github.zimbrel.qorvel.tv.vault.VAULT_TAG
import io.github.zimbrel.qorvel.tv.vault.VaultAccess
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/** The way from the settings to the vault, over the whole app. The making of one is that of `NewVaultTest`. */
class VaultSettingTest : ProfilesAppTest() {

    private val isAskedOfTheVault = AtomicBoolean()

    private fun watchTheVault() {
        app.beforeQuery = { if (isOfTheVault()) isAskedOfTheVault.set(true) }
    }

    /** Of the query that is being made: whether it is its own. */
    private fun isOfTheVault() = Throwable().stackTrace.any { it.className.startsWith(HouseholdVault::class.java.name) }

    /** Offered, its words being those of [FakeWords]: the native library that draws the real ones is not on the JVM. All the rest is that of the app. */
    private fun startWithTheVault(devices: HouseholdDevices? = null) = app.start(
        offersVault = true,
        vaultOf = { real ->
            object : VaultAccess by real {
                override suspend fun prepare(pass: PinPass?) = FakeWords()

                override suspend fun state() = if (devices == null) real.state() else VaultState.OPEN

                override val devices = if (devices == null) real.devices else ({ _: PinPass? -> devices })
            }
        },
    )

    /** Closes the dialog, which has a window of its own. */
    private fun backOnTheDialog() = compose.runOnIdle { (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed() }

    private fun toTheAccounts() {
        openSettings(SECTION)
        press(Remote.RIGHT)
        awaitFocus("Profils")
    }

    private fun isThere(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun isHidden() = window().attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0

    private fun awaitGone(text: String) = compose.waitUntil(TIMEOUT_MS) { !isThere(text) }

    @Test
    fun nothingShowsTheVaultAsLongAsItIsNotOffered() {
        watchTheVault()
        graph = app.start(offersVault = false)
        showPortal()
        toTheAccounts()

        assertFalse(isThere(ENTRY))
        assertFalse(isThere(DEVICES))
        press(Remote.DOWN)
        awaitFocus("Sources et guides")
        assertNull(graph.householdVault)
        assertFalse("read", isAskedOfTheVault.get())
    }

    @Test
    fun itOpensFromTheSettingsAndGivesThemBack() {
        watchTheVault()
        graph = startWithTheVault()
        showPortal()
        toTheAccounts()
        downTo(ENTRY)
        assertFalse("nothing of it before it is asked for", isAskedOfTheVault.get())
        assertFalse(isHidden())

        press(Remote.OK)
        awaitFocus(SHOW)
        assertTrue(isHidden())
        back()
        awaitGone(SHOW)
        awaitFocus(ENTRY)
        assertFalse("the settings can be copied", isHidden())

        press(Remote.OK)
        awaitFocus(SHOW)
        press(Remote.LEFT)
        awaitGone(SHOW)
        awaitFocus(ENTRY)
        assertTrue(isAskedOfTheVault.get())
        assertNull("nothing was made", runBlocking { graph.database.await().vaultQueries.selectOne().executeAsOneOrNull() })
    }

    @Test
    fun aKeystoreThatKeepsNothingMakesNoVault() {
        graph = app.start(key = null, offersVault = true)
        showPortal()
        toTheAccounts()
        downTo(ENTRY)
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { isThere("stockage sécurisé") }
        assertFalse(isThere(SHOW))
    }

    @Test
    fun aVaultThatCannotBeReadIsSaidAndTheSettingsStay() {
        graph = startWithTheVault()
        showPortal()
        toTheAccounts()
        downTo(ENTRY)
        app.beforeQuery = { if (isOfTheVault()) error("fictive") }
        press(Remote.OK)
        await("Rien n’a été enregistré. Réessayez.")
        awaitFocus(ENTRY)
        assertFalse(isHidden())

        app.beforeQuery = {}
        press(Remote.OK)
        awaitFocus(SHOW)
    }

    /** As the database does when it was open already: before the screen that opens has the remote. */
    @Test
    fun aVaultThatFailsAtOnceGivesTheRemoteBackToItsLine() {
        graph = app.start(
            offersVault = true,
            vaultOf = { real ->
                object : VaultAccess by real {
                    override suspend fun state() = error("fictive")
                }
            },
        )
        showPortal()
        toTheAccounts()
        downTo(ENTRY)
        press(Remote.OK)
        await("Rien n’a été enregistré. Réessayez.")
        awaitFocus(ENTRY)
        assertFalse(isHidden())
    }

    @Test
    fun aChildGivesItsPinFirst() {
        graph = startWithTheVault()
        showPortal()
        child()
        use("Léa")
        toTheAccounts()
        downTo(ENTRY)
        press(Remote.OK)
        awaitPin()
        assertFalse(isThere(SHOW))
        backOnTheDialog()
        awaitNoDialog()
        awaitFocus(ENTRY)

        press(Remote.OK)
        awaitPin()
        pin(CODE)
        awaitNoDialog()
        awaitFocus(SHOW)
    }

    /** Whoever picks the remote up again may be the child, who was never given the PIN. */
    @Test
    fun aChildWhoComesBackToTheAppGivesItsPinAgain() {
        graph = startWithTheVault()
        showPortal()
        child()
        use("Léa")
        toTheAccounts()
        downTo(ENTRY)
        for (isWithWords in listOf(false, true)) {
            press(Remote.OK)
            awaitPin()
            pin(CODE)
            awaitNoDialog()
            awaitFocus(SHOW)
            if (isWithWords) showTheWords()

            leaveAndComeBack()
            compose.waitUntil(TIMEOUT_MS) { !has(VAULT_TAG) }
            awaitFocus(ENTRY)
            assertFalse(isHidden())
        }
        press(Remote.OK)
        awaitPin()
        assertFalse(has(VAULT_TAG))
    }

    private fun toTheBackupsWithThePin() {
        press(Remote.OK)
        awaitPin()
        pin(CODE)
        awaitNoDialog()
        awaitFocus(SHOW)
        press(Remote.RIGHT)
        awaitFocus(JOIN)
        press(Remote.RIGHT)
        awaitFocus(TAKE_BACK)
        press(Remote.OK)
        awaitFocus(CHOOSE)
    }

    /** The choice is made in another app: the vault stays for it, and for nothing else. */
    @Test
    fun theVaultStaysOpenWhileAFolderIsChosenAndNoLonger() {
        graph = startWithTheVault()
        showPortal()
        child()
        use("Léa")
        toTheAccounts()
        downTo(ENTRY)
        toTheBackupsWithThePin()
        chooseAFolder()
        awaitFocus(CHOOSE)
        assertTrue(has(VAULT_TAG) && isHidden())
        leaveAndComeBack()
        compose.waitUntil(TIMEOUT_MS) { !has(VAULT_TAG) }
        awaitFocus(ENTRY)

        // The other app never answered: whoever is there came by another way.
        toTheBackupsWithThePin()
        chooseAFolder(hasAnswer = false)
        compose.waitUntil(TIMEOUT_MS) { !has(VAULT_TAG) }
        awaitFocus(ENTRY)

        // As long as an absence.
        toTheBackupsWithThePin()
        chooseAFolder(minutes = 5)
        compose.waitUntil(TIMEOUT_MS) { !has(VAULT_TAG) }
    }

    /** The child of the household may have the remote in the profile of an adult: whoever has a PIN there gives it, and gives it again once the app was left. */
    @Test
    fun anAdultWithAPinGivesItWhereThereIsAChild() {
        graph = startWithTheVault()
        showPortal()
        val adult = inUse()
        assertTrue(runBlocking { graph.setPin(adult, checkNotNull(Pin.of(CODE))).await() })
        toTheAccounts()
        downTo(ENTRY)
        // No child is there, but a vault comes with its PIN alone.
        press(Remote.OK)
        awaitPin()
        backOnTheDialog()
        awaitGone(SHOW)
        awaitFocus(ENTRY)
        press(Remote.OK)
        awaitPin()
        pin(CODE)
        awaitNoDialog()
        awaitFocus(SHOW)
        back()
        awaitFocus(ENTRY)

        child()
        val vault = checkNotNull(graph.householdVault)
        assertNull("whatever the screens show", runBlocking { vault.prepare(null) })
        for (page in listOf(SHOW, JOIN)) {
            press(Remote.OK)
            awaitPin()
            pin(CODE)
            awaitNoDialog()
            awaitFocus(SHOW)
            if (page == JOIN) {
                press(Remote.RIGHT)
                awaitFocus(JOIN)
                press(Remote.OK)
                compose.waitUntil(TIMEOUT_MS) { !isThere(SHOW) }
            }
            leaveAndComeBack()
            compose.waitUntil(TIMEOUT_MS) { !has(VAULT_TAG) }
            awaitFocus(ENTRY)
        }
        press(Remote.OK)
        awaitPin()
        assertFalse(has(VAULT_TAG))
    }

    /** Its own opens the page, and that of the adult lets a vault in: whoever knows the words of one could give the adult another PIN. */
    @Test
    fun fromAChildsProfileAVaultComesWithThePinOfTheAdult() {
        graph = startWithTheVault()
        showPortal()
        val adult = inUse()
        val child = child()
        assertTrue(runBlocking { graph.setPin(adult, checkNotNull(Pin.of(ADULTS))).await() })
        use("Léa")
        fun passOf(id: String, digits: String) = runBlocking { (graph.pin(id).attempt(checkNotNull(Pin.of(digits))) as PinAttempt.Right).pass }
        val vault = checkNotNull(graph.householdVault)
        runBlocking {
            assertEquals(adult, vault.pinToEnter(passOf(child, CODE))?.profile?.id)
            assertNull(vault.pinToEnter(passOf(adult, ADULTS)))
            assertTrue(graph.isVaultOpenTo(passOf(adult, ADULTS)))
        }
        toTheAccounts()
        downTo(ENTRY)
        press(Remote.OK)
        awaitPin()
        pin(CODE)
        // One after the other: the first one opens the page.
        compose.waitUntil(TIMEOUT_MS) { has(VAULT_TAG) }
        awaitPin()
        pin(ADULTS)
        awaitNoDialog()
        awaitFocus(SHOW)
        leaveAndComeBack()
        compose.waitUntil(TIMEOUT_MS) { !has(VAULT_TAG) }
        awaitFocus(ENTRY)
    }

    /** A device that has no vault joins that of the others from there. Nothing is asked of anybody before an address is given. */
    @Test
    fun theStorageIsBehindTheVaultAndGivesItBack() {
        graph = startWithTheVault()
        showPortal()
        app.awaitIdle()
        app.routes()
        toTheAccounts()
        downTo(ENTRY)
        press(Remote.OK)
        awaitFocus(SHOW)
        press(Remote.RIGHT)
        awaitFocus(JOIN)
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { isThere("Votre coffre est déjà sur un stockage") }
        assertTrue(isHidden())
        awaitFocus(JOIN)
        press(Remote.OK)
        await("Adresse du stockage")
        back()
        awaitFocus(JOIN)
        back()
        awaitFocus(SHOW)
        back()
        awaitFocus(ENTRY)
        assertFalse(isHidden())
        app.awaitIdle()
        assertEquals(emptyList<String>(), app.routes())
    }

    /** From the list of the channels, with the remote alone. The vault and its devices are fictive: the library that opens one is not on the JVM. */
    @Test
    fun theRemoteGoesFromTheFirstScreenToBothCodesOfADeviceToAdd() {
        val devices = FakeHouseholdDevices()
        graph = startWithTheVault(devices)
        showPortal()
        toTheAccounts()
        downTo(ENTRY)
        press(Remote.OK)
        awaitFocus("Connecter un stockage")
        press(Remote.RIGHT)
        awaitFocus("Sauvegarde")
        press(Remote.RIGHT)
        awaitFocus(DEVICES)
        press(Remote.OK)
        awaitFocus(ADD)
        press(Remote.OK)
        await("Comment l’autre appareil rejoint-il le coffre ?")
        press(Remote.OK)
        await("K7MP2 QX4Z9")
        assertTrue(isHidden())
        back()
        await("Comment l’autre appareil rejoint-il le coffre ?")
        press(Remote.RIGHT)
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasContentDescription("QR code à viser avec l’autre appareil")).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(listOf(true, false), devices.invitations)

        back()
        await("Comment l’autre appareil rejoint-il le coffre ?")
        back()
        awaitFocus(ADD)
        back()
        awaitFocus(DEVICES)
        back()
        awaitFocus(ENTRY)
        assertFalse(isHidden())
    }

    /** Its own PIN opens the page. That of the adult, asked for on the list of the devices, then leads on by itself. */
    @Test
    fun fromAChildsProfileADeviceIsAddedWithThePinOfTheAdult() {
        val devices = FakeHouseholdDevices()
        graph = startWithTheVault(devices)
        showPortal()
        val adult = inUse()
        child()
        assertTrue(runBlocking { graph.setPin(adult, checkNotNull(Pin.of(ADULTS))).await() })
        use("Léa")
        toTheAccounts()
        downTo(ENTRY)
        press(Remote.OK)
        awaitPin()
        pin(CODE)
        awaitNoDialog()
        awaitFocus("Connecter un stockage")
        press(Remote.RIGHT)
        awaitFocus("Sauvegarde")
        press(Remote.RIGHT)
        awaitFocus(DEVICES)
        press(Remote.OK)
        awaitFocus(ADD)
        press(Remote.OK)
        awaitPin()
        assertFalse(isThere(HOW))
        pin(ADULTS)
        awaitNoDialog()
        await(HOW)
        awaitFocus("Avec un code court")
        press(Remote.OK)
        await("K7MP2 QX4Z9")
        assertEquals(listOf(true), devices.invitations)
        back()
        await(HOW)
        back()
        awaitFocus(ADD)
    }

    /** Whatever the screens show: who may is looked at before anything is changed, and again as a yes is said to a device that came. */
    @Test
    fun aChildChangesNoDeviceWithoutItsPin() {
        val household = FakeHouseholdDevices()
        graph = startWithTheVault(household)
        showPortal()
        val child = child()
        val of = checkNotNull(checkNotNull(graph.householdVault).devices)
        val pass = runBlocking { (graph.pin(child).attempt(checkNotNull(Pin.of(CODE))) as PinAttempt.Right).pass }
        val seen = (household.reading as TakeBackReading.Found).devices
        fun ways(devices: HouseholdDevices) = listOf<suspend () -> Any>(
            { devices.remove("b2") }, { devices.keepGuests(setOf("c3")) }, { devices.keepHost("b2") }, { devices.allow(KeyringIssue(KeyringIssue.Kind.RETURNED)) }, { devices.lookBeforeTakingBack("") },
            { devices.takeBack("", seen, emptySet()) }, { devices.invite(isTyped = false) }, { devices.answer("") },
        )
        val came = household.Guest()
        household.coming.complete(InvitationReading.Met(came))
        val met = runBlocking { of(null).invite(isTyped = false).meet() } as InvitationReading.Met
        use("Léa")
        runBlocking {
            for ((at, way) in ways(of(null)).withIndex()) assertTrue("way $at", runCatching { way() }.isFailure)
            assertEquals(emptyList<String>(), household.removals)
            assertEquals(LetInOutcome.OVER, met.device.letIn())
            assertEquals(0, came.asked)
            assertTrue(came.isRefused)
            ways(of(pass)).forEach { it() }
        }
    }

    /** Those of the app itself, where there is no vault yet. */
    @Test
    fun aDeviceWithoutAVaultHasNobodyToShow() {
        graph = startWithTheVault()
        showPortal()
        assertEquals(DevicesShown(emptyList()), runBlocking { checkNotNull(checkNotNull(graph.householdVault).devices)(null).shown.first() })
    }

    /** It takes a while to look at: whoever comes back meanwhile may be the child. */
    @Test
    fun aPinFoundRightOnceTheAppIsLeftOpensNothing() {
        graph = startWithTheVault()
        showPortal()
        child()
        use("Léa")
        toTheAccounts()
        downTo(ENTRY)
        press(Remote.OK)
        awaitPin()
        val reads = AtomicInteger()
        val isLeft = CountDownLatch(1)
        app.beforeQuery = { if (isOfAPinTried() && reads.incrementAndGet() == 1) isLeft.await(TIMEOUT_MS, TimeUnit.MILLISECONDS) }
        pin(CODE)
        compose.waitUntil(TIMEOUT_MS) { reads.get() == 1 }
        onceLeft { isLeft.countDown() }

        leaveAndComeBackToALateFrame()

        // Read once more only when it is the right one.
        compose.waitUntil(TIMEOUT_MS) { reads.get() == READS_OF_A_RIGHT_PIN }
        awaitNoDialog()
        awaitFocus(ENTRY)
        assertFalse(has(VAULT_TAG))
        assertFalse(isHidden())
    }

    /** Of the query that is being made: whether it is to look at a PIN. */
    private fun isOfAPinTried() = Throwable().stackTrace.any { it.className.startsWith("${ProfilePins::class.java.name}\$attempt") }

    /** As the merge of what another device or a backup says leaves the database. */
    private fun aPinComes(profile: String) = runBlocking { graph.database.await() }.profileQueries.setPin(ByteArray(32), ByteArray(16), app.clock.now().toEpochMilliseconds(), profile)

    /** The one that a parent gave the profile on another device is asked for at once, not from the next launch. */
    @Test
    fun aPinGivenElsewhereIsAskedForAtOnce() {
        graph = startWithTheVault()
        showPortal()
        child()
        val adult = inUse()
        assertTrue(runBlocking { graph.isVaultOpenTo(null) })
        aPinComes(adult)
        assertFalse("before anything of it is shown", runBlocking { graph.isVaultOpenTo(null) })
        toTheAccounts()
        downTo(ENTRY)
        press(Remote.OK)
        awaitPin()
        assertFalse(has(VAULT_TAG))
    }

    /** The screens ask for a PIN by the profile that they are given. */
    @Test
    fun aLockGivenElsewhereIsThatOfTheProfileInUse() {
        graph = startWithTheVault()
        showPortal()
        val profile = inUse()
        runBlocking { graph.deviceSettings.await() }
        aPinComes(profile)
        compose.waitUntil(TIMEOUT_MS) { graph.profile.value?.hasPin == true }
        runBlocking { graph.database.await() }.run {
            val now = app.clock.now().toEpochMilliseconds()
            profileQueries.receive("Léa", true, null, null, null, null, null, null, now, now, profile)
        }
        assertEquals(SettingEnd.LOCKED, runBlocking { graph.chooseScreenMargin(2).await() })
        compose.waitUntil(TIMEOUT_MS) { graph.profile.value?.isChild == true }
    }

    /** Whatever the screens show: who may is looked at as the words are made, and again as they are typed back. */
    @Test
    fun aChildMakesNoneWithoutItsPin() {
        graph = startWithTheVault()
        showPortal()
        val child = child()
        val vault = checkNotNull(graph.householdVault)
        val ofTheAdult = checkNotNull(runBlocking { vault.prepare(null) })
        use("Léa")
        runBlocking {
            assertNull(vault.prepare(null))
            assertEquals(WordsCheck.REFUSED, ofTheAdult.confirm(ofTheAdult.asked.map { ofTheAdult.words[it - 1] }))
            ofTheAdult.close()

            val pass = (graph.pin(child).attempt(checkNotNull(Pin.of(CODE))) as PinAttempt.Right).pass
            val withThePin = checkNotNull(vault.prepare(pass))
            assertEquals(WordsCheck.MADE, withThePin.confirm(withThePin.asked.map { withThePin.words[it - 1] }))
            withThePin.close()
        }
    }

    /** The same for what a storage is asked for. No address is one here: nothing leaves. The library that puts a vault there is not on the JVM. */
    @Test
    fun aChildAsksNothingOfAStorageWithoutItsPin() {
        graph = startWithTheVault()
        showPortal()
        val child = child()
        val storage = checkNotNull(checkNotNull(graph.householdVault).storage)
        val pass = runBlocking { (graph.pin(child).attempt(checkNotNull(Pin.of(CODE))) as PinAttempt.Right).pass }
        fun ways(pass: PinPass?) = storage.storages { pass }.let { storages ->
            listOf<suspend () -> Any>(
                { storages.find("nowhere", "", isInPlace = false) },
                { storages.meet("nowhere", "", isInPlace = false) },
            )
        }
        runBlocking { ways(null).forEach { it() } }
        use("Léa")
        runBlocking {
            for ((at, way) in ways(null).withIndex()) assertTrue("way $at", runCatching { way() }.isFailure)
            ways(pass).forEach { it() }
        }
    }

    /** Nothing is looked for in the folder before it is asked for. The library that opens a backup is not on the JVM. */
    @Test
    fun theBackupsOfTheAppAreShownToTakeAVaultBackFrom() {
        graph = startWithTheVault()
        showPortal()
        toTheAccounts()
        downTo(ENTRY)
        press(Remote.OK)
        awaitFocus(SHOW)
        val folder = checkNotNull(RuntimeEnvironment.getApplication().getExternalFilesDir(null))
        assertEquals(emptyList<String>(), folder.list().orEmpty().toList())
        File(folder, "backups").mkdirs()
        File(folder, "backups/qorvel-0123abcd.qorvel").writeText("fictive")
        press(Remote.RIGHT)
        awaitFocus(JOIN)
        press(Remote.RIGHT)
        awaitFocus(TAKE_BACK)
        press(Remote.OK)
        awaitFocus("qorvel-0123abcd.qorvel")
        assertTrue(isHidden())
        back()
        awaitFocus(SHOW)
    }

    /** No storage is there to open anything: what the backup makes of the profile in use holds at once all the same. */
    @Test
    fun whatABackupMakesOfTheProfilesHoldsAtOnceWithoutAStorage() {
        graph = startWithTheVault()
        showPortal()
        val adult = inUse()
        create("Lou")
        use("Lou")
        val profile = inUse()
        val queries = runBlocking { graph.database.await() }.profileQueries
        runBlocking { checkNotNull(checkNotNull(graph.householdVault).backups).restores(null).files() }
        queries.setRatingCap(12, app.clock.now().toEpochMilliseconds(), profile)
        compose.waitUntil(TIMEOUT_MS) { graph.profile.value?.ratingCap == 12 }
        queries.setUiLanguage("de", app.clock.now().toEpochMilliseconds(), profile)
        compose.waitUntil(TIMEOUT_MS) { graph.profile.value?.uiLanguage == "de" }
        queries.setColors("#336699", null, app.clock.now().toEpochMilliseconds(), profile)
        compose.waitUntil(TIMEOUT_MS) { graph.colors.value.accentCode == "#336699" }

        runBlocking { graph.database.await() }.run {
            transaction {
                effectiveListQueries.deleteByProfile(profile)
                queries.deleteById(profile)
            }
        }
        compose.waitUntil(TIMEOUT_MS) { graph.profile.value?.id == adult }
    }

    /** The same for what a backup holds. */
    @Test
    fun aChildTakesNothingBackWithoutItsPin() {
        graph = startWithTheVault()
        showPortal()
        val child = child()
        val backups = checkNotNull(checkNotNull(graph.householdVault).backups)
        val pass = runBlocking { (graph.pin(child).attempt(checkNotNull(Pin.of(CODE))) as PinAttempt.Right).pass }
        runBlocking { backups.restores(null).files() }
        use("Léa")
        runBlocking {
            val refused = backups.restores(null)
            for ((at, way) in listOf<suspend () -> Any?>({ refused.files() }, { refused.read("nothing", "") }, { refused.keep() }).withIndex()) assertTrue("way $at", runCatching { way() }.isFailure)
            backups.restores(pass).files()
        }
    }

    /** Of the profile of an adult nothing is asked: the vault stays, without its words. */
    @Test
    fun anAdultWhoComesBackToTheAppFindsTheVaultWithoutItsWords() {
        graph = startWithTheVault()
        showPortal()
        toTheAccounts()
        downTo(ENTRY)
        press(Remote.OK)
        awaitFocus(SHOW)
        showTheWords()
        leaveAndComeBack()
        awaitFocus(SHOW)
        assertFalse(isThere(FIRST_WORD))
        assertTrue(isHidden())
    }

    /** The long one leaves every other screen at once. */
    @Test
    fun aLongBackAsksBeforeTheWordsAreLost() {
        graph = startWithTheVault()
        showPortal()
        toTheAccounts()
        downTo(ENTRY)
        press(Remote.OK)
        awaitFocus(SHOW)
        showTheWords()

        // On the question too: it is not an answer.
        repeat(2) {
            holdBack()
            compose.waitUntil(TIMEOUT_MS) { isThere(QUESTION) }
            awaitFocus("Continuer")
            awaitNoDialog()
            assertTrue(isHidden())
        }
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { isThere(FIRST_WORD) }

        holdBack()
        awaitFocus("Continuer")
        press(Remote.RIGHT)
        awaitFocus("Arrêter")
        press(Remote.OK)
        awaitFocus(SHOW)
        assertTrue(isThere("ne valent plus rien"))
        assertFalse(isFinishing())
        back()
        awaitGone(SHOW)
        awaitFocus(ENTRY)
    }

    private fun showTheWords() {
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { isThere(FIRST_WORD) }
    }

    private fun has(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private companion object {
        const val ADULTS = "2468"
        const val FIRST_WORD = "Mot 1 sur 24"
        const val QUESTION = "Arrêter la création du coffre"
        const val SECTION = "Profils et sources"
        const val ENTRY = "Coffre"
        const val READS_OF_A_RIGHT_PIN = 3
        const val SHOW = "Créer un coffre"
        const val JOIN = "Rejoindre mon coffre"
        const val DEVICES = "Appareils"
        const val ADD = "Ajouter un appareil"
        const val HOW = "Comment l’autre appareil rejoint-il le coffre ?"
        const val CHOOSE = "Choisir un dossier"
        const val TAKE_BACK = "Reprendre une sauvegarde"
    }
}
