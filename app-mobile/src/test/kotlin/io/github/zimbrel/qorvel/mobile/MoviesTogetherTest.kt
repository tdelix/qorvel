package io.github.zimbrel.qorvel.mobile

import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.media3.common.text.Cue
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.device.RenderSetting
import io.github.zimbrel.qorvel.core.device.StartScreen
import io.github.zimbrel.qorvel.core.overlay.DEVICE_NAME
import io.github.zimbrel.qorvel.core.overlay.ResumeTarget
import io.github.zimbrel.qorvel.core.overlay.STOPPED_AT
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.tv.SUBTITLES_TAG
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.player.StreamGate
import io.github.zimbrel.qorvel.tv.player.TrackKind
import io.github.zimbrel.qorvel.tv.player.VideoSize
import io.github.zimbrel.qorvel.tv.player.media3.Media3Subtitles
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.work.PlaybackPriority
import io.github.zimbrel.qorvel.ui.OnceClosed
import io.github.zimbrel.qorvel.ui.movies.MovieScreenState
import io.github.zimbrel.qorvel.ui.movies.posterGate
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

/** The movies through the screens of the app, with a channel that played before them, over a fictive panel. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w360dp-h740dp", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class MoviesTogetherTest : OpenedAppTest() {
    private val asked = CopyOnWriteArrayList<String>()

    /** What played as the list of the channels was asked for, each time. */
    private val besideTheList = CopyOnWriteArrayList<Boolean>()

    /** What the provider answers of a movie, null for a failure, and what it waits for before. */
    @Volatile
    private var told: String? = """{"info":{"plot":"A fictive story.","duration_secs":7200}}"""

    @Volatile
    private var gate = CountDownLatch(0)

    /** More movies than a screen has room for, where a test has use for them. */
    @Volatile
    private var others = ""

    @After
    fun letGo() = gate.countDown()

    override suspend fun SourceRegistry.addList(): String {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val action = request.url.queryParameter("action") ?: "user"
                asked += action
                if (action == "get_live_streams") besideTheList += application.engines.any { it.state.value == PlaybackState.Playing }
                if (action == "get_vod_info") {
                    gate.await(30, TimeUnit.SECONDS)
                    return told?.let { MockResponse(body = it) } ?: MockResponse(code = 500)
                }
                return MockResponse(
                    body = when (action) {
                        "user" -> """{"user_info":{"auth":1,"status":"Active"},"server_info":{}}"""
                        "get_live_categories" -> """[{"category_id":"1","category_name":"News"}]"""
                        "get_live_streams" -> """[{"stream_id":7,"name":"Gamma","category_id":"1"}]"""
                        "get_vod_categories" -> """[{"category_id":"21","category_name":"Action"},{"category_id":"22","category_name":"XXX"}]"""
                        "get_vod_streams" -> """[{"stream_id":2001,"name":"Alpha Road","category_id":"21","container_extension":"mkv"},{"stream_id":2002,"name":"Night","category_id":"22","container_extension":"mkv"}$others]"""
                        else -> "[]"
                    },
                )
            }
        }
        server.start()
        val panel = SourceEntry.Xtream(server.url("/").toString(), "fictive-user", "fictive-word").resolve()
        return add("Panel", panel.addresses.single(), panel.secrets)
    }

    private fun click(text: String) {
        compose.onNode(hasText(text) and hasClickAction()).performClick()
        compose.waitForIdle()
    }

    private fun shows(text: String) = words().any { text in it }

    private fun toTheMovies() {
        awaitInTheMenu("Movies")
        goTo("Movies")
        waitFor("the catalogue") { shows("Alpha Road") }
    }

    private fun openTheMovie() {
        toTheMovies()
        click("Alpha Road")
        waitFor("its sheet") { shows("A fictive story.") }
        click("Play")
        waitFor("it plays") { graph.movie.session != null && engine.state.value == PlaybackState.Playing }
        engine.durationMs = 7_200_000
        engine.isSeekable = true
    }

    private fun openTheSheet() {
        watch()
        toTheMovies()
        click("Alpha Road")
        waitFor("its details are asked for") { "get_vod_info" in asked }
    }

    /** Where the movie was stopped, as it is kept. */
    private fun kept(): Long? = runBlocking { graph.data.movieData.shownTo(checkNotNull(graph.data.viewers.current.value)).begun.first().singleOrNull()?.resume?.positionMs }

    private fun goesOnTo(positionMs: Long) {
        engine.positionMs = positionMs
        // The place is read every second.
        repeat(4) { moment() }
    }

    @Test
    fun theChannelStopsForTheMoviesAndOneStreamAloneIsOpen() {
        watch()
        val channel = engine
        assertFalse(asked.any { "vod" in it })
        openTheMovie()
        assertEquals("the channel is over", PlaybackState.Idle, channel.state.value)
        assertNull(graph.live.session)
        assertEquals(1, application.engines.count { it.state.value != PlaybackState.Idle })
        assertTrue(checkNotNull(engine.item).url.endsWith("/2001.mkv"))
        assertEquals("one request for the sheet", 1, asked.count { it == "get_vod_info" })
        assertFalse("not the adult ones", shows("Night"))

        val movie = engine
        click("Back to the channel")
        waitFor("the channel plays") { graph.live.session != null && engine !== movie && engine.state.value == PlaybackState.Playing }
        assertNull(graph.movie.session)
        assertEquals(1, application.engines.count { it.state.value != PlaybackState.Idle })
    }

    private fun assertNothingPlays(engines: Int) {
        repeat(3) { moment() }
        assertNull(graph.live.session)
        assertEquals("nothing opens", engines, application.engines.size)
        assertFalse("no bar of a channel: ${words()}", shows("Back to the channel"))
        assertFalse("nor the small window", opensByItself)
    }

    /** Nor once the app was left meanwhile, nor by Back, which gives the movies again; the TV does. */
    @Test
    fun theSettingsAndTheSearchOpenedFromTheMoviesPlayNothingUntilTheTvIsGoneBackTo() {
        watch()
        toTheMovies()
        waitFor("the channel is over") { graph.live.session == null }
        val engines = application.engines.size
        goTo("Settings")
        assertNothingPlays(engines)
        controller.pause().stop().restart().resume()
        assertNothingPlays(engines)
        back()
        waitFor("the movies again") { shows("Alpha Road") }
        assertNull(graph.live.session)
        assertEquals(engines, application.engines.size)
        goTo("Search")
        assertNothingPlays(engines)
        goTo("Settings")
        goTo("TV")
        waitFor("the channel plays") { application.engines.size > engines && engine.state.value == PlaybackState.Playing }
    }

    @Test
    fun aChannelPlaysOnUnderTheSettingsOpenedFromTheTvAndBackGivesIt() {
        watch()
        val its = engine
        goTo("Settings")
        assertTrue(shows("Back to the channel"))
        moment()
        assertEquals(PlaybackState.Playing, its.state.value)
        back()
        moment()
        assertTrue("the same stream", engine === its && its.preparations == 1 && graph.live.session != null)
    }

    /** Chosen while the channel plays, whose stream keeps its own. */
    @Test
    fun aMovieIsOpenedAtTheLevelChosenBeforeIt() {
        watch()
        val before = graph.streamLevel
        assertTrue("$before", before != null && before != RenderLevel.STANDARD)
        assertEquals(SettingEnd.DONE, runBlocking { graph.data.chooseRendering(RenderSetting.STANDARD).await() })
        moment()
        assertEquals(before, graph.streamLevel)
        openTheMovie()
        assertEquals(RenderLevel.STANDARD, graph.streamLevel)
    }

    @Test
    fun leftForAnotherAppOrWithTheScreenOffItGoesOnFromWhereItWas() {
        watch()
        openTheMovie()
        goesOnTo(600_000)
        controller.pause().stop()
        assertTrue(application.engines.all { it.state.value == PlaybackState.Idle })
        waitFor("it is written") { kept() == 600_000L }
        val engines = application.engines.size
        controller.restart().resume()
        waitFor("it plays again") { application.engines.size > engines && engine.state.value == PlaybackState.Playing }
        assertEquals(600_000L, engine.item?.startMs)
        assertNotNull(graph.movie.session)
    }

    /** Behind another app for long enough for the app to open anew. */
    private fun awayForLong() {
        controller.pause().stop()
        ShadowSystemClock.advanceBy(5, TimeUnit.MINUTES)
        controller.restart().resume()
        compose.waitForIdle()
    }

    @Test
    fun leftForTheScreenChosenAtStartAMovieKeepsWhereItWas() {
        assertEquals(SettingEnd.DONE, runBlocking { graph.data.chooseStartScreen(StartScreen.LIST).await() })
        open()
        openTheMovie()
        goesOnTo(660_000)
        awayForLong()
        waitFor("the list") { shows("Unknown country") }
        repeat(3) { moment() }
        assertNull(graph.movie.session)
        assertEquals(660_000L, kept())
        goTo("Movies")
        waitFor("from there") { shows("Resume at 11:00") }
    }

    @Test
    fun aMovieGoesOnAfterAWhileWhereTheAppOpensWhereItWasLeft() {
        assertEquals(SettingEnd.DONE, runBlocking { graph.data.chooseStartScreen(StartScreen.WHERE_I_WAS).await() })
        watch()
        openTheMovie()
        goesOnTo(600_000)
        val engines = application.engines.size
        awayForLong()
        waitFor("it plays again") { graph.movie.session != null && application.engines.size > engines && engine.state.value == PlaybackState.Playing }
        assertEquals(600_000L, engine.item?.startMs)
    }

    /** The network is slow: the movie is open already, and a wait too short to be read is not told. */
    @Test
    fun aMovieThatWaitsSaysSoOnceItLasts() {
        watch()
        openTheMovie()
        engine.buffer()
        moment()
        assertFalse("${words()}", shows("Loading…") || shows("Opening"))
        repeat(12) { passes() }
        waitFor("it says so") { shows("Loading…") }
        assertFalse("${words()}", shows("Opening"))
        engine.play()
        waitFor("it plays") { !shows("Loading…") }
    }

    @Test
    fun aMovieSaysWhenItEndsOnceItsLengthIsKnown() {
        watch()
        openTheMovie()
        waitFor("its end") { shows("Ends at ") }
        engine.durationMs = null
        waitFor("no length") { !shows("Ends at ") }
    }

    @Test
    fun theSmallWindowWritesWhereItIsAndGoesOnWithTheOneStream() {
        watch()
        openTheMovie()
        waitFor("the window may open") { opensByItself }
        val its = engine
        engine.positionMs = 900_000
        goSmall()
        waitFor("it is written") { kept() == 900_000L }
        assertEquals("the picture alone", emptyList<String>(), words())
        assertEquals("nothing but the pause", listOf("Pause"), system.said?.actions?.map { it.title })
        touch("Pause")
        waitFor("paused") { its.state.value == PlaybackState.Paused }
        comeBack()
        assertTrue(engine === its && its.preparations == 1)
        its.play()
        goSmall()
        its.end()
        waitFor("over, the window closes") { graph.movie.session == null && activity.isFinishing }
    }

    @Test
    fun turnedItIsWrittenAndFillsTheWindowOnTheSameStream() {
        watch()
        openTheMovie()
        val its = engine
        val view = surface()
        engine.positionMs = 1_200_000
        engine.offerVideoSize(VideoSize(768, 576))
        RuntimeEnvironment.setQualifiers("w740dp-h360dp-land")
        controller.configurationChange()
        waitFor("it is written") { kept() == 1_200_000L }
        assertFalse("the menu is away: ${words()}", shows("Settings"))
        assertSame("the same picture", view, surface())
        assertEquals("from the top of the window to its bottom", 0 to activity.window.decorView.height, pictureHeights())
        assertTrue(engine === its && its.preparations == 1 && its.state.value == PlaybackState.Playing)
    }

    private fun way(name: String) = compose.onNode(hasContentDescription(name) and hasClickAction())

    /** By the button of a channel, on the sheet as over the whole picture, whose controls go away under the question. */
    @Test
    fun itsTracksAreChosenAndItGoesOnWhereItIs() {
        val (french, english) = listOf("fr", "en").map { PlaybackTrack("audio:$it", TrackKind.AUDIO, it, null) }
        val dutch = PlaybackTrack("subtitle:nl", TrackKind.SUBTITLE, "nl", null)
        watch()
        openTheMovie()
        val its = engine
        its.offerTracks(listOf(french))
        compose.waitForIdle()
        way("Audio track").assertDoesNotExist()
        its.offerTracks(listOf(french, english, dutch))
        its.positionMs = 1_200_000
        compose.waitForIdle()
        way(BOTH).performClick()
        click("English")
        assertEquals(english, its.playing.value[TrackKind.AUDIO])
        assertFalse(isAsked("Off"))
        RuntimeEnvironment.setQualifiers("w740dp-h360dp-land")
        controller.configurationChange()
        waitFor("its controls") { shows("Pause") }
        way(BOTH).performClick()
        graph.movie.session!!.showControls(false)
        compose.waitForIdle()
        click("Dutch")
        assertEquals(mapOf(TrackKind.AUDIO to english, TrackKind.SUBTITLE to dutch), its.playing.value)
        assertTrue(engine === its && its.preparations == 1 && its.state.value == PlaybackState.Playing)
        assertEquals(1_200_000L to emptyList<Long>(), its.positionMs to its.seeks)
    }

    /** The languages of the profile are for the movies too, whose subtitles keep above the controls over the whole picture. */
    @Test
    fun itsSubtitlesKeepAboveItsControlsInTheLanguagesChosen() {
        assertTrue(runBlocking { graph.data.chooseAudio("nl").await() && graph.data.chooseSubtitles(listOf("fr")).await() })
        watch()
        openTheMovie()
        assertEquals(listOf("nl") to listOf("fr"), engine.preferredAudioLanguages to engine.preferredSubtitleLanguages)
        engine.offerVideoSize(VideoSize(768, 576))
        RuntimeEnvironment.setQualifiers("w740dp-h360dp-land")
        controller.configurationChange()
        engine.subtitle(Media3Subtitles(listOf(Cue.Builder().setText("Good evening").build())))
        waitFor("its controls") { shows("Pause") }
        val controls = compose.onNode(hasContentDescription("Pause") and hasClickAction()).getUnclippedBoundsInRoot().top
        val bottom = compose.onNodeWithTag(SUBTITLES_TAG).getUnclippedBoundsInRoot().bottom
        assertTrue("$bottom above $controls", bottom <= controls)
        assertTrue(runBlocking { graph.data.chooseAudio("de").await() })
        waitFor("another language as it plays") { engine.preferredAudioLanguages == listOf("de") }
        assertEquals("one stream", 1, engine.preparations)
    }

    @Test
    fun backLeavesTheMovieThenItsSheetThenTheMovies() {
        watch()
        openTheMovie()
        goesOnTo(600_000)
        back()
        assertNull(graph.movie.session)
        waitFor("its place") { shows("Resume") && shows("10:00") }
        back()
        waitFor("begun") { shows("Alpha Road") && shows("Action") }
        back()
        waitFor("the channel") { graph.live.session != null && engine.state.value == PlaybackState.Playing }
    }

    /** Opens the sheet of a movie far down among those the search found. */
    private fun openOneFound() {
        others = (10..49).joinToString("") { """,{"stream_id":${2100 + it},"name":"Beta Road $it","category_id":"21","container_extension":"mkv"}""" }
        watch()
        toTheMovies()
        goTo("Search")
        waitFor("the search") { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasSetTextAction()).performTextInput("road")
        waitFor("it is found") { passes(); shows("Beta Road") }
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(FAR))
        compose.waitForIdle()
        assertFalse(shows("Channels"))
        click(FAR)
        waitFor("its sheet") { shows("A fictive story.") }
    }

    private fun isTheSearchAsItWas() = shows(FAR) && !shows("A fictive story.") && compose.onAllNodes(hasSetTextAction() and hasText("road")).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun aMovieFoundLeadsBackToTheSearchWithItsTextAndItsPlace() {
        openOneFound()
        back()
        waitFor("the search as it was") { isTheSearchAsItWas() }
    }

    @Test
    fun aMovieFoundLeadsBackToTheSearchOnceItPlayedAndWasTurned() {
        openOneFound()
        click("Play")
        waitFor("it plays") { graph.movie.session != null && engine.state.value == PlaybackState.Playing }
        RuntimeEnvironment.setQualifiers("w740dp-h360dp-land")
        controller.configurationChange()
        moment()
        back()
        waitFor("its sheet") { graph.movie.session == null && shows("A fictive story.") }
        RuntimeEnvironment.setQualifiers("w360dp-h740dp-port")
        controller.configurationChange()
        waitFor("its sheet, upright") { shows("A fictive story.") }
        back()
        waitFor("the search as it was") { isTheSearchAsItWas() }
        assertEquals(0, application.engines.count { it.state.value != PlaybackState.Idle })
    }

    @Test
    fun aMovieFoundIsOneAsAnyOtherOnceTheViewerCameByTheMenu() {
        openOneFound()
        goTo("Movies")
        waitFor("its sheet still") { shows("A fictive story.") }
        back()
        waitFor("the movies") { shows("Action") }
        assertTrue(compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun aMovieItsProviderTellsNoStoryOfSaysSo() {
        told = """{"info":{"duration_secs":7200}}"""
        openTheSheet()
        waitFor("it is said") { shows(NO_SUMMARY) }
        assertTrue("with what is known: ${words()}", shows("2 h"))
    }

    @Test
    fun nothingIsSaidOfItsStoryWhileItsDetailsAreAwaited() {
        told = """{"info":{"duration_secs":7200}}"""
        gate = CountDownLatch(1)
        openTheSheet()
        repeat(5) { moment() }
        assertTrue("it can be played: ${words()}", shows("Play"))
        assertFalse("${words()}", shows(NO_SUMMARY))
        gate.countDown()
        waitFor("once it is known") { shows(NO_SUMMARY) }
    }

    @Test
    fun nothingIsSaidOfItsStoryWhenItsDetailsFail() {
        told = null
        openTheSheet()
        repeat(5) { moment() }
        assertTrue("it can be played: ${words()}", shows("Play"))
        assertFalse("${words()}", shows(NO_SUMMARY))
    }

    @Test
    fun aMovieThatCannotBePlayedSaysSoAndNotThatTheCatalogueFailed() {
        watch()
        openTheMovie()
        engine.fail(PlaybackError.FORMAT)
        waitFor("it is said") { shows("This movie cannot be played.") }
        assertFalse("${words()}", shows("could not be loaded"))
        assertEquals("nothing moves it any more", emptyList<String>(), MOVES.filter { it in words() } + words().filter { "2:00:00" in it })
        assertTrue("the way back: ${words()}", "Back" in words())
        click("Try again")
        waitFor("it plays") { engine.state.value == PlaybackState.Playing && (MOVES - "Play").all { it in words() } }
    }

    /** The whole window has no bar to go back with, but for it. */
    @Test
    fun aMovieThatCannotBePlayedInTheWholeWindowHasItsWayBack() {
        watch()
        openTheMovie()
        RuntimeEnvironment.setQualifiers("w740dp-h360dp-land")
        controller.configurationChange()
        engine.fail(PlaybackError.FORMAT)
        waitFor("it is said") { shows("This movie cannot be played.") && shows("Try again") }
        assertEquals("${words()}", emptyList<String>(), MOVES.filter { it in words() })
        click("Back")
        waitFor("its sheet") { graph.movie.session == null && shows("A fictive story.") }
    }

    /** The channel is stopped at once, and its server may take long to close its connection. */
    @Test
    fun theMoviesAreAskedForOnceTheChannelIsReallyClosed() {
        watch()
        val ticket = graph.data.streamGate.ticket()
        graph.data.streamGate.enter(ticket)
        goTo("Movies")
        repeat(3) { moment() }
        assertFalse("beside the channel: $asked", asked.any { "vod" in it })
        assertFalse(shows("could not be loaded"))

        waitFor("it is said") { shows("could not be loaded") }
        assertFalse("$asked", asked.any { "vod" in it })
        graph.data.streamGate.leave(ticket)
        click("Try again")
        waitFor("the catalogue") { shows("Alpha Road") }
    }

    @Test
    fun aPosterIsNotAskedForBesideAStreamStillOpen() = runBlocking {
        val gate = StreamGate(longestWait = 300.milliseconds)
        val posters = posterGate(OnceClosed(PlaybackPriority()) { runInterruptible(Dispatchers.IO) { gate.awaitClosed() } })
        val ticket = gate.ticket()
        gate.enter(ticket)
        var downloads = 0
        assertTrue(runCatching { posters.run { downloads++ } }.exceptionOrNull() is StreamGate.StillOpenException)
        assertEquals(0, downloads)
        gate.leave(ticket)
        posters.run { downloads++ }
        assertEquals(1, downloads)
    }

    /** The provider may allow one connection: the movie leaves it to the refresh the viewer asks for. */
    @Test
    fun aRefreshOfItsSourceStopsTheMovieWhichThenGoesOnFromWhereItWas() {
        watch()
        openTheMovie()
        goesOnTo(600_000)
        val its = engine
        graph.data.sourceManager.refreshSource(runBlocking { graph.data.sources.await().all().single().id }, null)
        waitFor("it goes on") { besideTheList.size == 2 && its.preparations == 2 && its.state.value == PlaybackState.Playing }
        assertEquals("nothing plays beside a download", listOf(false, false), besideTheList.toList())
        assertEquals(600_000L, its.item?.startMs)
        assertTrue("the movie is not left", graph.movie.session != null && engine === its)
    }

    @Test
    fun aProfileWithAnAgeCapHasNoMovies() {
        watch()
        assertTrue(shows("Movies"))
        val id = checkNotNull(graph.data.viewers.current.value).profile.id
        val pin = graph.data.viewers.createPin(checkNotNull(Pin.of("1234")))
        waitFor("the PIN") { pin.isCompleted }
        val cap = graph.data.viewers.source.cap(id, 16, null)
        waitFor("the cap") { cap.isCompleted && !shows("Movies") }
    }

    /** Where [profile] stopped its last movie, whatever it is shown of them now. */
    private fun keptOf(profile: String): Long? = runBlocking { graph.data.database.await() }.movieResumeQueries.selectLatest(profile, 1).executeAsOneOrNull()?.position_ms

    /** A child is shown no movie: the one that plays stops where it was, and the TV takes the place of the catalogue. */
    @Test
    fun aMovieStopsOnceTheProfileIsMadeAChildsElsewhere() {
        watch()
        openTheMovie()
        goesOnTo(600_000)
        val movie = engine
        val profile = checkNotNull(graph.data.viewers.current.value).profile.id
        makeItAChildElsewhere()
        waitFor("the channel plays") { graph.movie.session == null && graph.live.session != null && engine !== movie && engine.state.value == PlaybackState.Playing }
        assertEquals("one stream alone", 1, application.engines.count { it.state.value != PlaybackState.Idle })
        waitFor("where it was is written") { keptOf(profile) == 600_000L }
        assertFalse("${words()}", isInTheMenu("Movies") || shows("Alpha Road"))
    }

    @Test
    fun aMovieInTheSmallWindowStopsAndClosesItOnceTheProfileIsMadeAChildsElsewhere() {
        watch()
        openTheMovie()
        waitFor("the window may open") { opensByItself }
        engine.positionMs = 900_000
        val profile = checkNotNull(graph.data.viewers.current.value).profile.id
        goSmall()
        makeItAChildElsewhere()
        waitFor("it closes") { activity.isFinishing }
        assertNull(graph.movie.session)
        assertFalse(graph.movie.isLeft)
        waitFor("where it was is written") { keptOf(profile) == 900_000L }
    }

    /** The stream stopped with the screen, and the window waits for it: lit again, it would show the last channel, over the movies of the adult. */
    @Test
    fun theSmallWindowOfAMovieClosesUnderADarkScreenOnceTheProfileIsMadeAChildsElsewhere() {
        watch()
        openTheMovie()
        waitFor("the window may open") { opensByItself }
        goSmall()
        controller.stop()
        assertTrue("left, to be opened again", graph.movie.session == null && graph.movie.isLeft)
        val engines = application.engines.size
        makeItAChildElsewhere()
        waitFor("it closes") { activity.isFinishing }
        moment()
        assertFalse(graph.movie.isLeft)
        assertNull(graph.live.session)
        assertEquals("nothing opens", engines, application.engines.size)
    }

    /** No movie is left to be opened again under a channel, even one that played before it. */
    @Test
    fun theSmallWindowOfAChannelStaysUnderADarkScreenOnceTheProfileIsMadeAChildsElsewhere() {
        watch()
        openTheMovie()
        val movie = engine
        click("Back to the channel")
        waitFor("the channel plays") { graph.live.session != null && engine !== movie && engine.state.value == PlaybackState.Playing }
        waitFor("it may stay over the other apps") { opensByItself }
        goSmall()
        controller.stop()
        assertFalse(graph.movie.isLeft)
        val engines = application.engines.size
        makeItAChildElsewhere()
        moment()
        assertFalse(activity.isFinishing)
        controller.restart()
        waitFor("it plays again") { application.engines.size > engines && graph.live.session != null && engine.state.value == PlaybackState.Playing }
    }

    /** A child may watch it: its stream is not even asked for again. */
    @Test
    fun aChannelPlaysOnOnceTheProfileIsMadeAChildsElsewhere() {
        watch()
        awaitInTheMenu("Movies")
        val its = engine
        makeItAChildElsewhere()
        waitFor("no movies in the menu") { !isInTheMenu("Movies") }
        moment()
        assertTrue("the same stream", engine === its && its.preparations == 1 && graph.live.session != null)
        assertEquals(PlaybackState.Playing, its.state.value)
    }

    @Test
    fun aChannelInTheSmallWindowPlaysOnThereOnceTheProfileIsMadeAChildsElsewhere() {
        watch()
        waitFor("it may stay over the other apps") { opensByItself }
        val its = engine
        goSmall()
        makeItAChildElsewhere()
        moment()
        assertFalse(activity.isFinishing)
        assertTrue("the same stream", engine === its && its.preparations == 1 && graph.live.session != null)
        comeBack()
        waitFor("no movies in the menu") { graph.live.session != null && !isInTheMenu("Movies") }
    }

    private companion object {
        const val NO_SUMMARY = "This source gives no summary for this movie."
        const val FAR = "Beta Road 37"
        const val BOTH = "Audio track, Subtitles"
        val MOVES = listOf("Go back 10 s", "Go forward 10 s", "Pause", "Play")
    }

    /** As if the device named so had been the one that stopped it where it is kept. */
    private fun toldByAnotherDevice(name: String) = runBlocking {
        val viewer = checkNotNull(graph.data.viewers.current.value)
        val begun = graph.data.movieData.shownTo(viewer).begun.first().single()
        val record = SharedRecord.Resume(viewer.profile.id, ResumeTarget.Movie(begun.movie.sourceId, begun.movie.entry.key)).encode()
        val at = begun.resume.updatedAt
        val fields = graph.data.database.await().overlayFieldQueries
        fields.replace(record, STOPPED_AT, null, at, at, 0, "another-device", null, null)
        fields.replace(record, DEVICE_NAME, name, null, at, 0, "another-device", null, null)
    }

    /** One account: two streams of it would be open at once. */
    @Test
    fun aMovieAnotherDeviceMayBePlayingIsNotOpenedBeforeTheViewerSaysSo() {
        watch()
        openTheMovie()
        goesOnTo(600_000)
        back()
        waitFor("its place") { shows("Resume") && shows("10:00") }
        toldByAnotherDevice("Bedroom")
        moment()
        click("Resume at 10:00")
        waitFor("the question") { graph.movie.session?.state?.value == MovieScreenState.ELSEWHERE }
        assertEquals("no stream", 0, application.engines.count { it.state.value != PlaybackState.Idle })
        assertEquals(0, engine.preparations)
        compose.waitForIdle()
        val command = checkNotNull(system.said).actions.single()
        assertEquals("the small window plays it, and says so", "Play" to R.drawable.small_window_play, command.title to command.icon.resId)
        touch("Play")
        waitFor("it plays") { engine.state.value == PlaybackState.Playing }
        waitFor("the small window pauses it") { system.said?.actions?.single()?.title == "Pause" }
    }

    /** Nothing of it is asked for before; where no vault is offered, there is nobody to hear from. */
    @Test
    fun whatTheOtherDevicesToldIsAwaitedBeforeAMovieOpensWhereAVaultIsOffered() {
        watch()
        for (isOffered in listOf(false, true)) {
            application.offersVault = isOffered
            openOnceKilled()
            graph.inFront(true)
            openTheMovie()
            val first = compose.runOnIdle {
                graph.movie.open(checkNotNull(graph.movie.session).movie, 600_000)
                checkNotNull(graph.movie.session).state.value
            }
            assertEquals(if (isOffered) MovieScreenState.HEARING else MovieScreenState.OPENING, first)
            assertEquals(0, engine.preparations)
            waitFor("it plays") { engine.state.value == PlaybackState.Playing }
            assertEquals(600_000L, engine.item?.startMs)
        }
    }
}
