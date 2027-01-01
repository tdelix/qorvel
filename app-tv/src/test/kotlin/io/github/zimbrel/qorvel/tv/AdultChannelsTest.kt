package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.performTextReplacement
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.search.SearchQuery
import io.github.zimbrel.qorvel.tv.channels.CHANNEL_LIST_TAG
import io.github.zimbrel.qorvel.tv.live.INSET_PLACEHOLDER_TAG
import io.github.zimbrel.qorvel.tv.live.INSET_TAG
import io.github.zimbrel.qorvel.tv.profiles.PIN_FIELD_TAG
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** The adult channels with the remote alone, over the whole app: hidden until the PIN of the profile, and again once it is left. Fictive values only. */
class AdultChannelsTest : ProfilesAppTest() {

    private fun assertHidden() = compose.onNode(hasText(ADULT)).assertDoesNotExist()

    private fun showAdults(profile: String = "Profil principal", buttons: Int = 3) {
        openProfiles(profile)
        repeat(buttons) { press(Remote.DOWN) }
        awaitFocus(SHOW)
        press(Remote.OK)
    }

    private fun createPin() {
        await("Créer le code PIN de ce profil")
        pin(CODE)
        pin(CODE, field = 1)
    }

    @Test
    fun theyShowOnceTheProfileHasAPinAndThatItIsGiven() {
        graph = app.start()
        showPortal("Delta", ADULT, "Epsilon")
        await("Epsilon")
        assertHidden()

        showAdults()
        createPin()
        awaitNoDialog()
        await(ADULT)
        awaitCursor("Delta")
        assertNull("it has one already", runBlocking { graph.createPin(inUse(), Pin.of("0000")!!).await() })

        // Hidden again without it, and asked for from then on.
        openProfiles("Profil principal")
        repeat(3) { press(Remote.DOWN) }
        awaitFocus("Masquer les chaînes adultes")
        press(Remote.OK)
        awaitNoDialog()
        await("Epsilon")
        assertHidden()
        showAdults()
        awaitPin()
        pin("0000")
        await("Ce n’est pas le bon code.")
        assertNull(graph.adults.value)
        pin(CODE)
        awaitNoDialog()
        await(ADULT)
    }

    @Test
    fun theyHideAgainOnceTheAppIsLeftEvenTheOneThatPlays() {
        graph = app.start()
        showPortal("Delta", ADULT, "Epsilon")
        showAdults()
        createPin()
        await(ADULT)
        awaitCursor("Delta")
        press(Remote.DOWN)
        awaitCursor(ADULT)
        watchFullScreen { press(Remote.OK) }
        // It has the screen to itself.
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasTestTag(CHANNEL_LIST_TAG)).fetchSemanticsNodes().isEmpty() }
        compose.onNode(hasTestTag(INSET_TAG)).assertDoesNotExist()

        leaveAndComeBack()

        awaitCursor("Delta")
        await("Epsilon")
        assertHidden()
        assertNull(graph.adults.value)
        // Nothing plays in the window.
        compose.onNode(hasTestTag(INSET_PLACEHOLDER_TAG)).assertExists()
    }

    /** Short away, the screens that remake themselves without the adult channels open where the others were. */
    @Test
    fun aShortAbsenceLeavesTheListAndTheChannelInTheWindowWhereTheyWere() {
        graph = app.start()
        showPortal("Delta", ADULT, "Epsilon")
        showAdults()
        createPin()
        await(ADULT)
        awaitCursor("Delta")
        repeat(2) { press(Remote.DOWN) }
        awaitCursor("Epsilon")
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasTestTag(INSET_TAG)).fetchSemanticsNodes().isNotEmpty() }

        leaveAndComeBack()

        awaitCursor("Epsilon")
        assertHidden()
        assertNull(graph.adults.value)
        compose.onNode(hasTestTag(INSET_TAG)).assertExists()
    }

    /** The PIN may be found right once the app is left already. */
    @Test
    fun whatOpensThemWhileTheAppIsAwayDoesNotOutliveIt() {
        graph = app.start()
        showPortal("Delta", ADULT, "Epsilon")
        val pass = runBlocking { graph.createPin(inUse(), Pin.of(CODE)!!).await() }
        leaveAndComeBack { graph.showAdults(assertNotNullAnd(pass)) }
        await("Epsilon")
        assertNull(graph.adults.value)
        assertHidden()
    }

    /** Whoever comes back would only have to press OK. */
    @Test
    fun aPinLeftInItsFieldGoesWithTheApp() {
        graph = app.start()
        showPortal("Delta", ADULT, "Epsilon")
        showAdults()
        await("Créer le code PIN de ce profil")
        pin(CODE)
        leaveAndComeBack()
        compose.onNode(hasTestTag(PIN_FIELD_TAG)).assertDoesNotExist()

        runBlocking { assertNotNull(graph.createPin(inUse(), Pin.of(CODE)!!).await()) }
        awaitFocus(SHOW)
        // Opened again, for the window to know of the PIN that was not made in it.
        repeat(3) { press(Remote.UP) }
        awaitFocus("Profil principal")
        press(Remote.OK)
        awaitNoDialog()
        awaitFocus("Profil principal")
        press(Remote.OK)
        manage()
        awaitFocus("Profil principal")
        repeat(3) { press(Remote.DOWN) }
        awaitFocus(SHOW)
        press(Remote.OK)
        awaitPin()
        compose.onNode(hasTestTag(PIN_FIELD_TAG)).performTextReplacement(CODE)
        leaveAndComeBack()
        compose.onNode(hasTestTag(PIN_FIELD_TAG)).assertDoesNotExist()
        assertNull(graph.adults.value)
    }

    /** What was looked for with them tells as much as they do: it hides with them, as the app is left. */
    @Test
    fun aSearchDoneWhileTheyShowHidesWithThem() {
        graph = app.start()
        showPortal("Delta", ADULT, "Epsilon")
        val profile = inUse()
        graph.searchHistory(profile).add("evening")
        val pass = assertNotNullAnd(runBlocking { graph.createPin(profile, Pin.of(CODE)!!).await() })
        graph.showAdults(pass)
        graph.searchHistory(profile).add("secret")
        fun kept(count: Int) = runBlocking { withTimeout(TIMEOUT_MS) { graph.searchHistory(profile).recent.first { it.size == count } } }
        assertEquals(listOf("secret", "evening"), kept(2))
        leaveAndComeBack()
        assertNull(graph.adults.value)
        assertEquals(listOf("evening"), runBlocking { graph.searchHistory(profile).recent.first() })
        assertEquals("nor to another profile", emptyList<String>(), runBlocking { graph.searchHistory("other").recent.first() })
    }

    @Test
    fun aChangeOfProfileThatFailsHidesThemToo() {
        graph = app.start()
        showPortal("Delta", ADULT, "Epsilon")
        showAdults()
        createPin()
        await(ADULT)

        assertFalse(runBlocking { graph.useProfile("gone").await() })
        assertNull(graph.adults.value)
        await("Epsilon")
        assertHidden()
    }

    @Test
    fun theyHideAgainOnceTheProfileIsLeftAndShowInNoOther() {
        graph = app.start()
        showPortal("Delta", ADULT, "Epsilon")
        val main = inUse()
        create("Zoé")
        showAdults(buttons = 4)
        createPin()
        await(ADULT)

        use("Zoé")
        await("Epsilon")
        assertHidden()
        runBlocking { graph.useProfile(main).await() }
        compose.waitUntil(TIMEOUT_MS) { graph.profile.value?.id == main }
        awaitCursor("Delta")
        assertNull(graph.adults.value)
        assertHidden()
    }

    @Test
    fun aChildIsNotOfferedThem() {
        graph = app.start()
        showPortal("Delta", ADULT, "Epsilon")
        val child = child()
        use("Léa")
        openProfiles("Léa")
        compose.onNode(hasText("Ajouter un profil enfant")).assertExists()
        compose.onNode(hasText(SHOW)).assertDoesNotExist()

        // Whatever the screen does, its PIN shows none.
        val right = runBlocking { graph.pin(child).attempt(Pin.of(CODE)!!) } as PinAttempt.Right
        compose.runOnIdle { graph.showAdults(right.pass) }
        awaitNoDialog()
        await("Epsilon")
        assertHidden()
    }

    /** In a group that has one, a child zaps round the others alone. */
    @Test
    @OptIn(ExperimentalTestApi::class)
    fun aChildZapsRoundAGroupWithoutThem() {
        graph = app.start()
        showPortal("Delta", ADULT, "Epsilon")
        child()
        use("Léa")
        awaitCursor("Delta")
        press(Remote.OK)
        for (name in listOf("Epsilon", "Delta", "Epsilon")) {
            compose.onNode(isFocused()).performKeyInput { pressKey(Key.ChannelUp) }
            compose.waitForIdle()
            await(name)
            assertHidden()
        }
    }

    @Test
    fun theyAreReachedFromAListThatHasNothingElse() {
        graph = app.start()
        showPortal(ADULT, first = "")
        assertHidden()
        press(Remote.LEFT, Remote.UP)
        awaitFocus("Profil principal")
        press(Remote.OK)
        manage()
        repeat(3) { press(Remote.DOWN) }
        awaitFocus(SHOW)
        press(Remote.OK)
        createPin()
        await(ADULT)
    }

    @Test
    fun theirProgrammesAndWhatIsHiddenOfThemAreToldWithThePinAlone() {
        val now = OffsetDateTime.now(ZoneOffset.UTC)
        fun programme(channel: String) =
            """<programme start="${now.plusMinutes(10).format(XMLTV)}" stop="${now.plusMinutes(60).format(XMLTV)}" channel="$channel"><title>Film $channel</title></programme>"""
        app.answer(
            "/list.m3u",
            "#EXTM3U url-tvg=\"${app.address("/guide.xml")}\"\n#EXTINF:-1 tvg-id=\"one\",Delta\n${app.address("/d.ts")}\n#EXTINF:-1 tvg-id=\"two\",$ADULT\n${app.address("/x.ts")}\n",
        )
        app.answer("/guide.xml", """<tv><channel id="one"/><channel id="two"/>${programme("one")}${programme("two")}</tv>""")
        graph = app.start()
        show(app.address("/list.m3u"))
        awaitCursor("Delta")
        suspend fun found() = graph.foundProgrammes(SearchQuery.of("film")!!, "fr", 10).coming.map { it.title }
        compose.waitUntil(TIMEOUT_MS) { runBlocking { found() } == listOf("Film one") }

        runBlocking {
            val profile = inUse()
            val adult = graph.effectiveLists.await().delivered(Channel(graph.sources.await().all().single().id, adultKey()))!!
            of(profile).hide(adult)
            assertEquals(emptyList<String?>(), graph.organizer.hidden.first().map { it.name })
            graph.showAdults(assertNotNullAnd(graph.createPin(profile, Pin.of(CODE)!!).await()))
            assertEquals(listOf<String?>(ADULT), graph.organizer.hidden.first().map { it.name })
            of(profile).show(adult.item)
        }
        compose.waitUntil(TIMEOUT_MS) { runBlocking { found() }.toSet() == setOf("Film one", "Film two") }
    }

    private suspend fun adultKey() = graph.channels.await().names(graph.sources.await().all().single().id).single { it.name == ADULT }.key

    private fun <T : Any> assertNotNullAnd(value: T?): T = value.also { assertNotNull(it) }!!

    private companion object {
        const val ADULT = "XXX Zeta"
        const val SHOW = "Afficher les chaînes adultes"
        val XMLTV: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMddHHmmss Z")
    }
}
