package io.github.zimbrel.qorvel.tv.screenshot

import android.view.Surface
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.db.ChannelOrigins
import io.github.zimbrel.qorvel.core.db.GuideGaps
import io.github.zimbrel.qorvel.core.db.GuideOffer
import io.github.zimbrel.qorvel.core.db.HiddenItem
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.PlaceOrigin
import io.github.zimbrel.qorvel.core.db.ReminderState
import io.github.zimbrel.qorvel.core.db.RenameProposal
import io.github.zimbrel.qorvel.core.db.SetAsideCopy
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.device.RenderSetting
import io.github.zimbrel.qorvel.core.epg.VariantProposal
import io.github.zimbrel.qorvel.core.epg.VariantReason
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.model.GroupMode
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelVariant
import io.github.zimbrel.qorvel.core.overlay.GroupCorrections
import io.github.zimbrel.qorvel.core.overlay.GuideChannel
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.core.refresh.SameChannelReason
import io.github.zimbrel.qorvel.core.remote.Gesture
import io.github.zimbrel.qorvel.core.remote.KeyBinding
import io.github.zimbrel.qorvel.core.remote.MappingFileError
import io.github.zimbrel.qorvel.core.remote.MappingImport
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.groups.GROUPS_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.groups.GroupsSource
import io.github.zimbrel.qorvel.tv.guide.GUIDE_INSET
import io.github.zimbrel.qorvel.tv.live.LiveScreen
import io.github.zimbrel.qorvel.tv.live.LiveSource
import io.github.zimbrel.qorvel.tv.live.NOTHING_WATCHED
import io.github.zimbrel.qorvel.tv.live.SAMPLE_ON_AIR
import io.github.zimbrel.qorvel.tv.live.SAMPLE_TIME
import io.github.zimbrel.qorvel.tv.live.openLive
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.ListOrganizer
import io.github.zimbrel.qorvel.tv.organize.MenuAction
import io.github.zimbrel.qorvel.tv.organize.SameChannels
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.VideoSize
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import io.github.zimbrel.qorvel.tv.rail.MainRail
import io.github.zimbrel.qorvel.tv.rail.RailEntry
import io.github.zimbrel.qorvel.tv.reminders.FakeReminders
import io.github.zimbrel.qorvel.tv.reminders.reminderOf
import io.github.zimbrel.qorvel.tv.remote.DefaultMapping
import io.github.zimbrel.qorvel.tv.remote.RemoteControls
import io.github.zimbrel.qorvel.tv.settings.RemoteTroubleDialog
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.settings.SettingsScreen
import io.github.zimbrel.qorvel.tv.settings.SettingsSource
import io.github.zimbrel.qorvel.tv.tests.CrashExport
import io.github.zimbrel.qorvel.tv.tests.RemoteFileRead
import io.github.zimbrel.qorvel.tv.tests.TestTools
import io.github.zimbrel.qorvel.tv.update.UpdateSearch
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.language.TRANSLATED_LANGUAGES
import io.github.zimbrel.qorvel.tv.ui.theme.ACCENTS
import io.github.zimbrel.qorvel.tv.ui.theme.CadranBackground
import io.github.zimbrel.qorvel.tv.ui.theme.ChosenColors
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Test
import org.robolectric.RuntimeEnvironment

/** The settings, with a copy of damaged data to delete and a hidden channel. */
@OptIn(ExperimentalTestApi::class)
class SettingsScreenshotTest : ScreenshotTest() {

    private lateinit var engine: FakePlaybackEngine<Surface>
    private val samples = listOf(ListedSample(11, "Hexa", "FR", "general"), ListedSample(12, "Info 24", "FR", "news"))
    private val hidden = listOf(HiddenItem(Channel("s", "90"), "Télé Achat"))

    private val colors = MutableStateFlow(ChosenColors())
    private val profile = MutableStateFlow<ViewerProfile?>(ViewerProfile("p", "P", uiLanguage = null, audioLanguages = listOf("fr"), subtitleLanguages = emptyList()))
    private val remote = MutableStateFlow(
        RemoteControls(
            DefaultMapping
                .with(KeyBinding(RemoteContext.LIVE, RemoteKeys.COLOURS.first(), Gesture.SHORT), RemoteAction.LAST_CHANNEL)
                .with(KeyBinding(RemoteContext.GUIDE, RemoteKeys.COLOURS.first(), Gesture.SHORT), RemoteAction.SWITCH_PROFILE),
        ),
    )

    /** No longer in the list. */
    private val gone = listOf(ListedSample(40, "Kanal Sport", "DE", "sport"), ListedSample(41, "Nuit", "FR", null))

    private val reminders = FakeReminders(
        reminder(samples[0], 2.hours, "Le grand film du soir"),
        reminder(samples[1], 26.hours, "Débat").copy(state = ReminderState.MOVED, wantedStart = SAMPLE_TIME + 25.hours),
        reminder(samples[1], 27.hours, "Édition spéciale").copy(state = ReminderState.REPLACED, wantedTitle = "Documentaire"),
        reminder(samples[0], 28.hours, "Concert").copy(state = ReminderState.GONE),
        reminder(gone[0], 50.hours, "Finale").copy(channelName = gone[0].name),
        reminder(gone[1], 51.hours, "Inconnu"),
    )

    private fun reminder(sample: ListedSample, later: Duration, title: String) =
        reminderOf(sample.channel, ListedProgramme(SAMPLE_TIME + later, SAMPLE_TIME + later + 1.hours, title))

    private var inFile: RemoteFileRead = RemoteFileRead.Found(DefaultMapping)

    /** What the search for an update comes to: nothing yet until it is set. */
    private var searched = CompletableDeferred<UpdateSearch>()

    private val source = sourceWith(searchUpdate = { searched })

    /** One to confirm, one accepted, and one accepted that is hidden in the other source. */
    private val withSame by lazy {
        val more = listOf(ListedSample(21, "Hexa HD", "FR", "general", source = "t"), ListedSample(22, "Info 24", "FR", "news", source = "t"), ListedSample(13, "Mila", "FR", "kids"))
        samplesOfTwo = samples + more
        fun twins(one: ListedSample, other: Channel) = listOf(one.channel, other)
        sourceWith(
            searchUpdate = { searched },
            same = flowOf(
                SameChannels(
                    listOf(ChannelVariant("a", twins(samples[1], more[1].channel)), ChannelVariant("b", twins(more[2], Channel("t", "23")))),
                    mapOf("s" to "Lumen", "t" to "Orage Télévision par internet"),
                ),
            ),
            proposals = flowOf(listOf(VariantProposal(twins(samples[0], more[0].channel), VariantReason.NAME))),
        )
    }
    private var samplesOfTwo = samples

    /** [searchUpdate] null: an app that a store updates. */
    private fun sourceWith(searchUpdate: (() -> Deferred<UpdateSearch>)?, same: Flow<SameChannels?> = flowOf(null), proposals: Flow<List<VariantProposal>> = emptyFlow()) = SettingsSource(
        ListOrganizer(MenuAction.entries.toSet(), flowOf(hidden), same = same, proposals = proposals) { CompletableDeferred<GestureEnd>(GestureEnd.Done) },
        version = "1.2.3 (120)",
        searchUpdate = searchUpdate,
        takesTestVersions = { false },
        takeTestVersions = { _, _ -> CompletableDeferred(SettingEnd.DONE) },
        damagedCopy = { SetAsideCopy(SAMPLE_TIME, 48_000_000) },
        deleteDamagedCopy = { CompletableDeferred(SettingEnd.LOCKED) },
        pin = PinSource({ null }, { Duration.ZERO }),
        rendering = flowOf(RenderSetting.AUTOMATIC),
        chooseRendering = { _, _ -> CompletableDeferred(SettingEnd.DONE) },
        language = MutableStateFlow(null),
        chooseLanguage = { CompletableDeferred(SettingEnd.DONE) },
        colors = colors,
        chooseColors = { CompletableDeferred(SettingEnd.DONE).also { _ -> colors.value = it } },
        margin = MutableStateFlow(0),
        chooseMargin = { _, _ -> CompletableDeferred(SettingEnd.DONE) },
        profile = profile,
        chooseAudio = { CompletableDeferred(SettingEnd.DONE) },
        chooseSubtitles = { CompletableDeferred(SettingEnd.DONE) },
        remote = remote,
        changeRemote = { change, _ -> CompletableDeferred(SettingEnd.DONE).also { remote.value = change(remote.value) } },
        reminders = reminders.source,
        guideGaps = flowOf(GuideGaps(listOf(samples[1].channel), mapOf(samples[0].channel to listOf("Hexa HD")))),
        guideOffers = { GUIDE.mapIndexed { index, name -> GuideOffer(GuideChannel("g", "${name.lowercase().replace(" ", "")}$index.fr"), listOf(name), "guide.example") } },
        tests = TestTools(
            exportRemote = { CompletableDeferred(SettingEnd.DONE) },
            remoteInFile = { inFile },
            remoteFilePath = "Android/data/app.example/files/qorvel-remote.json",
            importRemote = { _, _ -> CompletableDeferred(SettingEnd.DONE) },
            exportChannels = { _, onWritten -> CompletableDeferred(SettingEnd.DONE).also { onWritten(12_480) } },
            channelsFilePath = "Android/data/app.example/files/qorvel-channels.csv",
            exportCrash = { CrashExport.Done },
            crashFilePath = "Android/data/app.example/files/qorvel-crash.txt",
        ),
        renames = flowOf(
            listOf(
                RenameProposal(Channel("s", "80"), "Cinéma Plus", Channel("s", "81"), "Ciné Plus HD", setOf(SameChannelReason.STREAM, SameChannelReason.LOGO)),
                RenameProposal(ProviderGroup("s", "INFOS"), "INFOS", ProviderGroup("s", "FR | Actualités"), "FR | Actualités", setOf(SameChannelReason.STREAM)),
                RenameProposal(Channel("s", "82"), "Kanal Sport", Channel("s", "83"), "DE: Kanal Sport", setOf(SameChannelReason.NAME)),
            ),
        ),
        groups = GroupsSource(
            mode = { GroupMode.COUNTRY },
            chooseMode = {},
            origins = {
                mapOf(
                    samples[0].channel to ChannelOrigins(PlaceOrigin.IPTV_ORG, PlaceOrigin.GENERALIST_LIST),
                    samples[1].channel to ChannelOrigins(PlaceOrigin.CHOSEN, PlaceOrigin.GROUP_OR_NAME),
                )
            },
            corrections = { GroupCorrections(name = null, country = "FR", theme = null, deliveredName = "all") },
        ),
    )

    @Composable
    private fun Settings(
        level: RenderLevel = RenderLevel.STANDARD,
        language: String = "fr",
        direction: LayoutDirection = LayoutDirection.Ltr,
        scale: Float = 1f,
        isPlaying: Boolean = false,
        source: SettingsSource = this.source,
        isUnderTheRail: Boolean = false,
    ) = InterfaceLanguage(language) {
        CompositionLocalProvider(LocalLayoutDirection provides direction, LocalDensity provides Density(LocalDensity.current.density, scale)) {
            AppScreen(colors.collectAsState().value) {
                Box {
                    if (isPlaying) Playing(level)
                    SettingsScreen(source, level, onTop = {}, profile = "Léa", onProfiles = {}, isChild = false, onSources = {}, lists = remember { listsOf(if (source === this@SettingsScreenshotTest.source) samples else samplesOfTwo) }, inset = GUIDE_INSET.takeIf { isPlaying }, hasRemote = !isUnderTheRail)
                    if (isUnderTheRail) MainRail(RailEntry.SETTINGS, "Léa", level, onOpen = {}, onScreen = {}, onQuit = {})
                }
            }
        }
    }

    @Composable
    private fun Playing(level: RenderLevel) = LiveScreen(
        remember { listsOf(samples) }, ChannelRanking.COUNTRY, remember { MutableStateFlow(openLive(samples.first().channel)) },
        LiveSource(
            itemOf = { PlaybackItem("http://stream.invalid/1") },
            onAir = { _, _ -> flowOf(SAMPLE_ON_AIR) },
            clock = object : Clock { override fun now() = SAMPLE_TIME },
            renderLevel = flowOf(level),
            engine = { FakePlaybackEngine<Surface>().also { engine = it } },
            watched = NOTHING_WATCHED,
        ),
        onList = {}, onLeave = {}, inset = GUIDE_INSET,
    )

    private fun press(keys: List<Key>) = keys.forEach { key ->
        // The screens of the former languages are still there.
        compose.onAllNodes(isFocused()).onLast().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    /** From the first section, the help, to the next one, then [keys]. */
    private fun pressFromPlayback(keys: List<Key>) = press(listOf(Key.DirectionDown) + keys)

    private fun toTheReminders() = pressFromPlayback(listOf(Key.DirectionDown, Key.DirectionRight, Key.DirectionDown, Key.DirectionCenter))

    private fun toTheGaps() = pressFromPlayback(listOf(Key.DirectionDown, Key.DirectionRight, Key.DirectionDown, Key.DirectionDown, Key.DirectionCenter))

    /** What [act] brings is read in the background: one more of it than the screens of the former languages have. */
    private fun untilOneMore(of: SemanticsMatcher, act: () -> Unit) {
        fun count() = compose.onAllNodes(of).fetchSemanticsNodes(atLeastOneRootRequired = false).size
        val before = count()
        act()
        compose.waitUntil(TIMEOUT_MS) { count() > before }
    }

    /** [into] goes from the sections to the first entry: OK does right to left, where Right leaves the settings. */
    private fun toTheGroups(into: Key = Key.DirectionRight) =
        untilOneMore(hasTestTag(GROUPS_CURSOR_TAG)) { pressFromPlayback(listOf(Key.DirectionDown, into) + List(3) { Key.DirectionDown } + Key.DirectionCenter) }

    /** On a theme of the first country. */
    private fun toATheme() = run { toTheGroups(); press(listOf(Key.DirectionRight)) }

    /** The groups of the provider. */
    private fun toTheDelivered() = run {
        toTheGroups()
        untilOneMore(hasText("all")) { press(listOf(Key.DirectionUp, Key.DirectionLeft)) }
        press(listOf(Key.DirectionDown))
    }

    /** On the countries a channel can be put in. */
    private fun toTheCountries() = run { toATheme(); untilOneMore(isDialog()) { press(List(3) { Key.DirectionCenter }) } }

    private fun toTheRenames() = pressFromPlayback(listOf(Key.DirectionDown, Key.DirectionRight) + List(4) { Key.DirectionDown } + Key.DirectionCenter)

    private fun toTheLanguages() = pressFromPlayback(listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionRight, Key.DirectionCenter))

    private fun toTheLevels() = pressFromPlayback(listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionRight, Key.DirectionDown, Key.DirectionCenter))

    private fun toTheColours(into: Key = Key.DirectionRight) = pressFromPlayback(listOf(Key.DirectionDown, Key.DirectionDown, into, Key.DirectionDown, Key.DirectionDown, Key.DirectionCenter))

    /** On 3 %. */
    private fun toTheMargins() = pressFromPlayback(listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionRight) + List(3) { Key.DirectionDown } + Key.DirectionCenter + List(3) { Key.DirectionDown })

    private fun toTheApplication() = pressFromPlayback(List(5) { Key.DirectionDown } + Key.DirectionRight)

    /** On the row of the red key, under Live. */
    private fun toTheRed(into: Key = Key.DirectionRight) = pressFromPlayback(List(3) { Key.DirectionDown } + into + Key.DirectionCenter + List(11) { Key.DirectionDown })

    @Test
    fun underTheRail() = screenshot("rail-over-settings") { Settings(isUnderTheRail = true) }

    @Test
    fun onASection() = screenshots("settings") { level -> Settings(level) }

    /** On the tab [number] of what the remote does, and on the line after [lines] others; [into] as for the groups. */
    private fun toTheGestures(number: Int, lines: Int = 0, into: Key = Key.DirectionRight) =
        press(listOf(into, Key.DirectionCenter) + List(number) { Key.DirectionRight } + List(lines) { Key.DirectionDown })

    @Test
    fun theGestures() = screenshots("settings-help", { toTheGestures(0) }) { level -> Settings(level) }

    @Test
    fun theGesturesFurtherDown() = screenshot("settings-help-live-end", { toTheGestures(0, lines = 40) }) { Settings() }

    @Test
    fun theGesturesOfEachScreen() = listOf("list", "guide", "movies", "search", "settings").forEachIndexed { index, name ->
        screenshot("settings-help-$name", { toTheGestures(index + 1) }) { Settings() }
    }

    @Test
    fun theGesturesInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("settings-help-$language", { toTheGestures(0, lines = 5) }) { Settings(language = language, isPlaying = true) }
    }

    @Test
    fun theGesturesOfTheListInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("settings-help-list-$language", { toTheGestures(1, lines = 5) }) { Settings(language = language, isPlaying = true) }
    }

    /** With what is said of the sheet of a programme. */
    @Test
    fun theGesturesOfTheGuideInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("settings-help-guide-$language", { toTheGestures(2, lines = 5) }) { Settings(language = language, isPlaying = true) }
    }

    @Test
    fun theGesturesOfTheMoviesInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("settings-help-movies-$language", { toTheGestures(3, lines = 5) }) { Settings(language = language, isPlaying = true) }
    }

    @Test
    fun theGesturesOfTheMoviesInLargeTexts() = screenshot("settings-help-movies-large", { toTheGestures(3, lines = 5) }) { Settings(language = "de", scale = 2f, isPlaying = true) }

    @Test
    fun theGesturesRightToLeft() =
        screenshot("settings-help-rtl", { toTheGestures(0, lines = 5, into = Key.DirectionCenter) }) { Settings(direction = LayoutDirection.Rtl) }

    @Test
    fun theGesturesInLargeTexts() = screenshot("settings-help-large", { toTheGestures(0, lines = 5) }) { Settings(language = "de", scale = 2f, isPlaying = true) }

    /** Silenced with the banner alone, and set with it alone. */
    @Test
    fun theGesturesTheBannerChanges() {
        remote.value = RemoteControls(
            DefaultMapping
                .with(KeyBinding(RemoteContext.LIVE_OVERLAY, RemoteKeys.DPAD_UP, Gesture.SHORT), RemoteAction.NONE)
                .with(KeyBinding(RemoteContext.LIVE_OVERLAY, RemoteKeys.DPAD_DOWN, Gesture.SHORT), RemoteAction.SUBTITLES),
        )
        screenshot("settings-help-banner", { toTheGestures(0) }) { Settings() }
    }

    @Test
    fun onASettingOverAChannelThatPlays() = screenshots(
        "settings-live",
        then = {
            engine.offerVideoSize(VideoSize(1920, 1080))
            toTheApplication()
        },
    ) { level -> Settings(level, isPlaying = true) }

    @Test
    fun inEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("settings-$language", ::toTheApplication) { Settings(language = language, isPlaying = true) }
    }

    @Test
    fun rightToLeft() = screenshot("settings-rtl", { pressFromPlayback(List(5) { Key.DirectionDown } + Key.DirectionLeft) }) { Settings(direction = LayoutDirection.Rtl) }

    @Test
    fun inLargeTexts() = screenshot("settings-large", ::toTheApplication) { Settings(language = "de", scale = 2f, isPlaying = true) }

    @Test
    fun theLanguagesInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("settings-language-$language", ::toTheLanguages) { Settings(language = language) }
    }

    @Test
    fun theLanguagesInLargeTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("settings-language-large", ::toTheLanguages) { Settings(language = "de", scale = 2f) }
    }

    private val toTheAudio = { pressFromPlayback(listOf(Key.DirectionRight, Key.DirectionCenter)) }

    private val toTheSubtitles = { pressFromPlayback(listOf(Key.DirectionRight, Key.DirectionDown, Key.DirectionCenter)) }

    @Test
    fun theLanguagesOfTheTracksInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("settings-tracks-$language", { pressFromPlayback(listOf(Key.DirectionRight, Key.DirectionDown)) }) { Settings(language = language, isPlaying = true) }
    }

    @Test
    fun theLanguagesOfTheTracksInLargeTexts() =
        screenshot("settings-tracks-large", { pressFromPlayback(listOf(Key.DirectionRight, Key.DirectionDown)) }) { Settings(language = "de", scale = 2f, isPlaying = true) }

    @Test
    fun theAudioInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language -> screenshot("settings-audio-$language", toTheAudio) { Settings(language = language) } }

    @Test
    fun theSubtitlesInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language -> screenshot("settings-subtitles-$language", toTheSubtitles) { Settings(language = language) } }

    @Test
    fun theSubtitlesInLargeTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("settings-subtitles-large", toTheSubtitles) { Settings(language = "de", scale = 2f) }
    }

    private val toTheIdleStop = { pressFromPlayback(listOf(Key.DirectionRight, Key.DirectionDown, Key.DirectionDown, Key.DirectionCenter)) }

    @Test
    fun theIdleStopInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language -> screenshot("settings-idle-stop-$language", toTheIdleStop) { Settings(language = language) } }

    @Test
    fun theIdleStopInLargeTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("settings-idle-stop-large", toTheIdleStop) { Settings(language = "de", scale = 2f) }
    }

    @Test
    fun theRenderLevels() = screenshots("settings-level", ::toTheLevels) { level -> Settings(level) }

    @Test
    fun theRenderLevelsInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("settings-level-$language", ::toTheLevels) { Settings(language = language) }
    }

    @Test
    fun theRenderLevelsInLargeTexts() {
        // Of the device: a window of its own does not take that of the screen under it.
        RuntimeEnvironment.setFontScale(2f)
        screenshot("settings-level-large", ::toTheLevels) { Settings(language = "de", scale = 2f) }
    }

    @Test
    fun theMarginsInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language -> screenshot("settings-margin-$language", ::toTheMargins) { Settings(language = language) } }

    @Test
    fun theMarginsOverAChannelThatPlays() = screenshot("settings-margin-live", ::toTheMargins) { Settings(isPlaying = true) }

    @Test
    fun theMarginsInLargeTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("settings-margin-large", ::toTheMargins) { Settings(language = "de", scale = 2f) }
    }

    @Test
    fun theColours() = screenshots("settings-colours", ::toTheColours) { level -> Settings(level) }

    /** Over a channel that plays, in those chosen. */
    @Test
    fun otherColoursAndAFreeHue() {
        colors.value = ChosenColors(ACCENTS[8], CadranBackground.INK)
        screenshot("settings-colours-hue", { toTheColours(); press(listOf(Key.DirectionDown) + List(9) { Key.DirectionLeft }) }) { Settings(isPlaying = true) }
    }

    @Test
    fun theColoursInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        colors.value = ChosenColors(ACCENTS[5], CadranBackground.SLATE)
        screenshot("settings-colours-$language", { toTheColours(); press(listOf(Key.DirectionDown, Key.DirectionDown)) }) { Settings(language = language, isPlaying = true) }
    }

    @Test
    fun theColoursRightToLeft() = screenshot("settings-colours-rtl", { toTheColours(Key.DirectionCenter); press(listOf(Key.DirectionLeft)) }) { Settings(direction = LayoutDirection.Rtl) }

    @Test
    fun theColoursInLargeTexts() = screenshot("settings-colours-large", { toTheColours(); press(List(3) { Key.DirectionDown }) }) { Settings(language = "de", scale = 2f, isPlaying = true) }

    @Test
    fun theAccounts() = screenshot("settings-accounts", { pressFromPlayback(List(4) { Key.DirectionDown } + Key.DirectionRight) }) { Settings() }

    @Test
    fun theButtons() = screenshots("settings-remote", ::toTheRed) { level -> Settings(level) }

    @Test
    fun theButtonsInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language -> screenshot("settings-remote-$language", ::toTheRed) { Settings(language = language, isPlaying = true) } }

    @Test
    fun theButtonsRightToLeft() = screenshot("settings-remote-rtl", { toTheRed(Key.DirectionCenter) }) { Settings(direction = LayoutDirection.Rtl) }

    @Test
    fun theButtonsInLargeTexts() = screenshot("settings-remote-large", ::toTheRed) { Settings(language = "de", scale = 2f, isPlaying = true) }

    private val toTheLearning = { toTheRed(); press(List(4) { Key.DirectionDown } + Key.DirectionCenter) }

    private val toTheLearned = { toTheLearning(); press(listOf(Key(RemoteKeys.COLOURS.first())) + List(3) { Key.DirectionDown }) }

    private val toTheProtected = { pressFromPlayback(List(3) { Key.DirectionDown } + Key.DirectionRight + Key.DirectionCenter + List(2) { Key.DirectionRight } + Key.DirectionCenter) }

    @Test
    fun learningAButtonInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language -> screenshot("settings-remote-learning-$language", toTheLearning) { Settings(language = language) } }

    @Test
    fun aLearnedButtonInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language -> screenshot("settings-remote-learned-$language", toTheLearned) { Settings(language = language) } }

    @Test
    fun aLearnedButtonInLargeTexts() = screenshot("settings-remote-learned-large", toTheLearned) { Settings(language = "de", scale = 2f) }

    @Test
    fun aButtonThatKeepsItsRoleInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("settings-remote-protected-$language", toTheProtected) { Settings(language = language) }
    }

    /** What a long Back does, in the column for every screen. */
    private val toTheLongBack = {
        pressFromPlayback(List(3) { Key.DirectionDown } + listOf(Key.DirectionRight, Key.DirectionCenter, Key.DirectionUp, Key.DirectionRight, Key.DirectionDown))
        press(List(5) { Key.DirectionDown } + listOf(Key.DirectionLeft, Key.DirectionCenter))
    }

    @Test
    fun aLongBackInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language -> screenshot("settings-remote-long-back-$language", toTheLongBack) { Settings(language = language) } }

    @Test
    fun aLongBackInLargeTexts() = screenshot("settings-remote-long-back-large", toTheLongBack) { Settings(language = "de", scale = 2f) }

    @Test
    fun theSectionOfTheRemoteInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("settings-remote-section-$language", { pressFromPlayback(List(3) { Key.DirectionDown } + Key.DirectionRight) }) { Settings(language = language, isPlaying = true) }
    }

    private val toTheTests = { pressFromPlayback(List(6) { Key.DirectionDown } + Key.DirectionRight) }

    private val toTheImport = { toTheTests(); press(List(2) { Key.DirectionDown }) }

    @Test
    fun theTestsSection() = screenshots("settings-tests", toTheTests) { level -> Settings(level) }

    @Test
    fun theTestsSectionInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("settings-tests-$language", toTheTests) { Settings(language = language, isPlaying = true) }
    }

    @Test
    fun theFileOfTheRemoteInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language -> screenshot("settings-remote-file-$language", toTheImport) { Settings(language = language, isPlaying = true) } }

    @Test
    fun theFileOfTheRemoteInLargeTexts() = screenshot("settings-remote-file-large", toTheImport) { Settings(language = "de", scale = 2f, isPlaying = true) }

    @Test
    fun importingTheButtonsInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("settings-remote-import-$language", { toTheImport(); press(listOf(Key.DirectionCenter)) }) { Settings(language = language) }
    }

    @Test
    fun aFileThatIsRefusedInEachLanguage() {
        inFile = RemoteFileRead.Refused(MappingFileError.Protected(KeyBinding(RemoteContext.GUIDE, RemoteKeys.BACK, Gesture.SHORT)))
        TRANSLATED_LANGUAGES.forEach { language ->
            screenshot("settings-remote-refused-$language", { toTheImport(); press(listOf(Key.DirectionCenter)) }) { Settings(language = language) }
        }
    }

    @Test
    fun theButtonsThatWentBackInEachLanguage() {
        val back = KeyBinding(RemoteContext.GUIDE, RemoteKeys.BACK, Gesture.SHORT)
        val trouble = MappingImport.Accepted(DefaultMapping, listOf(back, back.copy(context = RemoteContext.LIVE_CHANNELS)))
        TRANSLATED_LANGUAGES.forEach { language ->
            screenshot("settings-remote-trouble-$language") { InterfaceLanguage(language) { AppScreen(ChosenColors()) { RemoteTroubleDialog(trouble, onClose = {}) } } }
        }
    }

    @Test
    fun theDelaysInFrench() = screenshot("settings-remote-delay-fr", { pressFromPlayback(List(3) { Key.DirectionDown } + listOf(Key.DirectionRight, Key.DirectionDown, Key.DirectionCenter)) }) { Settings() }

    @Test
    fun theExportOfTheChannelsInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("settings-channels-export-$language", { toTheTests(); press(listOf(Key.DirectionCenter)) }) {
            Settings(language = language)
        }
    }

    private val toClearRecent = listOf(Key.DirectionDown, Key.DirectionRight) + List(9) { Key.DirectionDown }

    @Test
    fun theClearRecentLineInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("settings-clear-recent-$language", { pressFromPlayback(toClearRecent) }) { Settings(language = language) }
    }

    @Test
    fun theClearRecentQuestionInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("settings-clear-recent-ask-$language", { pressFromPlayback(toClearRecent + Key.DirectionCenter) }) { Settings(language = language) }
    }

    @Test
    fun theHiddenItems() = screenshots("settings-hidden", { pressFromPlayback(listOf(Key.DirectionDown, Key.DirectionRight, Key.DirectionCenter)) }) { level -> Settings(level) }

    @Test
    fun theHiddenItemsInLargeTexts() = screenshot("settings-hidden-large", { pressFromPlayback(listOf(Key.DirectionDown, Key.DirectionRight, Key.DirectionCenter)) }) { Settings(language = "de", scale = 2f) }

    @Test
    fun theReminders() = screenshots("settings-reminders", ::toTheReminders) { level -> Settings(level) }

    @Test
    fun theRemindersInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language -> screenshot("settings-reminders-$language", ::toTheReminders) { Settings(language = language) } }

    @Test
    fun theRemindersInLargeTexts() = screenshot("settings-reminders-large", ::toTheReminders) { Settings(language = "de", scale = 2f) }

    @Test
    fun theChannelsWithoutAGuide() = screenshots("settings-gaps", ::toTheGaps) { level -> Settings(level) }

    @Test
    fun theChannelsWithoutAGuideInEachLanguage() =
        TRANSLATED_LANGUAGES.forEach { language -> screenshot("settings-gaps-$language", { toTheGaps(); press(listOf(Key.DirectionDown)) }) { Settings(language = language) } }

    @Test
    fun choosingAGuideInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("settings-guide-$language", { toTheGaps(); press(listOf(Key.DirectionDown, Key.DirectionCenter)) }) { Settings(language = language) }
    }

    @Test
    fun choosingAGuideInLargeTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("settings-guide-large", { toTheGaps(); press(listOf(Key.DirectionDown, Key.DirectionCenter)) }) { Settings(language = "de", scale = 2f) }
    }

    @Test
    fun theRenamedChannels() = screenshots("settings-renames", ::toTheRenames) { level -> Settings(level) }

    @Test
    fun theRenamedChannelsInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language -> screenshot("settings-renames-$language", ::toTheRenames) { Settings(language = language) } }

    @Test
    fun theRenamedChannelsInLargeTexts() = screenshot("settings-renames-large", ::toTheRenames) { Settings(language = "de", scale = 2f) }

    /** Its entry is there once what the sources have in common was read, in the background. */
    private fun toTheSameEntry(language: String) {
        val title = mapOf("fr" to "Chaînes en double", "en" to "Duplicate channels", "de" to "Doppelte Sender", "es" to "Canales duplicados", "nl" to "Dubbele zenders").getValue(language)
        pressFromPlayback(listOf(Key.DirectionDown))
        compose.waitUntil(5_000) { compose.onAllNodes(hasText(title) and hasText("1")).fetchSemanticsNodes().isNotEmpty() }
        press(listOf(Key.DirectionRight) + List(5) { Key.DirectionDown })
    }

    private fun toTheSame(language: String = "fr") {
        toTheSameEntry(language)
        press(listOf(Key.DirectionCenter))
    }

    @Test
    fun theChannelsOfTwoSources() = screenshots("settings-same", { toTheSame() }) { level -> Settings(level, source = withSame) }

    /** Its entry, which says what it is for. */
    @Test
    fun theEntryOfTheChannelsOfTwoSources() = TRANSLATED_LANGUAGES.forEach { language -> screenshot("settings-same-entry-$language", { toTheSameEntry(language) }) { Settings(language = language, source = withSame) } }

    @Test
    fun theChannelsOfTwoSourcesInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("settings-same-$language", { toTheSame(language) }) { Settings(language = language, source = withSame) }
    }

    @Test
    fun answeringForTwoSourcesInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("settings-same-ask-$language", { toTheSame(language); press(listOf(Key.DirectionCenter)) }) { Settings(language = language, source = withSame) }
    }

    @Test
    fun separatingTwoSourcesInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("settings-same-separate-$language", { toTheSame(language); press(listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionCenter)) }) { Settings(language = language, source = withSame) }
    }

    @Test
    fun theChannelsOfTwoSourcesInLargeTexts() = screenshot("settings-same-large", { toTheSame("de") }) { Settings(language = "de", scale = 2f, source = withSame) }

    /** On the names shown simplified, whose text says all it does. */
    private fun toTheShownNames() = pressFromPlayback(listOf(Key.DirectionDown, Key.DirectionRight) + List(7) { Key.DirectionDown })

    @Test
    fun theShownNamesInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language -> screenshot("settings-shown-names-$language", ::toTheShownNames) { Settings(language = language) } }

    private fun toTheNumbers() = pressFromPlayback(listOf(Key.DirectionDown, Key.DirectionRight) + List(8) { Key.DirectionDown })

    @Test
    fun theNumbersInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language -> screenshot("settings-numbers-$language", ::toTheNumbers) { Settings(language = language) } }

    @Test
    fun theNumbersInLargeTexts() = screenshot("settings-numbers-large", ::toTheNumbers) { Settings(language = "de", scale = 2f) }

    @Test
    fun theShownNamesInLargeTexts() = screenshot("settings-shown-names-large", ::toTheShownNames) { Settings(language = "de", scale = 2f) }

    @Test
    fun answeringForOneInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("settings-rename-$language", { toTheRenames(); press(listOf(Key.DirectionCenter)) }) { Settings(language = language) }
    }

    @Test
    fun answeringForOneInLargeTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("settings-rename-large", { toTheRenames(); press(listOf(Key.DirectionCenter)) }) { Settings(language = "de", scale = 2f) }
    }

    @Test
    fun theGroups() = screenshots("settings-groups", ::toTheGroups) { level -> Settings(level) }

    @Test
    fun theThemesOfACountryInEachLanguage() =
        TRANSLATED_LANGUAGES.forEach { language -> screenshot("settings-groups-$language", ::toATheme) { Settings(language = language, isPlaying = true) } }

    @Test
    fun theGroupsOfTheProviderInEachLanguage() =
        TRANSLATED_LANGUAGES.forEach { language -> screenshot("settings-groups-provider-$language", ::toTheDelivered) { Settings(language = language) } }

    @Test
    fun theGroupsRightToLeft() = screenshot("settings-groups-rtl", { toTheGroups(Key.DirectionCenter); press(listOf(Key.DirectionLeft)) }) { Settings(direction = LayoutDirection.Rtl) }

    @Test
    fun theGroupsInLargeTexts() = screenshot("settings-groups-large", ::toATheme) { Settings(language = "de", scale = 2f, isPlaying = true) }

    @Test
    fun aChannelOfTheGroupsInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("settings-groups-channel-$language", { toATheme(); press(List(2) { Key.DirectionCenter }) }) { Settings(language = language) }
    }

    @Test
    fun aGroupOfTheProviderInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("settings-groups-group-$language", { toTheDelivered(); press(listOf(Key.Menu)) }) { Settings(language = language) }
    }

    @Test
    fun aGroupOfTheProviderInLargeTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("settings-groups-group-large", { toTheDelivered(); press(listOf(Key.Menu)) }) { Settings(language = "de", scale = 2f) }
    }

    @Test
    fun choosingACountryInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("settings-groups-country-$language", ::toTheCountries) { Settings(language = language) }
    }

    @Test
    fun choosingACountryInLargeTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("settings-groups-country-large", ::toTheCountries) { Settings(language = "de", scale = 2f) }
    }

    @Test
    fun deletingTheCopyInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("settings-copy-$language", { toTheApplication(); press(List(3) { Key.DirectionDown } + Key.DirectionCenter) }) { Settings(language = language) }
    }

    private fun toTheSearch() {
        toTheApplication()
        press(listOf(Key.DirectionDown, Key.DirectionCenter))
    }

    /** What the search says on its line, once the answer is [end]; still searching without one. */
    private fun searchShots(name: String, end: UpdateSearch?) = screenshots(
        "settings-update-$name",
        then = {
            searched = CompletableDeferred<UpdateSearch>().apply { end?.let(::complete) }
            toTheSearch()
        },
    ) { level -> Settings(level) }

    @Test
    fun searchingForAnUpdate() = searchShots("searching", null)

    @Test
    fun anAppUpToDate() = searchShots("up-to-date", UpdateSearch.UP_TO_DATE)

    @Test
    fun noAnswerFromTheServerOfTheUpdates() = searchShots("no-answer", UpdateSearch.NO_ANSWER)

    @Test
    fun aSearchThatFailed() = searchShots("failed", UpdateSearch.FAILED)

    @Test
    fun anUpdateUnderWay() = searchShots("busy", UpdateSearch.BUSY)

    @Test
    fun aSearchThatFailedInLargeTexts() {
        searched.complete(UpdateSearch.FAILED)
        screenshot("settings-update-failed-large", ::toTheSearch) { Settings(language = "de", scale = 2f, isPlaying = true) }
    }

    /** A store updates the app: its version alone. */
    @Test
    fun withoutTheUpdatesOfTheApp() {
        val store = sourceWith(searchUpdate = null)
        screenshot("settings-application-store", ::toTheApplication) { Settings(source = store) }
        compose.onNode(hasText("Version")).assertExists()
        compose.onNode(hasText("Rechercher une mise à jour")).assertDoesNotExist()
        compose.onNode(hasText("Recevoir les versions de test")).assertDoesNotExist()
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
        val GUIDE = listOf("Hexa HD", "Hexa Plus", "Info 24", "Kanal Sport", "Nuit")
    }
}
