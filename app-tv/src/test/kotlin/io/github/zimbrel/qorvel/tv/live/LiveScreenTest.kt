package io.github.zimbrel.qorvel.tv.live

import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.SurfaceHolder
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.classify.RatedProgramme
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectivePlaylist
import io.github.zimbrel.qorvel.core.overlay.PlaylistChannel
import io.github.zimbrel.qorvel.core.remote.Gesture
import io.github.zimbrel.qorvel.core.remote.KeyBinding
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.core.remote.RemoteMapping
import io.github.zimbrel.qorvel.core.sources.stalker.StalkerException
import io.github.zimbrel.qorvel.tv.PLAYER_TAG
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.player.StreamInfo
import io.github.zimbrel.qorvel.tv.player.TrackKind
import io.github.zimbrel.qorvel.tv.player.VideoSize
import io.github.zimbrel.qorvel.tv.profiles.PIN_FIELD_TAG
import io.github.zimbrel.qorvel.tv.channels.withQualities
import io.github.zimbrel.qorvel.tv.logo.Logo
import io.github.zimbrel.qorvel.tv.logo.LogoLoader
import io.github.zimbrel.qorvel.tv.surfaceView
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.language.LocaleFormats
import io.github.zimbrel.qorvel.tv.ui.language.TrackLanguages
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import java.util.Locale
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The live screen under the remote, over a fake engine. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class LiveScreenTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val engines = mutableListOf<FakePlaybackEngine<Surface>>()
    private val engine get() = engines.single()
    private val asked = mutableListOf<String>()

    /** For each address asked, whether nothing played then: the stream before was stopped. */
    private val stoppedWhenAsked = mutableListOf<Boolean>()

    /** The channels whose address was given to the end, past [address]. */
    private val given = mutableListOf<String>()
    private val opened = mutableListOf<String>()
    private val left = mutableListOf<String>()
    private var address: CompletableDeferred<Unit>? = null
    private var refusal: Exception? = null
    private var time = SAMPLE_TIME

    private var guide: (String) -> Flow<OnAir> = { flowOf(OnAir.NOTHING) }

    private val samples = listOf(ListedSample(1, "Alpha", "FR", null), ListedSample(2, "Beta", null, null), ListedSample(203, "Gamma", "LATAM", "sport"))
    private var lists by mutableStateOf(listsOf(samples, favourites = listOf(1, 2, 203)))

    /**
     * The zap goes round the group a channel is chosen in: Alpha, Beta and Gamma are the favourites, in that order. Gamma is alone with
     * a theme, Alpha and Beta have none.
     */
    private var ranking by mutableStateOf(ChannelRanking.THEME)
    private lateinit var wanted: MutableStateFlow<LiveState<Channel>>
    private var inset by mutableStateOf<LiveInset?>(null)
    private val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    private var shown by mutableStateOf(true)

    private val latest = MutableStateFlow(emptyList<Channel>())
    private val watched = mutableListOf<String>()

    private var cap: RatingCap? = null

    /** How many openings the screen says there are, and how many it said. */
    private var openings = 0
    private var openingsSaid = 0
    private val engineChoices = MutableStateFlow(emptyMap<Channel, EngineChoice>())
    private val accepted = mutableListOf<List<Channel>>()
    private var profiles = 0
    private var programmes = 0
    private var logoUrl: (Channel) -> String? = { null }
    private var logos: (suspend () -> LogoLoader)? = null
    private var isReminded by mutableStateOf(false)
    private val languages = MutableStateFlow(TrackLanguages(listOf("fr"), null))

    private val source by lazy {
        LiveSource(
        itemOf = { channel ->
            val key = keyOf(channel)
            asked += key
            stoppedWhenAsked += engines.lastOrNull()?.state?.value.let { it == null || it == PlaybackState.Idle }
            address?.await()
            refusal?.let { throw it }
            given += key
            PlaybackItem("http://stream.invalid/$key")
        },
        onAir = { channel, _ -> guide(keyOf(channel)) },
        clock = object : Clock { override fun now() = time },
        renderLevel = flowOf(RenderLevel.STANDARD),
        logoUrl = { logoUrl(it) },
        logos = logos,
        engine = { FakePlaybackEngine<Surface>().also { engines += it } },
        watched = WatchedChannels(latest) { channel, _ -> if (watched.lastOrNull() != keyOf(channel)) watched += keyOf(channel) },
            trackLanguages = languages,
            cap = cap,
            opening = {
                openings++
                openingsSaid++
                try {
                    awaitCancellation()
                } finally {
                    openings--
                }
            },
            engines = LiveEngines(engineChoices) { line -> accepted += line; engineChoices.value = line.associateWith { EngineChoice.LIBVLC } },
        )
    }

    /** With a key for the last channel, which has none by default. */
    private var mapping by mutableStateOf(RemoteMapping(mapOf(KeyBinding(RemoteContext.LIVE, RemoteKeys.COLOURS.first(), Gesture.SHORT) to RemoteAction.LAST_CHANNEL)))

    private fun keyOf(channel: Channel) = samples.single { it.channel == channel }.name.lowercase()

    private fun favourites() = lists.of(ranking).groups.firstOrNull { it.favourites }?.key

    private fun show(first: String = "alpha", language: String = "fr", group: String? = favourites()) {
        wanted = MutableStateFlow(openLive(samples.single { it.name.lowercase() == first }.channel, group))
        activity.get().setContent {
            InterfaceLanguage(language) {
                QorvelTheme {
                    if (shown) LiveScreen(lists, ranking, wanted, source, onList = { opened += keyOf(wanted.value.channel) }, onLeave = { left += keyOf(wanted.value.channel) }, inset = inset, mapping = mapping, onProfiles = { profiles++ }, onProgramme = { programmes++ }, isReminded = isReminded)
                }
            }
        }
        compose.waitForIdle()
    }

    private fun press(key: Key, then: Key? = null) {
        compose.onNodeWithTag(PLAYER_TAG).performKeyInput {
            pressKey(key)
            then?.let { pressKey(it) }
        }
        compose.waitForIdle()
    }

    @Test
    fun aKeySetForTheBannerServesWhileItShowsAlone() {
        val red = RemoteKeys.COLOURS.first()
        mapping = mapping.with(KeyBinding(RemoteContext.LIVE_OVERLAY, red, Gesture.SHORT), RemoteAction.SWITCH_PROFILE)
        show()
        press(Key(red))
        assertEquals(1, profiles)
        pass(BANNER_MS + 100)
        press(Key(red))
        assertEquals(1, profiles)
    }

    /** The viewer zaps through: the logos of the channels that go by are not asked for. */
    @Test
    fun theLogoOfABannerIsAskedForOnceItsChannelStays() {
        val requests = mutableListOf<String>()
        logoUrl = { "http://logos.invalid/${keyOf(it)}.png" }
        logos = {
            object : LogoLoader {
                override fun cached(logo: Logo, px: Int): ImageBitmap? = null

                override suspend fun load(logo: Logo, px: Int, beforeAsking: suspend () -> Unit): ImageBitmap? {
                    beforeAsking()
                    requests += logo.address.substringAfterLast('/')
                    return null
                }
            }
        }
        show()
        repeat(4) { press(Key.DirectionUp) }
        assertEquals(emptyList<String>(), requests)
        pass(1_000)
        assertEquals(listOf("${keyOf(wanted.value.channel)}.png"), requests)
    }

    /** Past the wait for a second press. */
    private fun pass(ms: Long = 400) {
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    private fun back() {
        press(Key.Back)
        pass()
    }

    private fun assertShown(text: String) = compose.onNode(hasText(text)).assertIsDisplayed()

    private fun assertAbsent(text: String) = compose.onNode(hasText(text)).assertDoesNotExist()

    private val rated = MutableStateFlow(RatedProgramme(SAMPLE_TIME, age = 16, isOnAdultChannel = false))

    private fun typePin(digits: String) {
        compose.onNodeWithTag(PIN_FIELD_TAG).performTextReplacement(digits)
        compose.onNodeWithTag(PIN_FIELD_TAG).performImeAction()
        compose.waitForIdle()
    }

    /** It plays, and nothing of it is there to see yet. */
    @Test
    fun aChannelOpensUntilItsFirstPicture() {
        address = CompletableDeferred()
        show()
        assertEquals(1, openings)
        address?.complete(Unit)
        pass()
        assertEquals(PlaybackState.Playing, engine.state.value)
        assertEquals(1, openings)
        compose.runOnIdle { engine.offerVideoSize(VideoSize(1280, 720)) }
        compose.waitForIdle()
        assertEquals(0, openings)

        press(Key.DirectionUp)
        pass()
        assertEquals(1, openings)
        assertEquals(2, openingsSaid)
    }

    @Test
    fun aRadioOpensUntilItPlays() {
        show()
        assertEquals(1, openings)
        compose.runOnIdle { engine.describe(StreamInfo(hasPicture = false, audioChannels = 2)) }
        compose.waitForIdle()
        assertEquals(0, openings)
    }

    @Test
    fun aChannelThatCannotPlayOpensNoMore() {
        show()
        assertEquals(1, openings)
        compose.runOnIdle { engine.fail(PlaybackError.FORMAT) }
        compose.waitForIdle()
        assertEquals(0, openings)
    }

    /** The channel goes on: nothing is asked for again. */
    @Test
    fun theLanguagesChosenGoToWhatPlays() {
        show()
        assertEquals(listOf("fr") to null, engine.run { preferredAudioLanguages to preferredSubtitleLanguages })
        languages.value = TrackLanguages(listOf("nl"), listOf("de"))
        compose.waitForIdle()
        assertEquals(listOf("nl") to listOf("de"), engine.run { preferredAudioLanguages to preferredSubtitleLanguages })
        languages.value = TrackLanguages(listOf("nl"), emptyList())
        compose.waitForIdle()
        assertEquals(emptyList<String>(), engine.preferredSubtitleLanguages)
        assertEquals(listOf("alpha"), asked)
        assertTrue(engine.playsWhenReady)
    }

    private fun holdOk() {
        compose.onNodeWithTag(PLAYER_TAG).performKeyInput { pressKey(Key.DirectionCenter, pressDurationMillis = 700) }
        compose.waitForIdle()
    }

    private fun isOpen() = compose.onAllNodesWithTag(OPEN_BANNER_TAG).fetchSemanticsNodes().isNotEmpty()

    /** A summary the banner opened in full cuts short offers the sheet of the programme, which says it whole; OK opens it. A short one offers nothing. */
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun aSummaryCutShortOffersTheSheetOfTheProgramme() {
        guide = { flowOf(OnAir("g", programme(-10, 20, "Titre", List(300) { "mot$it" }.joinToString(" ")), emptyList())) }
        show()
        holdOk()
        assertTrue(isOpen())
        compose.onNodeWithTag(DETAILS_LINE_TAG).assertIsDisplayed()
        press(Key.DirectionCenter)
        assertEquals(1, programmes)
        assertFalse(isOpen())
    }

    /** A reminder that comes over the banner opened in full folds it: the reminder covers nothing, and its buttons are all there is. */
    @Test
    fun aReminderComingOverTheBannerOpenedInFullFoldsIt() {
        show()
        holdOk()
        assertTrue(isOpen())
        isReminded = true
        compose.waitForIdle()
        assertFalse(isOpen())
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun aSummaryThatFitsOffersNoSheet() {
        guide = { flowOf(OnAir("g", programme(-10, 20, "Titre", "Un résumé court."), emptyList())) }
        show()
        holdOk()
        assertTrue(isOpen())
        compose.onNodeWithTag(DETAILS_LINE_TAG).assertDoesNotExist()
        press(Key.DirectionCenter)
        assertEquals(0, programmes)
    }

    /** What is read aloud beside what shows: the remote is on the picture, which says nothing. */
    private fun told() = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)).fetchSemanticsNodes()
        .mapNotNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString() }.filter { it.isNotEmpty() }

    /** Not each channel gone by: the one that stays, with what it shows. */
    @Test
    fun aChannelIsReadAloudOnceItStays() {
        guide = { key -> flowOf(OnAir("g", programme(-10, 20, "Titre de $key", null), emptyList())) }
        show()
        repeat(4) {
            press(Key.DirectionUp)
            assertEquals(emptyList<String>(), told())
        }
        pass(1_000)
        val name = samples.single { it.channel == wanted.value.channel }.name
        val said = told().single()
        assertTrue(said, said.contains(name) && said.endsWith(", Titre de ${name.lowercase()}"))
    }

    /** What the guide brings after that is not read by itself: the viewer is listening to the channel. */
    @Test
    fun aChannelIsNotReadAgainWithItsNextProgramme() {
        val programmes = MutableStateFlow(OnAir("g", programme(-10, 20, "Le premier", null), emptyList()))
        guide = { programmes }
        show()
        pass(1_000)
        val said = told()
        assertTrue("$said", said.single().endsWith(", Le premier"))
        programmes.value = OnAir("g", programme(20, 50, "Le suivant", null), emptyList())
        pass(2_000)
        assertEquals(said, told())
    }

    /** A guide that does not answer keeps the name of the channel no longer than a moment. */
    @Test
    fun aChannelWithoutItsGuideIsReadByItsName() {
        guide = { emptyFlow() }
        show()
        pass(2_000)
        assertTrue("${told()}", told().single().endsWith("Alpha"))
    }

    /** The banner opened in full is read as it comes: the channel is not said beside it. */
    @Test
    fun aChannelWhoseBannerIsOpenedAtOnceIsNotReadTwice() {
        guide = { flowOf(OnAir("g", programme(-10, 20, "Titre", null), emptyList())) }
        show()
        press(Key.DirectionCenter)
        assertTrue(isOpen())
        pass(2_000)
        assertTrue("${told()}", told().none { "Alpha" in it })
    }

    /** In the window of another screen, that screen has the word. */
    @Test
    fun aChannelInItsWindowIsNotReadAloud() {
        inset = LiveInset(top = 18.dp, end = 20.dp, width = 360.dp)
        show()
        pass(2_000)
        assertEquals(emptyList<String>(), told())
    }

    private fun showUnderACutSummary() {
        guide = { key ->
            when (key) {
                "alpha" -> flowOf(OnAir("g", programme(-10, 20, "Titre", List(300) { "mot$it" }.joinToString(" ")), emptyList()))
                "beta" -> flowOf(OnAir("g", programme(-10, 20, "Autre titre", "Un résumé court."), emptyList()))
                else -> flowOf(OnAir.NOTHING)
            }
        }
        show()
        holdOk()
        compose.onNodeWithTag(DETAILS_LINE_TAG).assertIsDisplayed()
    }

    private fun assertOffersNoSheet() {
        assertTrue(isOpen())
        compose.onNodeWithTag(DETAILS_LINE_TAG).assertDoesNotExist()
        compose.onNode(hasText("OK : choisir", substring = true)).assertDoesNotExist()
        press(Key.DirectionCenter)
        assertEquals(0, programmes)
    }

    /** A replay has no summary: the sheet that the live before it had to offer is neither said nor under OK. */
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun aReplayAfterASummaryCutShortOffersNoSheet() {
        showUnderACutSummary()
        wanted.value = openReplay(wanted.value.channel, LiveReplay(ReplaySlot(time - 90.minutes, time - 30.minutes), "Film"), wanted.value.group)
        compose.waitForIdle()
        holdOk()
        assertTrue("it has the bar of a movie", !isOpen())
        compose.onNodeWithTag(DETAILS_LINE_TAG).assertDoesNotExist()
        press(Key.DirectionCenter)
        assertEquals(0, programmes)
    }

    /** Nor does a channel whose summary fits, or that has none, the banner staying open as it comes. */
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun anotherChannelUnderTheOpenBannerOffersItsOwnSheetOnly() {
        showUnderACutSummary()
        listOf("beta", "gamma").forEach { name ->
            wanted.value = openLive(samples.single { it.name.lowercase() == name }.channel, wanted.value.group).copy(bannerOpen = true)
            compose.waitForIdle()
            assertOffersNoSheet()
        }
        wanted.value = openLive(samples.first().channel, wanted.value.group).copy(bannerOpen = true)
        compose.waitForIdle()
        compose.onNodeWithTag(DETAILS_LINE_TAG).assertIsDisplayed()
    }

    /** Opened in full by a long OK, the banner folds back by itself after fifteen seconds without a key, each key giving them again. */
    @Test
    fun theBannerOpenedInFullFoldsBackByItselfUnlessAKeyComes() {
        show()
        holdOk()
        assertTrue(isOpen())
        pass(10_000)
        holdOk()
        pass(14_000)
        assertTrue("a key gave it its time again", isOpen())
        pass(1_100)
        assertFalse(isOpen())
        compose.onNodeWithTag(BANNER_TAG).assertIsDisplayed()
        pass(5_100)
        compose.onNodeWithTag(BANNER_TAG).assertDoesNotExist()
    }

    /** The banner that is not opened in full has a line for it: not before it is known to be let, nor while it is locked. */
    @Test
    fun theSummaryOfAProgrammeWaitsForItToBeLet() {
        val known = MutableStateFlow<RatedProgramme?>(null)
        cap = capOf(known.filterNotNull())
        val now = programme(-10, 20, "Titre", "Un résumé court.")
        guide = { flowOf(OnAir("g", now, emptyList())) }
        show()
        assertShown("Titre")
        assertAbsent("Un résumé court.")
        known.value = RatedProgramme(now.start, age = 16, isOnAdultChannel = false)
        compose.waitForIdle()
        assertShown("Programme verrouillé")
        assertShown("Titre")
        assertAbsent("Un résumé court.")
        press(Key.DirectionCenter)
        typePin("4711")
        assertShown("Un résumé court.")
    }

    /** What is blocked says no more of itself: a long OK opens nothing, the qualities of its line neither. OK keeps its PIN. */
    @Test
    fun aLongOkOverAProgrammeBlockedOpensNothing() {
        cap = capOf(rated)
        lists = listsOf(samples, favourites = listOf(1, 2, 203), channels = { withQualities(it, 1) })
        show()
        assertShown("Programme verrouillé")
        holdOk()
        assertFalse(isOpen())
        compose.onNodeWithTag(QUALITIES_TAG).assertDoesNotExist()
        compose.onNodeWithTag(PIN_FIELD_TAG).assertDoesNotExist()
        press(Key.DirectionCenter)
        compose.onNodeWithTag(PIN_FIELD_TAG).assertExists()
        assertEquals(emptyList<String>(), asked)
    }

    /** The panel of its sounds goes with what plays, and does not come back over what is blocked. */
    @Test
    fun aProgrammeBlockedHasNoSoundToChoose() {
        cap = capOf(rated)
        rated.value = RatedProgramme(SAMPLE_TIME, age = 3, isOnAdultChannel = false)
        val red = RemoteKeys.COLOURS.first()
        mapping = mapping.with(KeyBinding(RemoteContext.LIVE, red, Gesture.SHORT), RemoteAction.AUDIO_TRACK)
        show()
        engine.offerTracks(listOf(PlaybackTrack("a", TrackKind.AUDIO, "fr", null), PlaybackTrack("b", TrackKind.AUDIO, "en", null)))
        compose.waitForIdle()
        press(Key(red))
        assertShown("Piste audio")
        rated.value = RatedProgramme(SAMPLE_TIME, age = 16, isOnAdultChannel = false)
        compose.waitForIdle()
        assertShown("Programme verrouillé")
        assertAbsent("Piste audio")
        press(Key(red))
        assertAbsent("Piste audio")
        assertFalse(isOpen())
    }

    /** The window has no room for it: the banner opened in full goes with the whole screen. */
    @Test
    fun theWindowClosesTheBannerOpenedInFull() {
        show()
        holdOk()
        inset = LiveInset(top = 18.dp, end = 20.dp, width = 360.dp)
        compose.waitForIdle()
        assertFalse(isOpen())
        assertFalse(wanted.value.bannerOpen)
        holdOk()
        assertFalse("a long OK in the window opens nothing", wanted.value.bannerOpen)
    }

    /** A number typed under the banner opened in full folds it, for the number to be seen. */
    @Test
    fun aNumberTypedFoldsTheBannerOpenedInFull() {
        show()
        holdOk()
        assertTrue(isOpen())
        compose.onNodeWithTag(PLAYER_TAG).performKeyInput { pressKey(Key.Two) }
        compose.waitForIdle()
        assertFalse(wanted.value.bannerOpen)
        assertFalse(isOpen())
    }

    /** OK opens it for the programme of now, the remote does the rest as before. */
    @Test
    fun aProgrammeAboveTheCapIsOpenedByThePinUntilTheNext() {
        cap = capOf(rated)
        show()
        assertShown("Programme verrouillé")
        assertShown("Déconseillé aux moins de 16 ans")
        assertEquals("nothing is asked of the provider", emptyList<String>(), asked)

        press(Key.DirectionCenter)
        typePin("0000")
        assertShown("Ce n’est pas le bon code.")
        assertEquals(emptyList<String>(), asked)
        typePin("4711")
        compose.onNodeWithTag(BLOCKED_TAG).assertDoesNotExist()
        compose.onNodeWithTag(PIN_FIELD_TAG).assertDoesNotExist()
        assertEquals(listOf("alpha"), asked)
        assertTrue(engine.playsWhenReady)

        rated.value = RatedProgramme(SAMPLE_TIME + 30.minutes, age = null, isOnAdultChannel = true)
        compose.waitForIdle()
        assertShown("Sans classification, sur une chaîne pour adultes")
        assertEquals(PlaybackState.Idle, engine.state.value)
        press(Key.ChannelUp)
        assertEquals("beta", keyOf(wanted.value.channel))
        press(Key.Back)
        pass()
        press(Key.Back)
        pass()
        assertEquals(listOf("beta"), opened)
    }

    /** It was asked for what is over: the next programme is not opened by it. */
    @Test
    fun theQuestionGoesWithItsProgrammeAndWithTheApp() {
        cap = capOf(rated)
        show()
        press(Key.MediaPlayPause)
        compose.onNodeWithTag(PIN_FIELD_TAG).assertExists()
        assertFalse("nothing to pause", wanted.value.paused)
        rated.value = rated.value.copy(start = SAMPLE_TIME + 30.minutes)
        compose.waitForIdle()
        compose.onNodeWithTag(PIN_FIELD_TAG).assertDoesNotExist()
        compose.onNodeWithTag(BLOCKED_TAG).assertExists()

        press(Key.DirectionCenter)
        compose.onNodeWithTag(PIN_FIELD_TAG).performTextReplacement("4711")
        activity.pause().stop()
        compose.waitForIdle()
        activity.start().resume()
        compose.waitForIdle()
        compose.onNodeWithTag(PIN_FIELD_TAG).assertDoesNotExist()
        compose.onNodeWithTag(BLOCKED_TAG).assertExists()
    }

    @Test
    fun aProgrammeOpenedIsBlockedAgainOnceTheAppWasLeft() {
        cap = capOf(rated)
        show()
        press(Key.DirectionCenter)
        typePin("4711")
        compose.onNodeWithTag(BLOCKED_TAG).assertDoesNotExist()
        activity.pause().stop()
        compose.waitForIdle()
        activity.start().resume()
        compose.waitForIdle()
        compose.onNodeWithTag(BLOCKED_TAG).assertExists()
    }

    /**
     * What plays and comes to a programme above the cap is hidden in the very frame that says so: the surface keeps its last picture
     * after the engine stopped, and a frame where the programme is said blocked without the cover over it would show that picture. The
     * surface itself is let go in that frame, and the picture with it. Here the cover would come in time even from a state of its own: that
     * it reads the panel's is the screen's structure, the surface let go what this tells apart.
     */
    @Test
    fun aProgrammeThatComesAboveTheCapHidesTheLastPictureInTheFrameThatBlocksIt() {
        rated.value = RatedProgramme(SAMPLE_TIME, age = 10, isOnAdultChannel = false)
        cap = capOf(rated)
        show()
        engine.offerVideoSize(VideoSize(1920, 1080))
        compose.waitForIdle()
        compose.onNodeWithTag(COVER_TAG).assertDoesNotExist()
        compose.mainClock.autoAdvance = false
        rated.value = RatedProgramme(SAMPLE_TIME, age = 16, isOnAdultChannel = false)
        watchTheBlockFrameByFrame()
        compose.onNodeWithTag(BLOCKED_TAG).assertExists()
        compose.onNodeWithTag(COVER_TAG).assertIsDisplayed()
        assertEquals(PlaybackState.Idle, engine.state.value)
    }

    /** "Reconnecting..." is said over the last picture, which a programme found above the cap meanwhile does not keep. */
    @Test
    fun aProgrammeAboveTheCapDuringAReconnectionDoesNotKeepTheLastPicture() {
        rated.value = RatedProgramme(SAMPLE_TIME, age = 10, isOnAdultChannel = false)
        cap = capOf(rated)
        show()
        engine.offerVideoSize(VideoSize(1920, 1080))
        compose.waitForIdle()
        engine.refusal = PlaybackError.NETWORK
        engine.fail(PlaybackError.NETWORK)
        compose.waitForIdle()
        assertShown("Reconnexion…")
        compose.onNodeWithTag(COVER_TAG).assertDoesNotExist()
        compose.mainClock.autoAdvance = false
        rated.value = RatedProgramme(SAMPLE_TIME, age = 16, isOnAdultChannel = false)
        watchTheBlockFrameByFrame()
        compose.onNodeWithTag(BLOCKED_TAG).assertExists()
        assertAbsent("Reconnexion…")
        assertEquals(PlaybackState.Idle, engine.state.value)
    }

    /** In no frame is a programme said blocked over the surface, or without the cover over it. */
    private fun watchTheBlockFrameByFrame() = repeat(FRAMES_WATCHED) { frame ->
        compose.mainClock.advanceTimeByFrame()
        val blocked = compose.onAllNodesWithTag(BLOCKED_TAG).fetchSemanticsNodes().isNotEmpty()
        val covered = compose.onAllNodesWithTag(COVER_TAG).fetchSemanticsNodes().isNotEmpty()
        assertTrue("frame $frame: blocked without the cover", !blocked || covered)
        assertTrue("frame $frame: blocked over the surface", !blocked || activity.get().surfaceView().visibility != View.VISIBLE)
    }

    /** The surface let go under the block is shown again for what the PIN opens. That a picture comes on it is for the device to tell. */
    @Test
    fun theSurfaceComesBackForWhatThePinOpens() {
        cap = capOf(rated)
        show()
        compose.onNodeWithTag(BLOCKED_TAG).assertExists()
        assertEquals(View.INVISIBLE, activity.get().surfaceView().visibility)

        press(Key.DirectionCenter)
        typePin("4711")
        compose.onNodeWithTag(BLOCKED_TAG).assertDoesNotExist()
        assertEquals(View.VISIBLE, activity.get().surfaceView().visibility)
        engine.offerVideoSize(VideoSize(1920, 1080))
        compose.waitForIdle()
        compose.onNodeWithTag(COVER_TAG).assertDoesNotExist()
    }

    // --- a number typed

    private fun type(vararg digits: Int) = digits.forEach { press(Key(RemoteKeys.DIGITS[it])) }

    private val typed get() = compose.onNodeWithTag(NUMBER_ENTRY_TAG)

    /** Each digit shows with the channel it leads to at that moment; the channel comes 2 s after the last one. */
    @Test
    fun aNumberTypedShowsItsChannelThenPlaysItUnderItsBanner() {
        show()
        type(2)
        typed.assert(hasText("2")).assert(hasText("Beta"))
        type(0)
        typed.assert(hasText("20"))
        type(3)
        typed.assert(hasText("203")).assert(hasText("Gamma"))
        pass(1_900)
        assertEquals("alpha", keyOf(wanted.value.channel))
        pass(200)
        assertEquals("gamma", keyOf(wanted.value.channel))
        typed.assertDoesNotExist()
        assertShown("Gamma")
        assertEquals(listOf("alpha", "gamma"), asked)
    }

    @Test
    fun okGoesAtOnce() {
        show()
        pass(BANNER_MS + 100)
        type(2)
        press(Key.DirectionCenter)
        assertEquals("beta", keyOf(wanted.value.channel))
        assertTrue(wanted.value.bannerVisible)
        typed.assertDoesNotExist()
    }

    /** Held, OK is not that of the number: it does what it does over the live. */
    @Test
    fun aLongOkCancelsTheNumber() {
        show()
        pass(BANNER_MS + 100)
        type(2)
        holdOk()
        assertEquals("alpha", keyOf(wanted.value.channel))
        assertTrue(isOpen())
        typed.assertDoesNotExist()
    }

    /** Back takes the number away and does nothing else: no list, no hidden banner, no exit. */
    @Test
    fun backCancelsTheNumberAndOnlyThat() {
        show()
        type(2)
        back()
        typed.assertDoesNotExist()
        assertShown("Alpha")
        pass(2_100)
        assertEquals("alpha", keyOf(wanted.value.channel))
        assertEquals(emptyList<String>(), opened)

        type(2)
        press(Key.Back, then = Key.Back)
        pass()
        typed.assertDoesNotExist()
        assertEquals(emptyList<String>(), left)
        assertEquals("alpha", keyOf(wanted.value.channel))
    }

    /** Back waits for a second press: the number is not gone to meanwhile. */
    @Test
    fun backPressedJustBeforeTheNumberGoesStillCancelsIt() {
        show()
        type(2)
        pass(1_900)
        back()
        pass(2_100)
        assertEquals("alpha", keyOf(wanted.value.channel))
        assertEquals(emptyList<String>(), opened)
    }

    @Test
    fun anotherKeyCancelsTheNumberAndDoesWhatItDoes() {
        show()
        type(2)
        press(Key.ChannelDown)
        assertEquals("gamma", keyOf(wanted.value.channel))
        typed.assertDoesNotExist()
        pass(2_100)
        assertEquals("gamma", keyOf(wanted.value.channel))
    }

    @Test
    fun aNumberNoChannelHasIsSaidAndTheChannelPlaysOn() {
        show()
        type(1, 2, 3)
        typed.assert(hasText("123"))
        press(Key.DirectionCenter)
        typed.assert(hasText("Aucune chaîne n° 123"))
        typed.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
        assertEquals("alpha", keyOf(wanted.value.channel))
        assertEquals(listOf("alpha"), asked)
        assertEquals(1, engine.preparations)
    }

    /** A hidden channel, or one for adults while they are locked, is as unknown as a number no channel has: its name never shows. */
    @Test
    fun aChannelTheListDoesNotShowIsUnknown() {
        val hidden = ListedSample(4, "Delta", "FR", null)
        lists = listsOf(samples + hidden) { it - hidden.channel }
        show()
        type(4)
        typed.assert(hasText("4")).assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
        assertAbsent("Delta")
        pass(2_100)
        typed.assert(hasText("Aucune chaîne n° 4"))
        assertAbsent("Delta")
        assertEquals("alpha", keyOf(wanted.value.channel))
    }

    /** As after a zap. OK goes to the number, not to the PIN of the programme it was typed over. */
    @Test
    fun aProgrammeAboveTheCapIsBlockedAsAfterAZap() {
        cap = capOf(rated)
        show()
        type(2)
        press(Key.DirectionCenter)
        compose.onNodeWithTag(PIN_FIELD_TAG).assertDoesNotExist()
        assertEquals("beta", keyOf(wanted.value.channel))
        compose.onNodeWithTag(BLOCKED_TAG).assertExists()
        assertEquals(emptyList<String>(), asked)
        press(Key.DirectionCenter)
        compose.onNodeWithTag(PIN_FIELD_TAG).assertExists()
    }

    /** It plays on, under its banner. */
    @Test
    fun theNumberOfTheChannelPlayingShowsItsBanner() {
        show()
        pass(BANNER_MS + 100)
        assertAbsent("Alpha")
        type(1)
        press(Key.DirectionCenter)
        assertShown("Alpha")
        assertEquals(listOf("alpha"), asked)
        assertEquals(1, engine.preparations)
    }

    @Test
    fun theChannelOpensWithItsBannerAndPlays() {
        show(first = "beta")
        compose.onNodeWithTag(PLAYER_TAG).assertIsFocused()
        assertShown("Beta")
        assertShown("2")
        assertEquals(PlaybackItem("http://stream.invalid/beta"), engine.item)
        assertTrue(engine.playsWhenReady)
    }

    @Test
    fun aChannelTheProviderNumbersKeepsItsNumber() {
        show(first = "gamma")
        assertShown("203")
    }

    @Test
    fun okOpensTheBannerInFullAndBackTakesItAllAway() {
        show()
        press(Key.DirectionCenter)
        assertTrue(isOpen())
        press(Key.DirectionCenter)
        assertFalse("nothing to act on: folded", isOpen())
        assertShown("Alpha")
        press(Key.DirectionCenter)
        assertTrue(isOpen())
        back()
        assertAbsent("Alpha")
        assertEquals(emptyList<String>(), opened)
        back()
        assertEquals("the next Back opens the list", 1, opened.size)
        assertEquals("the stream was touched", 1, engine.preparations)
    }

    /** Without the banner, it takes two OK, each press on its own. */
    @Test
    fun okShowsTheBannerThenOpensItInFull() {
        show()
        pass(BANNER_MS + 100)
        press(Key.DirectionCenter)
        assertShown("Alpha")
        assertFalse(isOpen())
        press(Key.DirectionCenter)
        assertTrue(isOpen())
    }

    /** With nothing to act on in the banner opened in full, the arrows open nothing and zap nowhere. */
    @Test
    fun withNothingToActOnTheArrowsDoNothingInTheBannerOpenedInFull() {
        show()
        holdOk()
        listOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight).forEach { press(it) }
        assertTrue(isOpen())
        assertEquals(emptyList<String>(), opened)
        assertEquals(listOf("alpha"), asked)
    }

    @Test
    fun theBannerGoesByItselfAndComesBackForOkAndForAnotherChannel() {
        show()
        pass(BANNER_MS - 100)
        assertShown("Alpha")
        pass(200)
        assertAbsent("Alpha")

        press(Key.DirectionCenter)
        assertShown("Alpha")
        pass(BANNER_MS + 100)
        assertAbsent("Alpha")

        press(Key.ChannelUp)
        assertShown("Beta")
        pass(BANNER_MS + 100)
        assertAbsent("Beta")
        assertEquals("the stream was touched", 2, engine.preparations)
    }

    /** Behind another app, time passes for nobody. */
    @Test
    fun theBannerWaitsForTheAppToComeBack() {
        show()
        activity.pause().stop()
        compose.waitForIdle()
        pass(60_000)
        activity.start().resume()
        compose.waitForIdle()
        assertShown("Alpha")
        pass(BANNER_MS + 100)
        assertAbsent("Alpha")
    }

    private fun line(name: String, number: Int) = samples.single { it.name == name }.channel.let { PlaylistChannel(it, number, name, listOf(it)) }

    /** The number to type to come back to it: the one it has in the list would lead nowhere there. */
    @Test
    fun theBannerShowsTheNumberOfThePlaylistWhatPlaysIsOf() {
        val evening = EffectivePlaylist("evening", "Evening", listOf(line("Alpha", 57), line("Beta", 59)))
        lists = listsOf(samples, favourites = listOf(1, 2, 203), playlists = listOf(evening))
        show(group = evening.key)
        assertShown("57")
        assertAbsent("1")
        press(Key.ChannelUp)
        assertEquals("beta", keyOf(wanted.value.channel))
        assertShown("59")
        assertAbsent("2")

        inset = LiveInset(top = 18.dp, end = 20.dp, width = 360.dp)
        pass()
        assertShown("59 · Beta")

        // The same channel, from the list.
        inset = null
        wanted.value = openLive(wanted.value.channel, favourites())
        pass()
        assertShown("2")
        assertAbsent("59")
    }

    /** Its number is that of the line, which opens the quality it plays first; those of the list lead nowhere there. */
    @Test
    fun theQualitiesShowTheNumberOfThePlaylistAlone() {
        val evening = EffectivePlaylist("evening", "Evening", listOf(line("Alpha", 57), line("Beta", 59)))
        lists = listsOf(samples, favourites = listOf(1, 2, 203), playlists = listOf(evening), channels = { withQualities(it, 1) })
        show(group = evening.key)
        // The banner says the number too: it goes first.
        pass(BANNER_MS + 100)
        assertAbsent("57")
        holdOk()
        compose.onNodeWithTag(QUALITIES_TAG).assertExists()
        wanted.value = wanted.value.copy(bannerVisible = false)
        pass()
        val panel = hasAnyAncestor(hasTestTag(QUALITIES_TAG))
        compose.onNode(hasText("57") and panel).assertExists()
        for (ofTheList in listOf("1", "101", "201")) compose.onNode(hasText(ofTheList) and panel).assertDoesNotExist()

        // The same line, from the list.
        wanted.value = wanted.value.copy(group = favourites())
        pass()
        for (ofTheList in listOf("1", "101", "201")) compose.onNode(hasText(ofTheList) and panel).assertExists()
        compose.onNode(hasText("57") and panel).assertDoesNotExist()
    }

    /** The OK of gamepads: it chooses, and the panel closes. */
    @Test
    fun theButtonOfAGamepadChoosesAQuality() {
        lists = listsOf(samples, favourites = listOf(1, 2, 203), channels = { withQualities(it, 1) })
        show()
        pass(BANNER_MS + 100)
        holdOk()
        compose.onNodeWithTag(QUALITIES_TAG).assertExists()
        press(Key.DirectionDown)
        press(Key.ButtonA)
        pass()
        compose.onNodeWithTag(QUALITIES_TAG).assertDoesNotExist()
    }

    /** Taken out of the playlist while it plays, it has no number there any more, and that of the list is not one to type. */
    @Test
    fun theBannerShowsNoNumberForWhatThePlaylistLostNorWhereNoneIsWanted() {
        val evening = EffectivePlaylist("evening", "Evening", listOf(line("Alpha", 57), line("Beta", 59)))
        lists = listsOf(samples, playlists = listOf(evening.copy(channels = evening.channels.drop(1))))
        show(group = evening.key)
        assertShown("Alpha")
        assertAbsent("57")
        assertAbsent("1")

        lists = listsOf(samples, playlists = listOf(evening), showsNumbers = false)
        pass()
        assertShown("Alpha")
        assertAbsent("57")
        assertAbsent("1")
    }

    /** The favourites are in every ranking; a group of another ranking is not, and the channel then has the one of its number. */
    @Test
    fun theZapFollowsTheRankingChosenMeanwhile() {
        show()
        ranking = ChannelRanking.COUNTRY
        compose.waitForIdle()
        press(Key.ChannelUp)
        assertEquals("beta", keyOf(wanted.value.channel))

        lists = listsOf(samples)
        ranking = ChannelRanking.THEME
        compose.waitForIdle()
        press(Key.ChannelUp)
        assertEquals("with the channel without a theme", "alpha", keyOf(wanted.value.channel))
        ranking = ChannelRanking.COUNTRY
        compose.waitForIdle()
        press(Key.ChannelUp)
        assertEquals("alone in its country", "alpha", keyOf(wanted.value.channel))
        assertEquals(listOf("alpha", "beta", "alpha"), asked)
    }

    /**
     * Ten presses in a group of three channels, faster than an address comes: the stream before is stopped before any address is
     * asked, and each address given up for the next press: only the channel the presses end on is asked for to the end.
     */
    @Test
    fun tenFastZapsRoundAGroupOfThreeAskForTheLastChannelAlone() {
        show()
        compose.mainClock.advanceTimeBy(1_000)
        address = CompletableDeferred()
        compose.onNodeWithTag(PLAYER_TAG).performKeyInput { repeat(10) { pressKey(Key.ChannelUp) } }
        compose.waitForIdle()
        assertEquals("beta", keyOf(wanted.value.channel))
        address?.complete(Unit)
        compose.waitForIdle()
        assertEquals(listOf("alpha", "beta"), given)
        assertTrue("stopped before each address", stoppedWhenAsked.all { it })
        assertEquals(11, stoppedWhenAsked.size)
        assertEquals(PlaybackItem("http://stream.invalid/beta"), engine.item)
    }

    /** Nothing else to go to: the stream is not touched, nor the banner shown again. */
    @Test
    fun aGroupOfOneChannelIsNotZapped() {
        ranking = ChannelRanking.COUNTRY
        show(group = null)
        pass(BANNER_MS + 100)
        for (key in listOf(Key.ChannelUp, Key.ChannelDown, Key.DirectionUp, Key.DirectionDown)) press(key)
        assertEquals("alpha", keyOf(wanted.value.channel))
        assertEquals(listOf("alpha"), asked)
        assertEquals(1, engine.preparations)
        assertAbsent("Alpha")
    }

    /** Taken out of its group while it plays, it plays on; the zap goes on from where it was there. */
    @Test
    fun aChannelTakenOutOfItsGroupIsZappedFromItsPlaceThere() {
        show(first = "beta")
        lists = listsOf(samples, favourites = listOf(1, 203))
        compose.waitForIdle()
        assertTrue(engine.playsWhenReady)
        press(Key.ChannelUp)
        assertEquals("the one that took its place", "gamma", keyOf(wanted.value.channel))

        lists = listsOf(samples, favourites = listOf(1, 2, 203))
        show(first = "beta")
        lists = listsOf(samples, favourites = listOf(1, 203))
        compose.waitForIdle()
        press(Key.ChannelDown)
        assertEquals("the one before it", "alpha", keyOf(wanted.value.channel))
    }

    /** It comes back with the group it played in: the zap goes on there. */
    @Test
    fun theLastChannelComesBackWithItsGroup() {
        show()
        press(Key.ChannelUp)
        latest.value = listOf(samples[1].channel, samples[0].channel)
        press(Key.ProgramRed)
        assertEquals("alpha", keyOf(wanted.value.channel))
        press(Key.ChannelDown)
        assertEquals("round the favourites", "gamma", keyOf(wanted.value.channel))
    }

    @Test
    fun theZapKeysChangeChannelOnTheSameEngineAndSurface() {
        show()
        val surface = activity.get().surfaceView()
        press(Key.ChannelUp)
        assertShown("Beta")
        press(Key.DirectionDown)
        assertShown("Gamma")
        press(Key.ChannelUp)
        assertShown("Alpha")
        press(Key.ChannelDown)
        press(Key.DirectionUp)
        assertShown("Beta")

        assertEquals(listOf("alpha", "beta", "gamma", "alpha", "gamma", "beta"), asked)
        assertEquals(PlaybackItem("http://stream.invalid/beta"), engine.item)
        assertSame("the surface was made again", surface, activity.get().surfaceView())
    }

    @Test
    fun theChannelsZapWhileAnAddressIsAwaited() {
        address = CompletableDeferred()
        show()
        press(Key.ChannelUp)
        assertShown("Beta")
        assertEquals(0, engine.preparations)

        address?.complete(Unit)
        compose.waitForIdle()
        assertEquals(1, engine.preparations)
        assertEquals(PlaybackItem("http://stream.invalid/beta"), engine.item)
    }

    @Test
    fun backHidesTheBannerThenLeavesForTheListOnTheChannelWatched() {
        show()
        press(Key.ChannelUp)
        back()
        assertAbsent("Beta")
        assertEquals(emptyList<String>(), opened)
        back()
        assertEquals(listOf("beta"), opened)
    }

    @Test
    fun backOpensTheListOnceTheBannerIsGoneByItself() {
        show()
        pass(BANNER_MS + 100)
        back()
        assertEquals(listOf("alpha"), opened)
    }

    /** Back waits for a second press: the banner it was to hide may go by itself meanwhile. */
    @Test
    fun backPressedOnABannerAboutToGoDoesNotOpenTheList() {
        show()
        pass(BANNER_MS - 200)
        assertShown("Alpha")
        back()
        assertAbsent("Alpha")
        assertEquals(emptyList<String>(), opened)

        back()
        assertEquals(listOf("alpha"), opened)
    }

    /** Another key ends the wait of Back: it still hides the banner it was pressed on. */
    @Test
    fun backThenAnotherKeyOnABannerThatJustWentDoesNotOpenTheList() {
        show()
        pass(BANNER_MS - 100)
        press(Key.Back)
        pass(200)
        assertAbsent("Alpha")
        press(Key.ChannelUp)
        assertEquals(emptyList<String>(), opened)
        assertShown("Beta")
    }

    @Test
    fun aDoubleBackLeavesAtOnce() {
        show()
        press(Key.Back, Key.Back)
        assertEquals(listOf("alpha"), left)
        assertEquals("the list would stay over the channel", emptyList<String>(), opened)
    }

    /** From Android 16, the system calls back and sends no key. */
    @Test
    fun backGivenByTheSystemDoesAsTheKey() {
        show()
        val dispatcher = activity.get().onBackPressedDispatcher
        compose.runOnIdle { dispatcher.onBackPressed() }
        pass()
        assertAbsent("Alpha")
        assertEquals(emptyList<String>(), opened)
        compose.runOnIdle { dispatcher.onBackPressed() }
        pass()
        assertEquals(listOf("alpha"), opened)

        opened.clear()
        press(Key.DirectionCenter)
        compose.runOnIdle { dispatcher.onBackPressed(); dispatcher.onBackPressed() }
        assertEquals(listOf("alpha"), left)
    }

    @Test
    fun leftOpensTheList() {
        show()
        press(Key.DirectionLeft)
        assertEquals(listOf("alpha"), opened)
    }

    @Test
    fun thePauseBringsTheBannerBackAndLetsTheDeviceSleep() {
        show()
        press(Key.DirectionCenter, Key.MediaPlayPause)
        assertFalse(engine.playsWhenReady)
        assertShown("Alpha")
        assertShown("En pause")
        assertFalse(activity.get().surfaceView().keepScreenOn)
        pass(60_000)
        assertShown("Alpha")

        back()
        assertAbsent("Alpha")
        assertShown("En pause")

        press(Key.MediaPlayPause)
        assertTrue(engine.playsWhenReady)
        assertAbsent("En pause")
        assertTrue(activity.get().surfaceView().keepScreenOn)
        assertEquals(1, engine.preparations)
    }

    @Test
    fun aPauseOfTheSystemIsShownAsThatOfTheViewerAndResumesInOnePress() {
        show()
        pass(BANNER_MS + 100)
        engine.interrupt()
        compose.waitForIdle()
        assertShown("Alpha")
        assertShown("En pause")
        assertFalse(activity.get().surfaceView().keepScreenOn)
        pass(60_000)
        assertShown("Alpha")
        assertFalse(engine.playsWhenReady)

        press(Key.MediaPlayPause)
        assertTrue(engine.playsWhenReady)
        assertAbsent("En pause")
        assertEquals(1, engine.preparations)
    }

    /** Another app that opens takes the sound before this one is behind it: nothing goes on by itself. */
    @Test
    fun whatTheSystemPausedStaysPausedWhenTheAppComesBack() {
        show()
        engine.interrupt()
        compose.waitForIdle()
        activity.pause().stop()
        compose.waitForIdle()
        activity.start().resume()
        compose.waitForIdle()
        assertShown("En pause")
        assertEquals(1, engine.preparations)

        press(Key.MediaPlayPause)
        assertEquals(PlaybackState.Playing, engine.state.value)
        assertEquals(2, engine.preparations)
    }

    @Test
    fun whileAnotherAppHasTheSoundNothingIsSaidAndTheBannerStays() {
        show()
        engine.hold()
        compose.waitForIdle()
        pass(60_000)
        assertShown("Alpha")
        assertAbsent("En pause")
        assertAbsent("Chargement…")
        assertFalse("awake over a still picture", activity.get().surfaceView().keepScreenOn)

        engine.regain()
        pass(BANNER_MS + 100)
        assertAbsent("Alpha")
    }

    @Test
    fun behindAnotherAppNothingPlaysAndTheReturnAsksForANewAddress() {
        show()
        activity.pause().stop()
        compose.waitForIdle()
        assertEquals(PlaybackState.Idle, engine.state.value)
        pass(60_000)
        assertEquals("played behind another app", 1, engine.preparations)

        activity.start().resume()
        compose.waitForIdle()
        assertEquals(PlaybackState.Playing, engine.state.value)
        assertEquals(listOf("alpha", "alpha"), asked)
    }

    @Test
    fun aPausedChannelStaysPausedWhenTheAppComesBack() {
        show()
        press(Key.MediaPlayPause)
        activity.pause().stop()
        compose.waitForIdle()
        activity.start().resume()
        compose.waitForIdle()
        assertFalse(engine.playsWhenReady)
        assertEquals(1, engine.preparations)
        assertShown("En pause")

        press(Key.MediaPlayPause)
        assertEquals(PlaybackState.Playing, engine.state.value)
        assertEquals(2, engine.preparations)
    }

    @Test
    fun leavingTheScreenReleasesTheEngine() {
        show()
        shown = false
        compose.waitForIdle()
        val released = runCatching { engine.play() }.exceptionOrNull()
        assertTrue("engine still alive: $released", released is IllegalStateException && released.message == "engine released")
    }

    /** Media3 refuses a surface, even none, once released: the system would then take the app down. */
    @Test
    fun theSurfaceIsGivenBackBeforeTheEngineIsReleased() {
        val departures = mapOf<String, () -> Unit>(
            "the screen leaves" to { shown = false },
            "the activity is destroyed" to { activity.pause().stop().destroy() },
        )
        for ((departure, leave) in departures) {
            engines.clear()
            shown = true
            show()
            val view = activity.get().surfaceView()
            val callbacks = checkNotNull(shadowOf(view).fakeSurfaceHolder).callbacks
            // Robolectric's holder has no surface to give.
            val holder = object : SurfaceHolder by view.holder {
                private val surface = Surface(SurfaceTexture(0))

                override fun getSurface() = surface
            }
            compose.runOnIdle { callbacks.forEach { it.surfaceCreated(holder) } }
            assertNotNull("$departure: no surface", engine.surface)

            // As on a device, where the surface is destroyed while its view is detached. A released engine has no surface.
            var heldThen: Surface? = null
            view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(view: View) = Unit

                override fun onViewDetachedFromWindow(view: View) {
                    heldThen = engine.surface
                    callbacks.forEach { it.surfaceDestroyed(holder) }
                }
            })
            leave()
            compose.waitForIdle()
            assertNotNull("$departure: released before the surface was given back", heldThen)
            assertEquals(departure, "engine released", runCatching { engine.play() }.exceptionOrNull()?.message)

            // Nor does a surface destroyed later reach the engine.
            compose.runOnIdle { callbacks.forEach { it.surfaceDestroyed(holder) } }
        }
    }

    @Test
    fun aGuideThatComesLaterCompletesTheBannerWithoutTouchingTheStream() {
        val onAir = MutableStateFlow(OnAir.NOTHING)
        guide = { onAir }
        show()
        assertShown("Alpha")

        onAir.value = SAMPLE_ON_AIR
        compose.waitForIdle()
        assertShown("Le Quiz du soir")
        assertShown("ALPHA")
        assertShown("Les Voisins")
        assertEquals(1, engine.preparations)
        assertTrue(engine.playsWhenReady)
    }

    @Test
    fun aZapDoesNotShowTheProgrammeOfTheLastChannel() {
        guide = { key -> if (key == "alpha") MutableStateFlow(SAMPLE_ON_AIR) else emptyFlow() }
        show()
        assertShown("Le Quiz du soir")
        press(Key.ChannelUp)
        assertAbsent("Le Quiz du soir")
        assertShown("BETA")
    }

    /** A region has a code, but no name to show. */
    @Test
    fun theBannerSaysTheCountryAndTheThemeOfEachChannel() {
        guide = { flowOf(SAMPLE_ON_AIR) }
        show()
        assertShown("ALPHA")
        // The country ends the line of the time.
        compose.onNode(hasText("encore 19 min · France", substring = true)).assertIsDisplayed()
        press(Key.ChannelUp)
        assertShown("BETA")
        press(Key.ChannelUp)
        assertShown("GAMMA")
        compose.onNode(hasText(" · Sport", substring = true)).assertIsDisplayed()
        compose.onNode(hasText("France", substring = true)).assertDoesNotExist()
    }

    @Test
    fun underTheListTheChannelPlaysOnWithoutItsBannerNorItsKeys() {
        show()
        inset = LiveInset(top = 18.dp, end = 20.dp, width = 360.dp)
        compose.waitForIdle()
        assertAbsent("Alpha")
        compose.onNodeWithTag(PLAYER_TAG).assert(isFocused().not())
        assertTrue(engine.playsWhenReady)
        engine.fail(PlaybackError.FORMAT)
        compose.waitForIdle()
        assertShown("QorveL ne sait pas lire cette chaîne.")
        assertAbsent("Lecture/Pause pour réessayer")
        assertAbsent(LIBVLC_OK)

        inset = null
        compose.waitForIdle()
        compose.onNodeWithTag(PLAYER_TAG).assertIsFocused()
        assertShown("QorveL ne sait pas lire cette chaîne.")
        assertEquals(1, engine.preparations)
    }

    @Test
    fun aListThatChangesLeavesTheChannelWhereItIs() {
        show()
        lists = listsOf(listOf(ListedSample(7, "Nova", null, null)) + samples.map { if (it.number == 1) ListedSample(1, "Alpha HD", "FR", null) else it })
        compose.waitForIdle()
        assertShown("Alpha HD")
        assertEquals(1, engine.preparations)

        // Gone, it plays on; the zap starts again from the list.
        lists = listsOf(samples.drop(1))
        compose.waitForIdle()
        assertTrue(engine.playsWhenReady)
        press(Key.ChannelUp)
        assertShown("Gamma")
    }

    /** Gone from the list, the channel has no banner to stay in: the arrows zap as over the live. */
    @Test
    fun theArrowsZapOnceTheBannerOpenedInFullIsGoneWithItsChannel() {
        show()
        holdOk()
        assertTrue(isOpen())
        lists = listsOf(samples.drop(1))
        compose.waitForIdle()
        assertFalse(isOpen())
        press(Key.DirectionDown)
        assertEquals(2, asked.size)
    }

    /** A banner that stays, as during a pause, is a clock too. */
    @Test
    fun theTimeGoesOnUnderAPause() {
        show()
        press(Key.MediaPlayPause)
        val before = LocaleFormats(Locale.FRENCH, is24Hour = true).time(time)
        val after = LocaleFormats(Locale.FRENCH, is24Hour = true).time(time + 10.minutes)
        assertShown(before)
        time += 10.minutes
        pass(5_100)
        assertShown(after)
        assertAbsent(before)
    }

    /** The stream is closed and opened again under its last picture: the banner, the keys and the screen stay as they were. */
    @Test
    fun aReconnectionIsSaidOverTheLastPicture() {
        show()
        engine.offerVideoSize(VideoSize(1920, 1080))
        compose.waitForIdle()
        engine.refusal = PlaybackError.NETWORK
        engine.fail(PlaybackError.NETWORK)
        compose.waitForIdle()
        assertShown("Reconnexion…")
        assertShown("Alpha")
        compose.onNodeWithTag(COVER_TAG).assertDoesNotExist()
        compose.onNodeWithTag(PLAYER_TAG).assertIsFocused()
        assertTrue(activity.get().surfaceView().keepScreenOn)
        assertEquals("closed, then opened again at once", listOf(true, true), stoppedWhenAsked)
    }

    /** Tried again from time to time only: the device may go to sleep meanwhile, which stops the tries. */
    @Test
    fun aChannelThatDoesNotAnswerIsSaidSoAndOkTriesAgainAtOnce() {
        show()
        engine.refusal = PlaybackError.NETWORK
        engine.fail(PlaybackError.NETWORK)
        pass(LivePlayer.RETRY_DELAYS[1].inWholeMilliseconds + 100)
        assertShown("La chaîne ne répond pas.")
        assertShown("OK : réessayer")
        assertAbsent("Reconnexion…")
        assertFalse(activity.get().surfaceView().keepScreenOn)
        assertEquals(3, engine.preparations)

        engine.refusal = null
        press(Key.DirectionCenter)
        assertEquals(4, engine.preparations)
        assertAbsent("La chaîne ne répond pas.")
        assertTrue(activity.get().surfaceView().keepScreenOn)
    }

    /**
     * A screen that tells nothing would leave the viewer before a black picture: the status the provider answered says why. Not
     * asked again by itself, which the provider would see as a burst.
     */
    @Test
    fun aStreamTheProviderRefusesSaysTheStatusItAnswered() {
        show()
        engine.refusal = PlaybackError.NETWORK
        engine.refusalStatus = 404
        engine.fail(PlaybackError.NETWORK, httpStatus = 404)
        compose.waitForIdle()
        assertShown("Le fournisseur ne délivre pas cette chaîne.")
        assertShown("Réponse du fournisseur : HTTP 404 · Lecture/Pause pour réessayer")
        pass(60_000)
        assertEquals("tried again by itself", 1, engine.preparations)
    }

    /** The limit stays the cause told, its status with it. */
    @Test
    fun aLimitReachedSaysTheStatusItCameWith() {
        refusal = NetException.HttpStatus(509)
        show()
        assertShown(LIMIT)
        assertShown("Réponse du fournisseur : HTTP 509 · Lecture/Pause pour réessayer")
    }

    /** The choices are those of every channel: another one's opens nothing again here. */
    @Test
    fun whatReadsAnotherChannelLeavesThisOneAlone() {
        show()
        engineChoices.value = mapOf(samples[1].channel to EngineChoice.LIBVLC)
        compose.waitForIdle()
        assertEquals(1, engine.preparations)
        engineChoices.value += samples[0].channel to EngineChoice.LIBVLC
        compose.waitForIdle()
        assertEquals(2, engine.preparations)
    }

    /** OK accepts, for that channel and from then on; a second OK is no other try, and Play/Pause tries again as ever. */
    @Test
    fun okHasLibVlcReadWhatCouldNotBe() {
        show()
        engine.fail(PlaybackError.FORMAT)
        compose.waitForIdle()
        assertShown(LIBVLC_OK)
        press(Key.MediaPlayPause)
        assertEquals(2, engine.preparations)
        assertEquals(EngineChoice.AUTOMATIC, engine.item?.engine)

        engine.fail(PlaybackError.FORMAT)
        compose.waitForIdle()
        press(Key.DirectionCenter, then = Key.DirectionCenter)
        assertEquals(listOf(samples[0].channel), accepted.single())
        assertEquals(3, engine.preparations)
        assertEquals(EngineChoice.LIBVLC, engine.item?.engine)

        engine.fail(PlaybackError.FORMAT)
        compose.waitForIdle()
        assertAbsent(LIBVLC_OK)
        assertShown("Lecture/Pause pour réessayer")
    }

    @Test
    fun aLoadingIsSaidWhenItLasts() {
        address = CompletableDeferred()
        show()
        assertAbsent("Chargement…")
        pass(1_100)
        assertShown("Chargement…")
        address?.complete(Unit)
        compose.waitForIdle()
        assertAbsent("Chargement…")
    }

    @Test
    fun aFailureHidesTheLastPictureAndPlayPauseTriesAgain() {
        show()
        engine.offerVideoSize(VideoSize(1920, 1080))
        engine.fail(PlaybackError.FORMAT)
        compose.waitForIdle()
        assertShown("QorveL ne sait pas lire cette chaîne.")
        assertShown(LIBVLC_OK)
        compose.onNodeWithTag(COVER_TAG).assertIsDisplayed()
        assertFalse("a fixed message keeps the screen on", activity.get().surfaceView().keepScreenOn)

        press(Key.MediaPlayPause)
        assertTrue(activity.get().surfaceView().keepScreenOn)
        assertEquals(2, engine.preparations)
        assertTrue(engine.playsWhenReady)
        assertAbsent("QorveL ne sait pas lire cette chaîne.")
        compose.onNodeWithTag(COVER_TAG).assertIsDisplayed()

        engine.offerVideoSize(VideoSize(1920, 1080))
        compose.waitForIdle()
        compose.onNodeWithTag(COVER_TAG).assertDoesNotExist()
    }

    /** A portal is asked for an address at each play, and refuses there. */
    @Test
    fun anAddressRefusedForOneConnectionTooManyIsToldApartFromTheOtherRefusals() {
        show()
        val hint = "Lecture/Pause pour réessayer"
        val told = listOf(
            Triple(NetException.HttpStatus(403), LIMIT, "Réponse du fournisseur : HTTP 403 · $hint"),
            Triple(NetException.HttpStatus(509), LIMIT, "Réponse du fournisseur : HTTP 509 · $hint"),
            Triple(NetException.HttpStatus(404), "Le fournisseur ne délivre pas cette chaîne.", "Réponse du fournisseur : HTTP 404 · $hint"),
            Triple(StalkerException.AuthRefused(), "Le portail refuse cet appareil. Vérifiez l’adresse MAC et le numéro de série.", hint),
        )
        for ((failure, text, detail) in told) {
            refusal = failure
            asked.clear()
            press(Key.ChannelUp)
            assertShown(text)
            assertShown(detail)
            pass(60_000)
            assertEquals("asked again by itself", 1, asked.size)
        }
    }

    @Test
    fun theLimitIsSaidInTheLanguageOfTheProfile() {
        refusal = NetException.HttpStatus(403)
        show(language = "en")
        assertShown("Connection limit reached: the account may be in use on another device.")
    }

    @Test
    fun aStreamTheDeviceCannotDecodeIsSaidSoInTheLanguageOfTheProfile() {
        mapOf("fr" to "Cet appareil ne sait pas décoder cette chaîne.", "de" to "Dieses Gerät kann diesen Sender nicht decodieren.").forEach { (language, text) ->
            show(language = language)
            engine.fail(PlaybackError.DECODER)
            compose.waitForIdle()
            assertShown(text)
        }
    }

    @Test
    fun aRadioHidesThePictureOfTheLastChannel() {
        show()
        engine.offerVideoSize(VideoSize(1920, 1080))
        compose.waitForIdle()
        press(Key.ChannelUp)
        compose.onNodeWithTag(COVER_TAG).assertDoesNotExist()
        engine.describe(StreamInfo(hasPicture = false, audioChannels = 2))
        compose.waitForIdle()
        compose.onNodeWithTag(COVER_TAG).assertIsDisplayed()
        assertShown("Audio seul")
        assertShown("Stéréo")

        press(Key.ChannelUp)
        compose.onNodeWithTag(COVER_TAG).assertIsDisplayed()
        engine.offerVideoSize(VideoSize(1280, 720))
        compose.waitForIdle()
        compose.onNodeWithTag(COVER_TAG).assertDoesNotExist()
        assertShown("HD")
    }

    @Test
    fun theKeyOfTheLastChannelGoesBackAndForthBetweenTwo() {
        show(first = "gamma")
        latest.value = listOf(samples[2].channel, samples[0].channel, samples[1].channel)
        pass(BANNER_MS + 100)
        press(Key.ProgramRed)
        assertShown("Alpha")
        assertEquals(PlaybackItem("http://stream.invalid/alpha"), engine.item)

        latest.value = listOf(samples[0].channel, samples[2].channel, samples[1].channel)
        press(Key.ProgramRed)
        assertShown("Gamma")
    }

    /** One hidden since, or of a source whose list lost it, has no name to show: the one before it is taken. */
    @Test
    fun aLastChannelGoneFromTheListIsPassed() {
        show(first = "gamma")
        latest.value = listOf(samples[2].channel, Channel("s", "gone"), samples[1].channel)
        press(Key.ProgramRed)
        assertShown("Beta")

        latest.value = listOf(samples[1].channel, Channel("s", "gone"))
        press(Key.ProgramRed)
        assertShown("Beta")
        assertEquals("the stream was touched", 2, engine.preparations)
    }

    @Test
    fun whatPlaysForAWhileIsWatchedInFrontOnly() {
        show()
        pass(BANNER_MS + 100)
        press(Key.ChannelUp)
        press(Key.ChannelUp)
        assertEquals(listOf("alpha"), watched)
        activity.pause().stop()
        compose.waitForIdle()
        pass(60_000)
        assertEquals(listOf("alpha"), watched)
        activity.start().resume()
        compose.waitForIdle()
        pass(BANNER_MS + 100)
        assertEquals(listOf("alpha", "gamma"), watched)
    }

    private companion object {
        const val LIBVLC_OK = "OK : la lire avec libVLC, maintenant et ensuite (menu de la chaîne pour changer)"
        const val BANNER_MS = 5_000L

        /** Far more than a block takes to be said. */
        const val FRAMES_WATCHED = 30
        const val LIMIT = "Limite de connexions atteinte : le compte est peut-être utilisé sur un autre appareil."
    }
}
