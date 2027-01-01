package io.github.zimbrel.qorvel.desktop

import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PictureOutput
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/** Who watches, asked as the window opens and as it is shown again after a long absence. Over simulated engines and a fictive panel. */
class DesktopWhoWatchesTest {
    private val provider = MovieProvider()
    private val engines = CopyOnWriteArrayList<FakePlaybackEngine<PictureOutput>>()
    private val window = WindowOnScene({ FakePlaybackEngine<PictureOutput>().also { engines += it } })
    private val session get() = window.session
    private val viewers get() = session.data.viewers

    @AfterTest
    fun stop() {
        window.close()
        provider.close()
    }

    private fun plays(since: Int) = engines.size > since && engines.last().state.value == PlaybackState.Playing

    private fun asks() = window.onUi { window.shows(QUESTION) }

    /** The first launch, which has one profile alone, then [others], and whether it is to be asked. */
    private fun watch(isAsked: Boolean, others: Map<String, Pin?> = mapOf("Kim" to null)) {
        window.launch(provider.source)
        window.waitFor("a channel plays") { plays(0) }
        runBlocking {
            others.forEach { (name, pin) -> assertTrue(viewers.source.create(name, pin, null).await().isMade) }
            if (isAsked) assertEquals(SettingEnd.DONE, session.askWhoWatches(true, null).await())
        }
    }

    private fun relaunch() {
        window.quit()
        window.launch()
    }

    private fun assertNothingOpened(before: Int) {
        window.moment()
        assertEquals(before, engines.size, "nothing plays behind the question")
        assertNull(session.playing.live.session)
        assertFalse(session.inFront.value, "a provider may be asked")
    }

    private fun away(time: Duration, leave: (Boolean) -> Unit = { session.inFront(!it) }) {
        window.onUi { leave(true) }
        window.ahead += time
        window.onUi { leave(false) }
    }

    @Test
    fun nothingPlaysNorIsAskedOfAProviderUntilItIsAnswered() {
        watch(isAsked = true)
        assertFalse(asks(), "from the next launch")
        val before = engines.size
        relaunch()
        window.waitFor("the question") { window.shows(QUESTION) && window.shows("Kim") }
        assertNothingOpened(before)
        window.capture("who-1280")
        window.click("Kim")
        window.waitFor("it plays for the one who answered") { plays(before) && viewers.current.value?.profile?.name == "Kim" }
        assertFalse(asks())
    }

    @Test
    fun itIsAskedOfNobodyUnlessItIsChosen() {
        watch(isAsked = false)
        val before = engines.size
        relaunch()
        window.waitFor("it plays") { plays(before) }
        assertFalse(asks())
        val since = engines.size
        away(60.minutes)
        window.waitFor("it plays again") { plays(since) }
        assertFalse(asks())
    }

    @Test
    fun itIsNotAskedAboutASingleProfile() {
        watch(isAsked = true, others = emptyMap())
        val before = engines.size
        relaunch()
        window.waitFor("it plays") { plays(before) }
        assertFalse(asks())
    }

    @Test
    fun itIsAskedAgainAfterFiveMinutesMinimisedAndNotBefore() {
        watch(isAsked = true)
        var before = engines.size
        away(4.minutes)
        window.waitFor("it plays again") { plays(before) }
        assertFalse(asks())
        before = engines.size
        away(5.minutes)
        window.waitFor("the question") { window.shows(QUESTION) }
        assertNothingOpened(before)
        // Minimised without an answer, for a moment: it is still the one to answer.
        away(1.minutes)
        window.waitFor("the question, still") { window.shows(QUESTION) }
        assertNothingOpened(before)
        window.click(FIRST)
        window.waitFor("it plays for the same one") { plays(before) }
        assertFalse(asks())
    }

    @Test
    fun aComputerThatSleptForLongAsksToo() {
        watch(isAsked = true)
        val before = engines.size
        away(5.minutes, leave = { session.asleep(it) })
        window.waitFor("the question") { window.shows(QUESTION) }
        assertNothingOpened(before)
    }

    /** Tim, a child, watches; the window opens on the question, and the profile of the adult is chosen: the PIN of Tim is asked for. */
    private fun askForThePin() {
        watch(isAsked = true, others = mapOf("Tim" to Pin.of("1379")))
        watchAsTheChild()
        relaunch()
        window.waitFor("the question") { window.shows(QUESTION) }
        window.click(FIRST)
        window.waitFor("the PIN is asked for") { window.typed() != null }
    }

    private fun watchAsTheChild(): String {
        val child = runBlocking { viewers.all.first { it.size == 2 }.single { it.isChild }.id.also { assertTrue(viewers.use(it).await()) } }
        window.waitFor("the child watches") { viewers.current.value?.profile?.isChild == true }
        return child
    }

    /** Whoever shows the window again may be somebody else. */
    @Test
    fun aPinThatIsBeingTypedIsGoneOnceTheWindowIsMinimisedOrTheComputerSleeps() {
        askForThePin()
        listOf<(Boolean) -> Unit>({ session.inFront(!it) }, { session.asleep(it) }).forEach { leave ->
            window.type("137")
            away(1.minutes, leave)
            window.waitFor("the sheet goes") { window.typed() == null && window.shows(QUESTION) }
            window.click(FIRST)
            window.waitFor("the PIN is asked for anew") { window.typed() == "" }
        }
    }

    @Test
    fun aPinFoundRightAsTheWindowIsMinimisedOpensNothing() {
        askForThePin()
        val before = engines.size
        window.type("1379")
        window.click("Valider") { session.inFront(false) }
        window.moment()
        window.onUi { session.inFront(true) }
        assertNothingOpened(before)
        assertEquals(true, viewers.current.value?.profile?.isChild)
        window.waitFor("the question, still") { window.shows(QUESTION) && window.typed() == null }
    }

    /** As the merge of what another device says leaves the database. */
    private fun deletedElsewhere(child: String) = runBlocking {
        session.data.database.await().let { database ->
            database.transaction {
                database.historyQueries.deleteByProfile(child)
                database.effectiveListQueries.deleteByProfile(child)
                database.deviceSettingQueries.replace("profile_in_use", "@choose", Clock.System.now().toEpochMilliseconds())
                database.profileQueries.deleteById(child)
            }
        }
    }

    private fun assertAnsweredByTheAdult(before: Int) {
        window.waitFor("why it is asked") { window.shows(GONE) }
        assertNothingOpened(before)
        window.click(FIRST)
        window.waitFor("it plays for the one who answered") { plays(before) && viewers.current.value?.profile?.isChild == false }
        assertFalse(window.onUi { window.shows(QUESTION) || window.shows(GONE) })
    }

    @Test
    fun aProfileDeletedElsewhereDuringTheQuestionIsToldOfAndTheAnswerLiftsIt() {
        watch(isAsked = true, others = mapOf("Tim" to Pin.of("1379")))
        val child = watchAsTheChild()
        relaunch()
        window.waitFor("the question") { window.shows(QUESTION) }
        val before = engines.size
        deletedElsewhere(child)
        assertAnsweredByTheAdult(before)
    }

    /** Nobody chose to be asked, and one profile is left. */
    @Test
    fun aProfileDeletedElsewhereBeforeTheWindowOpensIsToldOfAndTheAnswerLiftsIt() {
        watch(isAsked = false, others = mapOf("Tim" to Pin.of("1379")))
        deletedElsewhere(watchAsTheChild())
        window.waitFor("nobody is left") { viewers.nobody.value != null }
        val before = engines.size
        relaunch()
        assertAnsweredByTheAdult(before)
    }

    @Test
    fun fromAChildsProfileTheSettingAsksForItsPin() {
        watch(isAsked = false, others = mapOf("Tim" to Pin.of("1379")))
        runBlocking { assertTrue(viewers.use(viewers.all.first { it.size == 2 }.single { it.isChild }.id).await()) }
        window.waitFor("the child watches") { viewers.current.value?.profile?.isChild == true }
        assertEquals(SettingEnd.LOCKED, runBlocking { session.askWhoWatches(true, null).await() })
        window.click("Réglages")
        window.click("Profils et sources")
        window.click(SETTING)
        window.waitFor("its PIN is asked for") { window.shows("Code PIN de ce profil") }
        assertEquals(false, session.asksWhoWatches.value)
        window.type("1379")
        window.click("Valider")
        window.waitFor("it is on") { session.asksWhoWatches.value == true }
    }

    private companion object {
        const val QUESTION = "Qui regarde ?"
        const val GONE = "Ce profil a été supprimé depuis un autre appareil."
        const val SETTING = "Demander qui regarde"
        const val FIRST = "Profil principal"
    }
}
