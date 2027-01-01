package io.github.zimbrel.qorvel.core.profile

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.device.SearchHistoryStore
import io.github.zimbrel.qorvel.core.movies.TitleSort
import io.github.zimbrel.qorvel.core.movies.TitleSortStore
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.FixedClock
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

@OptIn(ExperimentalCoroutinesApi::class)
class ProfileStoreTest {

    private val driver = inMemoryDriver()
    private val database = createDatabase(driver)
    private val clock = SettableClock()
    private var ids = 0
    private val store = ProfileStore(database, clock, newId = { "profile-${++ids}" })

    @AfterTest
    fun closeDriver() = driver.close()

    private fun profiles() = database.profileQueries.selectAll().executeAsList()

    @Test
    fun firstLaunchCreatesOneDefaultProfile() {
        store.ensureDefault()

        val profile = profiles().single()
        assertEquals(DEFAULT_PROFILE_NAME, profile.name)
        assertFalse(profile.is_child)
        assertEquals(null to null, database.profileQueries.selectPin(profile.id) { hash, salt, _, _ -> hash to salt }.executeAsOne())
        assertEquals(FIXED_INSTANT.toEpochMilliseconds(), profile.created_at)
        assertEquals(FIXED_INSTANT.toEpochMilliseconds(), profile.updated_at)
    }

    @Test
    fun secondLaunchAddsNoDuplicate() {
        store.ensureDefault()
        val first = profiles().single().id

        store.ensureDefault()

        assertEquals(listOf(first), profiles().map { it.id })
    }

    @Test
    fun existingProfileIsKept() {
        database.profileQueries.insertIfEmpty("restored", "Restored", 1L, 1L)

        store.ensureDefault()

        assertEquals(listOf("restored"), profiles().map { it.id })
    }

    @Test
    fun storedDefaultNameIsAKeyNotFrenchText() {
        store.ensureDefault()

        assertNotEquals("Principal", profiles().single().name)
        assertEquals("@default", DEFAULT_PROFILE_NAME)
    }

    @Test
    fun theCurrentProfileIsTheOldestAndFollowsTheSystemLanguageAtFirst() {
        insert("younger", createdAt = 2L)
        insert("oldest", createdAt = 1L)

        assertEquals(ViewerProfile("oldest", "oldest", uiLanguage = null), store.current())
    }

    @Test
    fun theInterfaceLanguageIsStoredOnItsProfileAlone() {
        insert("oldest", createdAt = 1L)
        insert("younger", createdAt = 2L)

        store.setUiLanguage("oldest", "de")

        assertEquals("de", store.current().uiLanguage)
        val (oldest, younger) = profiles()
        assertEquals(FIXED_INSTANT.toEpochMilliseconds(), oldest.updated_at)
        assertNull(younger.ui_language)
        assertEquals(2L, younger.updated_at)

        store.setUiLanguage("oldest", null)

        assertNull(store.current().uiLanguage)
    }

    @Test
    fun theColoursAreStoredOnTheirProfileAlone() {
        insert("oldest", createdAt = 1L)
        insert("younger", createdAt = 2L)

        store.setColors("oldest", accent = "#5b7cfa", background = "ink")

        assertEquals("#5b7cfa" to "ink", store.current().let { it.accent to it.background })
        assertEquals(null to null, store.all().last().let { it.accent to it.background })
        val (oldest, younger) = profiles()
        assertEquals(FIXED_INSTANT.toEpochMilliseconds(), oldest.updated_at)
        assertEquals(2L, younger.updated_at)

        store.setColors("oldest", accent = null, background = null)

        assertEquals(null to null, store.current().let { it.accent to it.background })
    }

    @Test
    fun theLanguagesOfTheTracksAreStoredInOrderOnTheirProfileAlone() {
        insert("oldest", createdAt = 1L)
        insert("younger", createdAt = 2L)

        store.setTrackLanguages("oldest", audio = listOf("nl-BE", "fr"), subtitles = listOf("de"))

        assertEquals(listOf("nl-BE", "fr"), store.current().audioLanguages)
        assertEquals(listOf("de"), store.current().subtitleLanguages)
        val (oldest, younger) = profiles()
        assertEquals(FIXED_INSTANT.toEpochMilliseconds(), oldest.updated_at)
        assertNull(younger.audio_languages)
        assertNull(younger.subtitle_languages)
        assertEquals(2L, younger.updated_at)
        // The texts of the guides are kept in them too.
        assertEquals(setOf("es", "nl-BE", "fr", "de"), store.languages(device = listOf("es")))
    }

    @Test
    fun noLanguageWantedIsNotTheLanguagesOfTheSystem() {
        insert("oldest", createdAt = 1L)

        store.setTrackLanguages("oldest", audio = listOf("nl"), subtitles = emptyList())
        assertEquals(emptyList(), store.current().subtitleLanguages)

        store.setTrackLanguages("oldest", audio = null, subtitles = null)
        assertNull(store.current().audioLanguages)
        assertNull(store.current().subtitleLanguages)
    }

    @Test
    fun aNewProfileComesAfterTheOthersWithNothingOfTheirs() {
        store.ensureDefault()
        store.setUiLanguage("profile-1", "de")
        store.setTrackLanguages("profile-1", audio = listOf("nl"), subtitles = emptyList())
        clock.instant += 1.minutes

        assertEquals("profile-2", store.create("  Léa "))

        assertEquals(ViewerProfile("profile-2", "Léa", uiLanguage = null), store.all().last())
        assertEquals(listOf("profile-1", "profile-2"), store.all().map { it.id })
        assertEquals("profile-1", store.current().id)
        assertEquals(setOf(clock.instant.toEpochMilliseconds()), profiles().last().run { setOf(created_at, updated_at) })
    }

    @Test
    fun aProfileIsRenamedAlone() {
        store.ensureDefault()
        store.create("Léa")
        clock.instant += 1.minutes

        store.rename("profile-1", " Salon ")

        assertEquals(listOf("Salon", "Léa"), store.all().map { it.name })
        assertEquals(listOf(clock.instant, FIXED_INSTANT).map { it.toEpochMilliseconds() }, profiles().map { it.updated_at })
    }

    @Test
    fun aProfileHasAName() {
        store.ensureDefault()

        assertFailsWith<IllegalArgumentException> { store.create(" ") }
        assertFailsWith<IllegalArgumentException> { store.rename("profile-1", "") }

        assertEquals(listOf(DEFAULT_PROFILE_NAME), store.all().map { it.name })
    }

    @Test
    fun theProfileChosenIsTheOneInUseAfterARestartToo() {
        insert("oldest", createdAt = 1L)
        insert("younger", createdAt = 2L)

        assertEquals(ProfileChange.DONE, store.use("younger"))

        assertEquals("younger", ProfileStore(database, FixedClock(FIXED_INSTANT)).current().id)
        // Choosing one is no change of it.
        assertEquals(listOf(1L, 2L), profiles().map { it.updated_at })
        assertEquals(ProfileChange.DONE, store.use("oldest"))
        assertEquals("oldest", store.current().id)
    }

    @Test
    fun aProfileThatIsGoneIsNotInUse() {
        insert("oldest", createdAt = 1L)
        insert("younger", createdAt = 2L)
        store.use("younger")

        assertEquals(ProfileChange.GONE, store.use("gone"))
        assertEquals("younger", store.current().id)

        driver.execute(null, "DELETE FROM profile WHERE id = 'younger'", 0)
        assertEquals("oldest", store.current().id)
    }

    /** From a child's profile, no other is reached, made or renamed without its PIN. */
    @Test
    fun aChildsProfileIsLeftWithItsPinAlone() {
        store.ensureDefault()
        val child = assertNotNull(store.createChild(" Léa ", PinSecret(ByteArray(32) { 1 }, ByteArray(16) { 2 })))
        assertEquals(ViewerProfile("profile-2", "Léa", uiLanguage = null, isChild = true, hasPin = true), store.all().last())
        assertEquals(1.toByte(), database.profileQueries.selectPin(child).executeAsOne().pin_hash!!.first())
        // Entering it is free.
        assertEquals(ProfileChange.DONE, store.use(child))

        for (pass in listOf(null, PinPass("profile-1"))) {
            assertEquals(ProfileChange.LOCKED, store.use("profile-1", pass))
            assertNull(store.create("Other", pass))
            assertNull(store.createChild("Other", PinSecret(ByteArray(32), ByteArray(16)), pass))
            for (id in listOf("profile-1", child)) assertEquals(ProfileChange.LOCKED, store.rename(id, "Other", pass))
        }
        assertEquals(listOf(DEFAULT_PROFILE_NAME, "Léa"), store.all().map { it.name })
        assertEquals(child, store.current().id)
        assertEquals(ProfileChange.DONE, store.use(child), "it is the one in use already")

        val pass = PinPass(child)
        assertEquals(ProfileChange.DONE, store.rename(child, "Zoé", pass))
        assertEquals(ProfileChange.GONE, store.rename("nobody", "Zoé", pass))
        assertNotNull(store.create("Other", pass))
        assertEquals(ProfileChange.DONE, store.use("profile-1", pass))
        assertNotNull(store.create("From a profile of no child"))
    }

    /** Without a PIN, what is above the cap could never be watched, and anyone could make the first one. */
    @Test
    fun aCapIsForAProfileWithAPinAndLeftWithItAlone() {
        store.ensureDefault()
        val child = assertNotNull(store.createChild("Léa", PinSecret(ByteArray(32) { 1 }, ByteArray(16) { 2 })))
        clock.instant += 1.minutes

        assertEquals(ProfileChange.NO_PIN, store.setRatingCap("profile-1", 12))
        assertEquals(ProfileChange.GONE, store.setRatingCap("nobody", 12))
        assertEquals(ProfileChange.DONE, store.setRatingCap(child, 12))
        assertEquals(listOf(null, 12), store.all().map { it.ratingCap })
        assertEquals(listOf(FIXED_INSTANT, clock.instant).map { it.toEpochMilliseconds() }, profiles().map { it.updated_at })

        store.use(child)
        for (pass in listOf(null, PinPass("profile-1"))) for (id in listOf("profile-1", child)) assertEquals(ProfileChange.LOCKED, store.setRatingCap(id, null, pass))
        assertEquals(12, store.current().ratingCap)
        assertEquals(ProfileChange.DONE, store.setRatingCap(child, null, PinPass(child)))
        assertNull(store.current().ratingCap)
    }

    /** A cap holds on the profile of an adult too: whoever is in front of it may not be the one it is for. */
    @Test
    fun theCapOfTheProfileInUseIsChangedWithItsPin() {
        insert("oldest", createdAt = 1L)
        insert("younger", createdAt = 2L)
        database.profileQueries.setPin(byteArrayOf(1), byteArrayOf(2), 1L, "oldest")

        assertEquals(ProfileChange.DONE, store.setRatingCap("oldest", 16))
        for (cap in listOf(18, null)) assertEquals(ProfileChange.LOCKED, store.setRatingCap("oldest", cap))
        assertEquals(ProfileChange.DONE, store.setRatingCap("oldest", 18, PinPass("oldest")))
        assertEquals(18, store.current().ratingCap)

        store.use("younger")
        assertEquals(ProfileChange.DONE, store.setRatingCap("oldest", null), "from another profile, as its name")
    }

    @Test
    fun aProfileIsDeletedButTheLast() {
        insert("oldest", createdAt = 1L)
        assertEquals(ProfileChange.LAST, store.delete("oldest"))
        insert("younger", createdAt = 2L)
        assertEquals(ProfileChange.GONE, store.delete("nobody"))

        store.use("younger")
        val sorts = TitleSortStore(DeviceSettingStore(database, clock))
        for (id in listOf("oldest", "younger")) TitleKind.entries.forEach { sorts.save(id, it, TitleSort.BY_NAME) }
        val searches = SearchHistoryStore(DeviceSettingStore(database, clock))
        for (id in listOf("oldest", "younger")) searches.add(id, "rugby", showsAdults = id == "younger")
        assertEquals(ProfileChange.DONE, store.delete("younger"))
        assertEquals(listOf("movies_sort:oldest", "search_history:oldest", "series_sort:oldest"), database.deviceSettingQueries.selectBetween("movies_sort:", "t").executeAsList().map { it.key })
        assertEquals(listOf("oldest"), store.all().map { it.id })
        assertEquals("oldest", store.current().id)
        assertNull(database.deviceSettingQueries.selectByKey("profile_in_use").executeAsOneOrNull())
        assertEquals(ProfileChange.LAST, store.delete("oldest"))
    }

    /** From the one in use or from another: what it locks is not to be had by starting it again. */
    @Test
    fun aChildsProfileIsDeletedWithItsPinAlone() {
        store.ensureDefault()
        val (child, other) = listOf("Léa", "Zoé").map { assertNotNull(store.createChild(it, PinSecret(ByteArray(32) { 1 }, ByteArray(16) { 2 }))) }

        assertEquals(ProfileChange.LOCKED, store.delete(child))
        assertEquals(ProfileChange.LOCKED, store.delete(child, PinPass("profile-1"), PinPass(other)))
        store.use(other)
        assertEquals(ProfileChange.LOCKED, store.delete("profile-1"), "the one in use is a child's")
        assertEquals(ProfileChange.LOCKED, store.delete("profile-1", PinPass("profile-1")))
        assertEquals(ProfileChange.LOCKED, store.delete(child, PinPass(child)))
        assertEquals(ProfileChange.LOCKED, store.delete(child, PinPass(other)))
        assertEquals(3, store.all().size)

        assertEquals(ProfileChange.DONE, store.delete(child, PinPass(other), PinPass(child)))
        assertEquals(ProfileChange.DONE, store.delete(other, PinPass(other)))
        assertEquals(listOf("profile-1"), store.all().map { it.id })
    }

    /** An adult's with a PIN as a child's, the one in use too; a child's profile alone would leave nobody to look after it. */
    @Test
    fun anAdultsPinIsAskedForAndOneAdultIsLeft() {
        store.ensureDefault()
        val other = assertNotNull(store.create("Other"))
        val child = assertNotNull(store.createChild("Léa", PinSecret(ByteArray(32) { 1 }, ByteArray(16) { 2 })))
        listOf("profile-1", other).forEach { database.profileQueries.setPin(ByteArray(32) { 1 }, ByteArray(16) { 2 }, 1L, it) }

        listOf(other, "profile-1").forEach { inUse ->
            store.use(inUse)
            assertEquals(ProfileChange.LOCKED, store.delete(other), "from $inUse")
            assertEquals(ProfileChange.LOCKED, store.delete(other, PinPass("profile-1"), PinPass(child)))
        }
        assertEquals(ProfileChange.DONE, store.delete(other, PinPass(other)))

        assertEquals(ProfileChange.LAST, store.delete("profile-1", PinPass("profile-1")), "the child's is still there")
        assertEquals(listOf("profile-1", child), store.all().map { it.id })
    }

    /** Whoever forgot a PIN is given another one from the profile of an adult. */
    @Test
    fun aNewPinIsGivenFromAnAdultsProfileWithItsOwnPin() {
        insert("oldest", createdAt = 1)
        val child = assertNotNull(store.createChild("Small", secret(1)))
        val other = assertNotNull(store.create("Other"))

        // The one in use has none yet.
        assertEquals(ProfileChange.DONE, store.setPin(child, secret(2)))
        assertEquals(ProfileChange.DONE, store.setPin(other, secret(3)))
        assertEquals(ProfileChange.GONE, store.setPin("nobody", secret(3)))
        assertEquals(listOf(null, 2, 3), listOf("oldest", child, other).map(::pinOf))

        // Its first one, once another adult has one.
        for (pass in listOf(null, PinPass(child))) assertEquals(ProfileChange.LOCKED, store.setPin("oldest", secret(4), pass))
        assertEquals(ProfileChange.DONE, store.setPin("oldest", secret(4), PinPass(other)))
        for (id in listOf("oldest", child, other)) for (pass in listOf(null, PinPass(if (id == child) other else child))) {
            assertEquals(ProfileChange.LOCKED, store.setPin(id, secret(5), pass), id)
        }
        assertEquals(listOf(4, 2, 3), listOf("oldest", child, other).map(::pinOf))
        for (id in listOf(child, other, "oldest")) assertEquals(ProfileChange.DONE, store.setPin(id, secret(6), PinPass("oldest")))
        assertEquals(listOf(6, 6, 6), listOf("oldest", child, other).map(::pinOf))
        for (id in listOf("oldest", other)) assertEquals(ProfileChange.DONE, store.setPin(id, secret(7), PinPass(other)), "$id, by the other one")
    }

    /** Its tries start again, and its wait is over. */
    @Test
    fun aNewPinForgetsTheWrongTries() {
        insert("oldest", createdAt = 1)
        val child = assertNotNull(store.createChild("Small", secret(1)))
        database.profileQueries.setPinTries(7, 60_000, child)
        assertEquals(ProfileChange.DONE, store.setPin(child, secret(2)))
        assertEquals(0L to null, database.profileQueries.selectPin(child) { _, _, failures, until -> failures to until }.executeAsOne())
    }

    @Test
    fun fromAChildsProfileItsOwnPinAloneIsChangedAndWithIt() {
        insert("oldest", createdAt = 1)
        val child = assertNotNull(store.createChild("Small", secret(1)))
        val sister = assertNotNull(store.createChild("Sister", secret(1)))
        store.use(child)

        assertEquals(ProfileChange.LOCKED, store.setPin(child, secret(2)))
        assertEquals(ProfileChange.DONE, store.setPin(child, secret(2), PinPass(child)))
        for (id in listOf("oldest", sister)) for (pass in listOf(null, PinPass(child), PinPass(id))) {
            assertEquals(ProfileChange.LOCKED, store.setPin(id, secret(3), pass), id)
        }
        assertEquals(listOf(null, 2, 1), listOf("oldest", child, sister).map(::pinOf))
    }

    /** What it locks would be so for good, or not at all. */
    @Test
    fun aPinIsTakenAwayWithItAndWhereNothingNeedsIt() {
        insert("oldest", createdAt = 1)
        val child = assertNotNull(store.createChild("Small", secret(1)))
        val other = assertNotNull(store.create("Other"))
        store.setPin(other, secret(2))
        store.setPin("oldest", secret(3), PinPass(other))
        store.setRatingCap(other, 12)

        assertEquals(ProfileChange.GONE, store.clearPin("nobody", PinPass("nobody")))
        assertEquals(ProfileChange.NEEDED, store.clearPin(child, PinPass(child)))
        assertEquals(ProfileChange.NEEDED, store.clearPin(other, PinPass(other)))
        store.setRatingCap(other, null)
        for (pass in listOf(null, PinPass("oldest"))) assertEquals(ProfileChange.LOCKED, store.clearPin(other, pass))
        store.use(child)
        assertEquals(ProfileChange.LOCKED, store.clearPin(other, PinPass(other)))
        store.use("oldest", PinPass(child))
        assertEquals(ProfileChange.DONE, store.clearPin(other, PinPass(other)))
        assertEquals(listOf(3, 1, null), listOf("oldest", child, other).map(::pinOf))
        assertFalse(store.all().first { it.id == other }.hasPin)
    }

    /** The PIN of the child's may be forgotten: that of the adult's says as well that no child leaves it. */
    @Test
    fun aChildsProfileIsLeftForAnAdultsWithThePinOfThatOneToo() {
        insert("oldest", createdAt = 1)
        val child = assertNotNull(store.createChild("Small", secret(1)))
        val sister = assertNotNull(store.createChild("Sister", secret(1)))
        val parent = assertNotNull(store.create("Parent"))
        store.setPin(parent, secret(2))
        store.use(child)

        // Without a PIN, and another child's.
        assertEquals(ProfileChange.LOCKED, store.use("oldest", PinPass("oldest")))
        assertEquals(ProfileChange.LOCKED, store.use(sister, PinPass(sister)))
        assertEquals(ProfileChange.LOCKED, store.use("oldest", PinPass(parent)))
        // It opens nothing else.
        assertNull(store.create("New", PinPass(parent)))
        assertNull(store.createChild("New", secret(3), PinPass(parent)))
        assertEquals(ProfileChange.LOCKED, store.rename(child, "New", PinPass(parent)))
        assertEquals(ProfileChange.LOCKED, store.setRatingCap(child, 12, PinPass(parent)))
        assertEquals(ProfileChange.LOCKED, store.delete(child, PinPass(parent)))
        assertEquals(ProfileChange.LOCKED, store.delete(parent, PinPass(parent)))
        for (id in listOf(child, parent)) assertEquals(ProfileChange.LOCKED, store.setPin(id, secret(3), PinPass(parent)))
        assertEquals(child, store.current().id)

        assertEquals(ProfileChange.DONE, store.use(parent, PinPass(parent)))
        assertEquals(parent, store.current().id)
        assertEquals(ProfileChange.DONE, store.setPin(child, secret(3), PinPass(parent)))
        assertEquals(3, pinOf(child))
    }

    private fun secret(of: Int) = PinSecret(byteArrayOf(of.toByte()), ByteArray(16))

    private fun pinOf(id: String): Int? = database.profileQueries.selectPin(id) { hash, _, _, _ -> hash?.single()?.toInt() ?: -1 }.executeAsOne().takeIf { it >= 0 }

    @Test
    fun theProfilesAreFollowed() = runTest {
        store.ensureDefault()
        val seen = mutableListOf<List<String>>()
        backgroundScope.launch { store.follow().collect { all -> seen += all.map { it.name } } }
        runCurrent()
        store.create("Léa")
        runCurrent()
        store.rename("profile-2", "Zoé")
        runCurrent()
        // Not a change of the profiles.
        database.profileQueries.setPinTries(1, null, "profile-2")
        runCurrent()

        assertEquals(listOf(listOf(DEFAULT_PROFILE_NAME), listOf(DEFAULT_PROFILE_NAME, "Léa"), listOf(DEFAULT_PROFILE_NAME, "Zoé")), seen)
    }

    private fun insert(id: String, createdAt: Long) {
        driver.execute(null, "INSERT INTO profile (id, name, created_at, updated_at) VALUES ('$id', '$id', $createdAt, $createdAt)", 0)
    }
}
