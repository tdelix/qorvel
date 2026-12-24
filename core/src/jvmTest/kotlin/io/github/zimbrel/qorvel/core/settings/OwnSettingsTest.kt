package io.github.zimbrel.qorvel.core.settings

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.EffectiveListStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.model.GroupMode
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.DeviceSettingHlcStore
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.overlay.OverlayEditor
import io.github.zimbrel.qorvel.core.overlay.issued
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days

/** What a device does with the settings of a profile that it keeps for itself. Fictive values only. */
@OptIn(ExperimentalCoroutinesApi::class)
class OwnSettingsTest {
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private val driver = inMemoryDriver()
    private val database = createDatabase(driver)
    private val clock = SettableClock()
    private val vault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io)
    private val own = OwnSettings(database, clock)
    private val profiles = ProfileStore(database, clock, newId = { ME })
    private val lists = EffectiveListStore(database, vault, io)
    private val layout = OverlayEditor(
        database, vault, HybridLogicalClock("device", clock, FIXED_INSTANT - 1.days, DeviceSettingHlcStore(DeviceSettingStore(database, clock), io)), io,
    ).profile(ME)

    @AfterTest
    fun closeDriver() = driver.close()

    private fun test(body: suspend TestScope.() -> Unit) = testScope.runTest {
        profiles.ensureDefault()
        body()
    }

    private fun row() = database.profileQueries.selectById(ME).executeAsOne()

    private fun openVault() = database.vaultQueries.insert(ByteArray(16), ByteArray(32), ByteArray(32), 1L)

    /** There is nobody to share with before that. */
    @Test
    fun nothingIsToChooseUntilTheDeviceHasAVault() = test {
        val told = mutableListOf<Map<String, Boolean>?>()
        backgroundScope.launch { own.follow(ME).collect { told += it } }
        runCurrent()
        assertEquals(listOf<Map<String, Boolean>?>(null), told)

        openVault()
        runCurrent()
        assertEquals(SHAREABLE.associateWith { false }, told.last())

        own.setOwn(ME, setOf("accent", "background"), isOwn = true)
        runCurrent()
        assertEquals(setOf("accent", "background"), assertNotNull(told.last()).filterValues { it }.keys)

        // The vault is given up: what is kept may still be given back.
        database.vaultQueries.deleteAll()
        runCurrent()
        assertNotNull(told.last())
        own.setOwn(ME, setOf("accent", "background"), isOwn = false)
        runCurrent()
        assertNull(told.last())
    }

    @Test
    fun theProfileShowsWhatTheDeviceKeepsAndTheOthersAreToldNothingOfIt() = test {
        profiles.setUiLanguage(ME, "fr")
        profiles.setColors(ME, "#5b7cfa", "slate")
        profiles.setTrackLanguages(ME, listOf("fr"), listOf("nl"))
        own.setOwn(ME, setOf("ui_language", "accent", "subtitle_languages"), isOwn = true)
        assertEquals("fr", profiles.current().uiLanguage, "the value it had")

        profiles.setUiLanguage(ME, "de")
        profiles.setColors(ME, null, "ink")
        profiles.setTrackLanguages(ME, listOf("es"), emptyList())

        val here = profiles.current()
        assertEquals(listOf("de", null, "ink"), listOf(here.uiLanguage, here.accent, here.background))
        assertEquals(listOf("es") to emptyList(), here.audioLanguages to here.subtitleLanguages)
        assertEquals(listOf("fr", "#5b7cfa", "ink", "es", "nl"), row().run { listOf(ui_language, accent, background, audio_languages, subtitle_languages) })

        // The texts of the guides are kept in what is read here.
        assertEquals(setOf("de", "es"), profiles.languages(device = listOf("it")))

        own.setOwn(ME, setOf("ui_language", "accent", "subtitle_languages"), isOwn = false)
        val shared = profiles.current()
        assertEquals(listOf("fr", "#5b7cfa", "ink"), listOf(shared.uiLanguage, shared.accent, shared.background))
        assertEquals(listOf("nl"), shared.subtitleLanguages)
    }

    @Test
    fun theProfileInUseIsToldAgainWhenAValueOfTheDeviceChanges() = test {
        val languages = mutableListOf<String?>()
        backgroundScope.launch { profiles.follow().collect { languages += it.single().uiLanguage } }
        runCurrent()
        own.setOwn(ME, setOf("ui_language"), isOwn = true)
        profiles.setUiLanguage(ME, "de")
        runCurrent()
        assertEquals("de", languages.last())
        own.setOwn(ME, setOf("ui_language"), isOwn = false)
        runCurrent()
        assertNull(languages.last())
    }

    @Test
    fun theListsGroupAndShowAsTheDeviceKeeps() = test {
        layout.setRanking(ChannelRanking.COUNTRY).issued()
        layout.setGroupMode(GroupMode.PROVIDER).issued()
        val keys = setOf("ranking", "group_mode", "group_variants", "simple_names", "show_numbers")
        own.setOwn(ME, keys, isOwn = true)
        layout.setRanking(ChannelRanking.THEME).issued()
        layout.setGroupMode(GroupMode.GLOBAL).issued()
        layout.setVariantsGrouped(false).issued()
        layout.setNamesSimplified(false).issued()
        layout.setNumbersShown(true).issued()

        val here = layout.layout()
        assertEquals(ChannelRanking.THEME to GroupMode.GLOBAL, here.ranking to here.groupMode)
        assertEquals(listOf(false, false, true), listOf(here.groupsVariants, here.simplifiesNames, here.showsNumbers))
        assertTrue(shownList())

        own.setOwn(ME, keys, isOwn = false)
        val shared = layout.layout()
        assertEquals(ChannelRanking.COUNTRY to GroupMode.PROVIDER, shared.ranking to shared.groupMode)
        assertEquals(listOf(true, true, false), listOf(shared.groupsVariants, shared.simplifiesNames, shared.showsNumbers))
        assertFalse(shownList())
    }

    /** Whether the device has its own is not known until the change is written. */
    @Test
    fun aSettingKeptWhileItIsBeingChangedTakesTheChangeForTheDeviceAlone() = test {
        layout.setRanking(ChannelRanking.COUNTRY).issued()
        val choosing = launch { layout.setRanking(ChannelRanking.THEME).issued() }
        // Between the first reading of the change and its write.
        launch { withContext(io) { own.setOwn(ME, setOf("ranking"), isOwn = true) } }
        choosing.join()

        assertEquals(ChannelRanking.THEME, layout.layout().ranking)
        own.setOwn(ME, setOf("ranking"), isOwn = false)
        assertEquals(ChannelRanking.COUNTRY, layout.layout().ranking, "nothing of it was told to the others")
    }

    /** Whether the list shows the numbers, as those who watch it are told. */
    private suspend fun shownList(): Boolean {
        lists.compute(ME)
        return assertNotNull(lists.read(ME, ListGrouping.PROVIDER)).showsNumbers
    }

    /** One of them is none that a device may have: nothing is kept of the others. */
    @Test
    fun allAreKeptOrNone() = test {
        assertFails { own.setOwn(ME, listOf("accent", "pin_hash"), isOwn = true) }
        assertFalse(database.isOwn(settingTarget("accent", ME)))
    }

    private companion object {
        const val ME = "me"
        val SHAREABLE = listOf(
            "ui_language", "audio_languages", "subtitle_languages", "accent", "background", "ranking", "group_mode", "group_variants", "simple_names", "show_numbers",
        )
    }
}
