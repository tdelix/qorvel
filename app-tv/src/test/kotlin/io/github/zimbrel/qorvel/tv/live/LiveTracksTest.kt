package io.github.zimbrel.qorvel.tv.live

import android.view.Surface
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Variant
import io.github.zimbrel.qorvel.core.remote.Gesture
import io.github.zimbrel.qorvel.core.remote.KeyBinding
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.core.remote.RemoteMapping
import io.github.zimbrel.qorvel.tv.PLAYER_TAG
import io.github.zimbrel.qorvel.tv.movies.MovieButton
import io.github.zimbrel.qorvel.tv.channels.ChannelLists
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.channels.withQualities
import io.github.zimbrel.qorvel.tv.organize.PANEL_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.player.SoundFormat
import io.github.zimbrel.qorvel.tv.player.StreamInfo
import io.github.zimbrel.qorvel.tv.player.TrackKind
import io.github.zimbrel.qorvel.tv.player.TrackSound
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.language.TrackLanguages
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The sound and the subtitles of what plays, chosen from the banner opened in full: on the stream that plays, until another channel. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class LiveTracksTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val engines = mutableListOf<FakePlaybackEngine<Surface>>()
    private val engine get() = engines.single()
    private val asked = mutableListOf<String>()

    private val alpha = ListedSample(1, "Alpha", "FR", null, replayDays = 7)
    private val beta = ListedSample(2, "Beta", "FR", null)
    private val gamma = ListedSample(3, "Gamma", "FR", null)
    private val lists = listsOf(listOf(alpha, beta, gamma), channels = { withQualities(it, 1) })

    private val french = PlaybackTrack("a:0", TrackKind.AUDIO, "fr", null)
    private val english = PlaybackTrack("a:1", TrackKind.AUDIO, "en", null)
    private val described = PlaybackTrack("a:2", TrackKind.AUDIO, "fr", "Audiodescription")
    private val unnamed = PlaybackTrack("a:3", TrackKind.AUDIO, null, null)
    private val sounds = listOf(french, english, described, unnamed)
    private val dutchText = PlaybackTrack("s:0", TrackKind.SUBTITLE, "nl", null)
    private val frenchText = PlaybackTrack("s:1", TrackKind.SUBTITLE, "fr", null)

    private lateinit var wanted: MutableStateFlow<LiveState<Channel>>
    private var inset by mutableStateOf<LiveInset?>(null)
    private val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    private val languages = MutableStateFlow(TrackLanguages(listOf("fr"), emptyList()))

    private var mapping = RemoteMapping(
        mapOf(
            KeyBinding(RemoteContext.LIVE, RemoteKeys.COLOURS[0], Gesture.SHORT) to RemoteAction.AUDIO_TRACK,
            KeyBinding(RemoteContext.LIVE, RemoteKeys.COLOURS[1], Gesture.SHORT) to RemoteAction.SUBTITLES,
        ),
    )

    private val source = LiveSource(
        itemOf = { channel ->
            asked += channel.key
            PlaybackItem("http://stream.invalid/${channel.key}")
        },
        onAir = { _, _ -> flowOf(OnAir.NOTHING) },
        clock = Clock.System,
        renderLevel = flowOf(RenderLevel.STANDARD),
        engine = { FakePlaybackEngine<Surface>().also { engines += it } },
        watched = NOTHING_WATCHED,
        replayOf = { _, _, seen -> ReplayItem(PlaybackItem("http://stream.invalid/replay"), seen) },
        trackLanguages = languages,
    )

    /** [first] plays, its stream having [tracks]. */
    private fun show(first: ListedSample = beta, tracks: List<PlaybackTrack> = sounds, direction: LayoutDirection = LayoutDirection.Ltr) {
        wanted = MutableStateFlow(openLive(first.channel, lists.of(ChannelRanking.COUNTRY).groups.first().key))
        activity.get().setContent {
            InterfaceLanguage("fr") {
                CompositionLocalProvider(LocalLayoutDirection provides direction) {
                    QorvelTheme { LiveScreen(lists, ChannelRanking.COUNTRY, wanted, source, onList = {}, onLeave = {}, inset = inset, mapping = mapping) }
                }
            }
        }
        compose.waitForIdle()
        offer(tracks)
    }

    private fun offer(tracks: List<PlaybackTrack>) {
        engine.describe(StreamInfo(hasPicture = true, audioChannels = 2))
        engine.offerTracks(tracks)
        compose.waitForIdle()
    }

    private fun press(keys: List<Key>) = keys.forEach(::press)

    private fun press(key: Key) {
        compose.onNodeWithTag(PLAYER_TAG).performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun pass(ms: Long) {
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    private fun isPanelShown() = compose.onAllNodesWithTag(QUALITIES_TAG).fetchSemanticsNodes().isNotEmpty()

    private fun cursor(): String = compose.onNodeWithTag(PANEL_CURSOR_TAG).fetchSemanticsNode().config
        .getOrElse(SemanticsProperties.Text) { emptyList() }.joinToString(" ") { it.text }

    private fun assertShown(text: String) = compose.onNode(hasText(text)).assertIsDisplayed()

    /** What the remote is on in the banner opened in full, by its tag. */
    private fun focused() = listOf(QUALITY_LINE_TAG, SOUND_TAG, SUBTITLES_TAG).filter { tag ->
        compose.onAllNodesWithTag(tag).fetchSemanticsNodes().any { it.config.getOrElse(SemanticsProperties.Selected) { false } }
    }

    private fun heard() = engine.playing.value[TrackKind.AUDIO]
    private fun read() = engine.playing.value[TrackKind.SUBTITLE]

    /** What is read aloud beside what shows: the remote is on the picture, which says nothing. */
    private fun told() = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)).fetchSemanticsNodes()
        .mapNotNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString() }.filter { it.isNotEmpty() }

    @Test
    fun theSoundsAreReadAloudOneByOne() {
        show()
        press(Key(RemoteKeys.COLOURS[0]))
        val opened = told().single { it.startsWith("Piste audio, ") }
        assertTrue(opened, opened.startsWith("Piste audio, "))
        press(Key.DirectionDown)
        assertTrue("the next line alone: ${told()}", told().any { it.startsWith("2 : ") } && told().none { it.startsWith("Piste audio, ") || "OK : choisir" in it })
        press(Key.DirectionDown)
        val described = told().single { it.startsWith("3 : ") }
        assertTrue(described, "Audiodescription" in described && "·" !in described)
        press(Key.Back)
        assertTrue("${told()}", told().none { it.endsWith(opened.substringAfterLast(", ")) })
    }

    @Test
    fun theSubtitlesAreReadAloudOneByOne() {
        show(tracks = sounds + dutchText + frenchText)
        press(Key(RemoteKeys.COLOURS[1]))
        val opened = told().single { it.startsWith("Sous-titres, ") }
        assertTrue(opened, opened.startsWith("Sous-titres, "))
        press(Key.DirectionDown)
        assertTrue("the next line alone: ${told()}", told().any { it.startsWith("1 : ") } && told().none { it.startsWith("Sous-titres, ") || "OK : choisir" in it })
        press(Key.Back)
        assertTrue("${told()}", told().none { it.endsWith(opened.substringAfterLast(", ")) })
    }

    /** From the qualities to the sound, then to the subtitles, and no further: the replay is a sign alone. */
    @Test
    fun theSidesGoFromTheQualitiesToTheSoundThenToTheSubtitles() {
        show(alpha, sounds + dutchText)
        press(Key.DirectionCenter)
        assertEquals(listOf(QUALITY_LINE_TAG), focused())
        compose.onNode(hasText("OK : choisir · Flèches : changer d’élément · Retour : fermer · se ferme seul après 15 s")).assertExists()
        press(Key.DirectionRight)
        assertEquals(listOf(SOUND_TAG), focused())
        press(Key.DirectionRight)
        assertEquals(listOf(SUBTITLES_TAG), focused())
        press(Key.DirectionRight)
        assertEquals("at the end", listOf(SUBTITLES_TAG), focused())
        val acts = SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected) or SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)
        compose.onNode(hasText("Replay", substring = true)).assertExists().assert(!acts)
        press(listOf(Key.DirectionLeft, Key.DirectionLeft))
        assertEquals(listOf(QUALITY_LINE_TAG), focused())
        press(Key.DirectionLeft)
        assertEquals("at the start", listOf(QUALITY_LINE_TAG), focused())
        assertTrue(wanted.value.bannerOpen)
    }

    /** The sound and the subtitles are drawn above the qualities: Up goes to them, Down comes back, and none of it zaps. */
    @Test
    fun upAndDownFollowWhatIsDrawnWithoutZapping() {
        show(alpha, sounds + dutchText)
        press(listOf(Key.DirectionCenter, Key.DirectionUp))
        assertEquals(listOf(SOUND_TAG), focused())
        press(Key.DirectionUp)
        assertEquals("nothing above", listOf(SOUND_TAG), focused())
        press(listOf(Key.DirectionRight, Key.DirectionDown))
        assertEquals(listOf(QUALITY_LINE_TAG), focused())
        pass(10_000)
        press(Key.DirectionDown)
        assertEquals("nothing under", listOf(QUALITY_LINE_TAG), focused())
        pass(10_000)
        assertTrue("its time again", wanted.value.bannerOpen)
        offer(listOf(dutchText))
        press(Key.DirectionUp)
        assertEquals("without a sound to choose", listOf(SUBTITLES_TAG), focused())
        assertEquals(listOf("1"), asked)
    }

    /** With a single item, no arrow leaves it, and the help does not name them. */
    @Test
    fun withASingleItemTheArrowsStayOnIt() {
        show()
        press(Key.DirectionCenter)
        compose.onNode(hasText("OK : choisir · Retour : fermer · se ferme seul après 15 s")).assertExists()
        press(ARROWS)
        assertEquals(listOf(SOUND_TAG), focused())
        assertEquals(listOf("2"), asked)
    }

    /** The keys of the channels zap from the banner opened in full as from anywhere, and close it. */
    @Test
    fun theChannelKeysZapFromTheBannerOpenedInFull() {
        show(alpha)
        press(listOf(Key.DirectionCenter, Key.ChannelUp))
        assertEquals(listOf("1", "2"), asked)
        assertTrue(wanted.value.bannerVisible && !wanted.value.bannerOpen)
        press(Key.DirectionDown)
        assertEquals("under the banner alone, Down zaps", listOf("1", "2", "3"), asked)
    }

    /** Whatever an arrow was given to do, its short press stays in the banner; held, it does what it was given. */
    @Test
    fun anArrowGivenToTheZapDoesNotZapFromTheBannerOpenedInFull() {
        mapping = mapping.with(KeyBinding(RemoteContext.LIVE, RemoteKeys.DPAD_RIGHT, Gesture.SHORT), RemoteAction.NEXT_CHANNEL)
            .with(KeyBinding(RemoteContext.LIVE, RemoteKeys.DPAD_UP, Gesture.LONG), RemoteAction.NEXT_CHANNEL)
        show(alpha)
        press(listOf(Key.DirectionCenter, Key.DirectionRight))
        assertEquals(listOf(SOUND_TAG), focused())
        assertEquals(listOf("1"), asked)
        compose.onNodeWithTag(PLAYER_TAG).performKeyInput { pressKey(Key.DirectionUp, pressDurationMillis = 700) }
        compose.waitForIdle()
        assertEquals(listOf("1", "2"), asked)
    }

    /** The other way round, the sound is on the left of the qualities. */
    @Test
    fun rightToLeftTheSidesFollowWhatIsSeen() {
        show(alpha, direction = LayoutDirection.Rtl)
        press(listOf(Key.DirectionCenter, Key.DirectionLeft))
        assertEquals(listOf(SOUND_TAG), focused())
        press(Key.DirectionRight)
        assertEquals(listOf(QUALITY_LINE_TAG), focused())
    }

    /** Opened again, the banner starts on the first item. */
    @Test
    fun theBannerOpenedAgainStartsOnTheFirstItem() {
        show(alpha)
        press(listOf(Key.DirectionCenter, Key.DirectionRight))
        assertEquals(listOf(SOUND_TAG), focused())
        pass(15_100)
        assertTrue("folded by itself", !wanted.value.bannerOpen)
        press(Key.DirectionCenter)
        assertEquals(listOf(QUALITY_LINE_TAG), focused())
    }

    /** The one playing under the remote, each said by its language, by its name or by its place; chosen on the stream that plays. */
    @Test
    fun theSoundIsChosenOnTheStreamThatPlays() {
        show()
        press(Key.DirectionCenter)
        assertEquals("the only item", listOf(SOUND_TAG), focused())
        press(Key.DirectionCenter)
        assertTrue(isPanelShown())
        assertTrue("folded under the panel", !wanted.value.bannerOpen && wanted.value.bannerVisible)
        assertTrue(cursor(), cursor().contains("Français") && cursor().contains("En cours"))
        listOf("Piste audio", "Anglais", "Audiodescription", "Piste 4").forEach(::assertShown)
        press(listOf(Key.DirectionDown, Key.DirectionCenter))
        assertTrue("closed", !isPanelShown())
        assertEquals(english, heard())
        assertEquals(1, engine.preparations)
        assertEquals("nothing asked", listOf("2"), asked)
        // Up and Down zap again.
        press(Key.DirectionDown)
        assertEquals(listOf("2", "3"), asked)
    }

    /** What is known of each: two sounds of one language are told apart, and what is not known is not said. */
    @Test
    fun eachSoundSaysItsChannelsAndItsFormat() {
        val listed = listOf(
            french.copy(sound = TrackSound(6, SoundFormat.DOLBY_DIGITAL_PLUS_ATMOS)), english.copy(sound = TrackSound(2, SoundFormat.AAC)),
            described.copy(sound = TrackSound(null, SoundFormat.DTS)), unnamed.copy(sound = TrackSound(5, null)),
        )
        show(tracks = listed)
        press(Key(RemoteKeys.COLOURS[0]))
        assertTrue(cursor(), "Français · 5.1 · Dolby Digital+ Atmos" in cursor() && "En cours" in cursor())
        listOf("Anglais · Stéréo · AAC", "Français · DTS", "Piste 4").forEach(::assertShown)
        assertTrue("the sign is not read aloud: ${told()}", told().any { "Français, 5.1, Dolby Digital+ Atmos" in it })
    }

    /** Learnt while the panel is open, after it was listed: the track is still that one. */
    @Test
    fun aSoundLearntMeanwhileIsChosenAllTheSame() {
        show()
        press(Key(RemoteKeys.COLOURS[0]))
        val known = sounds.map { it.copy(sound = TrackSound(6, SoundFormat.DOLBY_DIGITAL)) }
        offer(known)
        assertTrue(cursor(), "Français · 5.1 · Dolby Digital" in cursor() && "En cours" in cursor())
        press(listOf(Key.DirectionDown, Key.DirectionCenter))
        assertEquals(known[1], heard())
    }

    @Test
    fun backClosesThePanelAloneAndChoosesNothing() {
        show()
        press(listOf(Key.DirectionCenter, Key.DirectionCenter, Key.DirectionDown, Key.Back))
        assertTrue(!isPanelShown())
        assertEquals(french, heard())
        assertTrue("the banner stays", wanted.value.bannerVisible)
    }

    /** Before the engine knows them, or without any, the sound is a sign alone, and the arrows do nothing. */
    @Test
    fun withoutAKnownTrackNothingActs() {
        show(tracks = emptyList())
        press(Key.DirectionCenter)
        assertEquals(emptyList<String>(), focused())
        assertShown("Stéréo")
        pass(10_000)
        press(ARROWS)
        pass(10_000)
        assertTrue("their time again", wanted.value.bannerOpen)
        assertEquals("no zap", listOf("2"), asked)
        press(Key.DirectionCenter)
        assertTrue("folded", !wanted.value.bannerOpen && !isPanelShown())
    }

    /** Only a stream that has some says so; off, by the languages of the profile, until one is chosen, then off again. */
    @Test
    fun theSubtitlesAreChosenAndTurnedOff() {
        show()
        press(Key.DirectionCenter)
        compose.onNodeWithTag(SUBTITLES_TAG).assertDoesNotExist()
        press(Key.Back)
        pass(400)

        offer(sounds + dutchText + frenchText)
        press(listOf(Key.DirectionCenter, Key.DirectionCenter))
        compose.onNodeWithTag(SUBTITLES_TAG).assert(hasContentDescription("Sous-titres : Désactivés"))
        press(listOf(Key.DirectionRight, Key.DirectionCenter))
        assertTrue(cursor(), cursor().contains("Désactivés") && cursor().contains("En cours"))
        press(listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionCenter))
        assertEquals(frenchText, read())

        press(listOf(Key.DirectionCenter, Key.DirectionRight))
        compose.onNodeWithTag(SUBTITLES_TAG).assert(hasContentDescription("Sous-titres : Français"))
        press(Key.DirectionCenter)
        assertTrue(cursor(), cursor().contains("Français") && cursor().contains("En cours"))
        press(listOf(Key.DirectionUp, Key.DirectionUp, Key.DirectionCenter))
        assertEquals(null, read())
        assertEquals("the profile keeps its own", emptyList<String>(), engine.preferredSubtitleLanguages)
        assertEquals(1, engine.preparations)
    }

    /** The profile's languages read again do not undo what was chosen here. */
    @Test
    fun aChangeOfTheProfileLeavesTheChoice() {
        show(tracks = sounds + frenchText)
        press(listOf(Key(RemoteKeys.COLOURS[0]), Key.DirectionDown, Key.DirectionCenter))
        languages.value = TrackLanguages(listOf("fr", "nl"), listOf("fr"))
        compose.waitForIdle()
        assertEquals(english, heard())
        assertEquals(frenchText, read())
    }

    /** Each has a key of its own once one is given to it, banner or not; without a track, it does nothing. */
    @Test
    fun aKeyOpensEachPanel() {
        show()
        pass(5_100)
        press(Key(RemoteKeys.COLOURS[0]))
        assertShown("Piste audio")
        press(listOf(Key.Back, Key(RemoteKeys.COLOURS[1])))
        assertTrue("no subtitles", !isPanelShown())
        offer(sounds + dutchText)
        press(Key(RemoteKeys.COLOURS[1]))
        assertShown("Sous-titres")
        press(Key.Back)
        inset = LiveInset(top = 18.dp, end = 20.dp, width = 360.dp)
        compose.waitForIdle()
        press(Key(RemoteKeys.COLOURS[0]))
        assertTrue("no room in the window", !isPanelShown())
    }

    /** Another channel closes the panel: its tracks are not those listed. */
    @Test
    fun aZapClosesThePanelAndChoosesNothing() {
        show()
        press(listOf(Key(RemoteKeys.COLOURS[0]), Key.DirectionDown))
        wanted.value = openLive(gamma.channel, wanted.value.group)
        compose.waitForIdle()
        assertTrue(!isPanelShown())
        offer(sounds)
        assertTrue("not back with the same tracks", !isPanelShown())
        press(Key.DirectionCenter)
        assertEquals(french, heard())
    }

    /** The tracks of the stream change under the panel: what was under the remote may be another one. */
    @Test
    fun otherTracksCloseThePanel() {
        show()
        press(Key(RemoteKeys.COLOURS[0]))
        offer(listOf(english, french))
        assertTrue(!isPanelShown())
        offer(sounds)
        assertTrue(!isPanelShown())
    }

    /** The choice goes with the channel: the next one plays in the languages of the profile, the first one too when it comes back. */
    @Test
    fun theChoiceEndsWithTheChannel() {
        show(tracks = sounds + frenchText)
        press(listOf(Key(RemoteKeys.COLOURS[0]), Key.DirectionDown, Key.DirectionCenter))
        press(listOf(Key(RemoteKeys.COLOURS[1]), Key.DirectionDown, Key.DirectionCenter))
        assertEquals(english to frenchText, heard() to read())
        press(Key.ChannelUp)
        offer(sounds + frenchText)
        assertEquals("the next channel", french to null, heard() to read())
        press(Key.ChannelDown)
        offer(sounds + frenchText)
        assertEquals("back on the first", french to null, heard() to read())
        assertEquals(listOf("2", "3", "2"), asked)
    }

    /** The stream of the channel breaks off and is opened again: what was chosen plays on, the subtitles turned off included. */
    @Test
    fun aReconnectionKeepsTheChoice() {
        languages.value = TrackLanguages(listOf("fr"), listOf("fr"))
        show(tracks = sounds + frenchText)
        press(listOf(Key(RemoteKeys.COLOURS[0]), Key.DirectionDown, Key.DirectionCenter))
        press(listOf(Key(RemoteKeys.COLOURS[1]), Key.DirectionUp, Key.DirectionCenter))
        assertEquals(english to null, heard() to read())
        engine.end()
        pass(3_000)
        assertEquals("opened again", 2, engine.preparations)
        offer(sounds + frenchText)
        assertEquals(english to null, heard() to read())
    }

    /** Another quality of the line, or its replay, has tracks of its own: the one of the same language is taken. */
    @Test
    fun anotherQualityAndTheReplayKeepTheLanguageChosen() {
        val others = listOf(PlaybackTrack("b:0", TrackKind.AUDIO, "fr", null), PlaybackTrack("b:1", TrackKind.AUDIO, "en", "English"))
        show(alpha)
        press(listOf(Key(RemoteKeys.COLOURS[0]), Key.DirectionDown, Key.DirectionCenter))
        wanted.value = wanted.value.withQuality(Channel("s", "1-HD"))
        compose.waitForIdle()
        offer(others)
        assertEquals(others[1], heard())

        val slot = ReplaySlot(Clock.System.now() - 2.hours, Clock.System.now() - 1.hours)
        wanted.value = openReplay(alpha.channel, LiveReplay(slot, null))
        compose.waitForIdle()
        offer(sounds)
        assertEquals(english, heard())
        // From play and pause, past the button that goes on.
        press(listOf(Key.DirectionRight, Key.DirectionRight))
        compose.onNodeWithTag(MovieButton.SOUND.tag).assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        press(Key.DirectionCenter)
        assertTrue("a replay has its sound, not the qualities", cursor().startsWith("2 "))
        assertEquals(listOf("1", "1-HD"), asked)
    }

    /** Read as buttons, by what plays. */
    @Test
    fun theyAreReadAsButtons() {
        show(tracks = sounds + dutchText)
        press(Key.DirectionCenter)
        val isButton = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)
        compose.onNodeWithTag(SOUND_TAG).assert(isButton).assert(hasContentDescription("Son : Français"))
        compose.onNodeWithTag(SUBTITLES_TAG).assert(isButton).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertShown("Sous-titres")
        assertShown("Néerlandais")
    }

    private companion object {
        val ARROWS = listOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight)
    }
}
