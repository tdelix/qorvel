package io.github.zimbrel.qorvel.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.refresh.RefreshFailure
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.pin_ask
import io.github.zimbrel.qorvel.resources.pin_ok
import io.github.zimbrel.qorvel.resources.source_load
import io.github.zimbrel.qorvel.resources.source_move_title
import io.github.zimbrel.qorvel.resources.sources_last
import io.github.zimbrel.qorvel.resources.sources_move_add
import io.github.zimbrel.qorvel.resources.sources_move_ask
import io.github.zimbrel.qorvel.resources.sources_move_continue
import io.github.zimbrel.qorvel.resources.sources_move_message
import io.github.zimbrel.qorvel.resources.sources_title
import io.github.zimbrel.qorvel.tv.sources.SourceForm
import io.github.zimbrel.qorvel.tv.sources.SourceState
import io.github.zimbrel.qorvel.ui.vault.Hands
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TestRule

/** The address and the account of a saved source changed from its page, and what that page says of its updates. Fictive values only. */
@OptIn(ExperimentalComposeUiApi::class)
class SourceAddressTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val support = TestAppData()
    private val data get() = support.data
    private val loop = SceneLoop()
    private var scene: ImageComposeScene? = null
    private val hands = Hands(loop) { scene!! }
    private val departures = MutableStateFlow(0)

    /** How many times the form was gone to. */
    private var forms = 0

    /** As once the app is open, before there is any source. */
    @BeforeTest
    fun start() {
        data.sourceFlow.start("")
        assertTrue(comes({ Thread.sleep(10) }) { data.sourceFlow.state.value is SourceState.Editing })
    }

    @AfterTest
    fun stop() {
        scene?.close()
        support.close()
    }

    private fun show(content: @Composable () -> Unit) {
        scene?.close()
        scene = ImageComposeScene(400, 1600, density = Density(1f), coroutineContext = loop) { UiAppTheme { CompositionLocalProvider(LocalDepartures provides departures) { content() } } }
    }

    private fun add(entry: SourceEntry, name: String): String = runBlocking { entry.resolve().let { data.sources.await().add(name, it.addresses.single(), it.secrets) } }

    private fun panel() = add(SourceEntry.Xtream("http://panel.example.invalid:8080", "fictive-user", "fictive-password"), "Panel")

    private fun list() = add(SourceEntry.M3u("http://list.example.invalid/a.m3u"), "Salon")

    private fun open(source: String? = null, guide: String? = null) = show { SourcesScreenAt(data.sourceManager, data.sourceFlow, { forms++ }, Modifier, null, source, null, guide) }

    private fun Hands.form(): SourceForm {
        fun now() = (data.sourceFlow.state.value as? SourceState.Editing)?.form
        assertTrue(comes({ frames(1) }) { now() != null })
        return now()!!
    }

    /** What is kept of the channels follows their numbers: with another provider, it may fall on others. */
    @Test
    fun anotherAddressSaysWhatItDoesToWhatIsKeptAndOffersToAddASourceInstead() = hands.run {
        val id = panel()
        open(id)
        until(Res.string.source_move_title)
        touch(Res.string.source_move_title)
        until(Res.string.sources_move_ask, "⁨Panel⁩")
        until(Res.string.sources_move_message)
        assertEquals(0, forms)
        touch(Res.string.sources_move_continue)
        assertEquals(1, forms)
        form().let { assertEquals(id to true, it.renewed?.id to it.isMoved) }

        open(id)
        until(Res.string.source_move_title)
        touch(Res.string.source_move_title)
        until(Res.string.sources_move_add)
        touch(Res.string.sources_move_add)
        assertEquals(2, forms)
        assertTrue(comes({ frames(1) }) { (data.sourceFlow.state.value as? SourceState.Editing)?.form?.renewed == null })
        assertNull(form().renewed, "a new source, not the one that was open")
    }

    /** There is nothing to change but that address. */
    @Test
    fun thatOfAListIsAskedForAtOnce() = hands.run {
        val id = list()
        open(id)
        until(Res.string.source_move_title)
        touch(Res.string.source_move_title)
        assertEquals(1, forms)
        assertFalse(shows(Res.string.sources_move_message))
        form().let { assertEquals(id to false, it.renewed?.id to it.isMoved) }
    }

    private fun Hands.givePin() {
        until(Res.string.pin_ask)
        fill("1379")
        touch(Res.string.pin_ok)
    }

    /** The PIN counts until the app is left: whoever comes back may be the child. */
    @Test
    fun aChildGivesItsPinBeforeTheAddressAndOnceTheAppWasLeft() = hands.run {
        val viewers = data.viewers
        runBlocking {
            data.database.await()
            viewers.current.first { it != null }
            panel()
            assertTrue(viewers.source.create("Child", Pin.of("1379")!!, null).await().isMade)
            assertTrue(viewers.use(viewers.all.first { all -> all.any { it.isChild } }.single { it.isChild }.id).await())
        }
        show { if (viewers.current.collectAsState().value != null) AppRootAt(data, Modifier, AppPage.PEOPLE, offersProfiles = true) }
        fun toTheAddress() {
            until(Res.string.sources_title)
            touch(nodes().map { it.says() }.first { said(Res.string.sources_title) in it })
            givePin()
            until("Panel")
            touch(nodes().map { it.says() }.first { "Panel" in it })
            until(Res.string.source_move_title)
            touch(Res.string.source_move_title)
            until(Res.string.sources_move_message)
        }
        toTheAddress()
        departures.value++
        frames()
        assertFalse(shows(Res.string.sources_move_message))
        toTheAddress()
        touch(Res.string.sources_move_continue)
        until(Res.string.source_load)
        departures.value++
        until(Res.string.pin_ask)
        assertFalse(shows(Res.string.source_load), "nor is the form of the account left open")
    }

    private fun day(at: Instant) = UiFormats().run { "${date(at)} ${time(at)}" }

    /** A provider that answers that nothing changed was asked all the same. */
    @Test
    fun theLastTimeItWasAskedIsSaidNotTheLastThatBroughtSomething() = hands.run {
        val id = panel()
        val received = Instant.parse("2026-12-28T10:00:00Z")
        val asked = received + 30.hours
        runBlocking { data.database.await() }.sourceQueries.run {
            updateRefreshedAt(received.toEpochMilliseconds(), id)
            updateCheckedAt(asked.toEpochMilliseconds(), id)
        }
        open(id)
        until(Res.string.sources_last, day(asked))
    }

    /** One that failed brought nothing: it is no update. */
    @Test
    fun aGuideSaysTheLastTimeItWasAskedUnlessThatFailed() = hands.run {
        panel()
        val received = Instant.parse("2026-12-28T10:00:00Z")
        val asked = received + 30.hours
        val guide = runBlocking { data.guides.await().add("http://guide.example.invalid/g.xml") }
        val queries = runBlocking { data.database.await() }.epgSourceQueries
        queries.updateRefreshed(received.toEpochMilliseconds(), guide)
        queries.updateFailed(asked.toEpochMilliseconds(), 0, null, guide)
        open(guide = guide)
        until(Res.string.sources_last, day(asked))
        queries.updateFailed(asked.toEpochMilliseconds(), 1, RefreshFailure.ANSWER, guide)
        until(Res.string.sources_last, day(received))
    }
}
