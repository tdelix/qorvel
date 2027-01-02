package io.github.zimbrel.qorvel.tv.screenshot

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.Surface
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.db.ChannelOrigins
import io.github.zimbrel.qorvel.core.db.GuideGaps
import io.github.zimbrel.qorvel.core.db.GuideOffer
import io.github.zimbrel.qorvel.core.db.HiddenItem
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.MoviePage
import io.github.zimbrel.qorvel.core.db.MoviesHeld
import io.github.zimbrel.qorvel.core.db.PlaceOrigin
import io.github.zimbrel.qorvel.core.db.ReminderState
import io.github.zimbrel.qorvel.core.db.RenameProposal
import io.github.zimbrel.qorvel.core.db.SetAsideCopy
import io.github.zimbrel.qorvel.core.device.AppInterface
import io.github.zimbrel.qorvel.core.device.InterfaceChoices
import io.github.zimbrel.qorvel.core.device.InterfaceSetting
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
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.core.refresh.SameChannelReason
import io.github.zimbrel.qorvel.core.remote.Gesture
import io.github.zimbrel.qorvel.core.remote.KeyBinding
import io.github.zimbrel.qorvel.core.remote.MappingFileError
import io.github.zimbrel.qorvel.core.remote.MappingImport
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.core.vault.ShownWords
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus
import io.github.zimbrel.qorvel.tv.channels.ChannelListScreen
import io.github.zimbrel.qorvel.tv.channels.ChannelListSource
import io.github.zimbrel.qorvel.tv.channels.ChannelListState
import io.github.zimbrel.qorvel.tv.channels.LIST_INSET
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.NOTHING_CHANGES
import io.github.zimbrel.qorvel.tv.channels.guideOf
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.groups.GROUPS_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.groups.GroupsSource
import io.github.zimbrel.qorvel.tv.guide.GUIDE_INSET
import io.github.zimbrel.qorvel.tv.guide.GuideSamples
import io.github.zimbrel.qorvel.tv.guide.GuideScreen
import io.github.zimbrel.qorvel.tv.guide.guideSource
import io.github.zimbrel.qorvel.tv.isCovered
import io.github.zimbrel.qorvel.tv.live.LiveInset
import io.github.zimbrel.qorvel.tv.live.LiveScreen
import io.github.zimbrel.qorvel.tv.live.LiveSource
import io.github.zimbrel.qorvel.tv.live.NOTHING_WATCHED
import io.github.zimbrel.qorvel.tv.live.SAMPLE_ON_AIR
import io.github.zimbrel.qorvel.tv.live.SAMPLE_TIME
import io.github.zimbrel.qorvel.tv.live.openLive
import io.github.zimbrel.qorvel.tv.logo.FakeLogoLoader
import io.github.zimbrel.qorvel.tv.logo.Logo
import io.github.zimbrel.qorvel.tv.logo.LogoLoader
import io.github.zimbrel.qorvel.tv.movies.CatalogueState
import io.github.zimbrel.qorvel.tv.movies.MovieCategory
import io.github.zimbrel.qorvel.tv.movies.MoviePlayerSource
import io.github.zimbrel.qorvel.tv.movies.MoviePosters
import io.github.zimbrel.qorvel.tv.movies.MoviesLoad
import io.github.zimbrel.qorvel.tv.movies.MoviesPlace
import io.github.zimbrel.qorvel.tv.movies.MoviesScreen
import io.github.zimbrel.qorvel.tv.movies.MoviesSource
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.ListOrganizer
import io.github.zimbrel.qorvel.tv.organize.MenuAction
import io.github.zimbrel.qorvel.tv.organize.SameChannels
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.FilmKind
import io.github.zimbrel.qorvel.tv.player.FilmOpening
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.VideoSize
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import io.github.zimbrel.qorvel.tv.reminders.FakeReminders
import io.github.zimbrel.qorvel.tv.reminders.reminderOf
import io.github.zimbrel.qorvel.tv.remote.DefaultMapping
import io.github.zimbrel.qorvel.tv.remote.RemoteControls
import io.github.zimbrel.qorvel.tv.settings.RemoteTroubleDialog
import io.github.zimbrel.qorvel.tv.settings.SETTINGS_TAG
import io.github.zimbrel.qorvel.tv.settings.SETTING_ABOUT_TAG
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.settings.SettingsScreen
import io.github.zimbrel.qorvel.tv.settings.SettingsSource
import io.github.zimbrel.qorvel.tv.tests.CrashExport
import io.github.zimbrel.qorvel.tv.tests.RemoteFileRead
import io.github.zimbrel.qorvel.tv.tests.TestTools
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.language.TRANSLATED_LANGUAGES
import io.github.zimbrel.qorvel.tv.ui.theme.ACCENTS
import io.github.zimbrel.qorvel.tv.ui.theme.CadranBackground
import io.github.zimbrel.qorvel.tv.ui.theme.ChosenColors
import io.github.zimbrel.qorvel.tv.update.UpdateSearch
import io.github.zimbrel.qorvel.tv.vault.VaultAccess
import io.github.zimbrel.qorvel.ui.settings.Setting
import io.github.zimbrel.qorvel.ui.settings.SettingsSection
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
    private val withSame by lazy { ofTwoSources(asksWho = null) }

    /** Nothing that may be missing is, but what comes with a vault. */
    private val withAll by lazy { ofTwoSources(asksWho = false) }

    private val access = object : VaultAccess {
        override suspend fun state(): VaultState = error("not asked")

        override suspend fun prepare(pass: PinPass?): ShownWords? = error("not asked")
    }

    /** What comes with a vault too. */
    private val withAllAndTheVault by lazy { ofTwoSources(asksWho = false, ownSettings = mapOf("audio_languages" to true, "ranking" to true), vault = access) }

    private fun ofTwoSources(asksWho: Boolean?, ownSettings: Map<String, Boolean>? = null, vault: VaultAccess? = null): SettingsSource {
        val more = listOf(ListedSample(21, "Hexa HD", "FR", "general", source = "t"), ListedSample(22, "Info 24", "FR", "news", source = "t"), ListedSample(13, "Mila", "FR", "kids"))
        samplesOfTwo = samples + more
        fun twins(one: ListedSample, other: Channel) = listOf(one.channel, other)
        return sourceWith(
            searchUpdate = { searched },
            asksWho = asksWho,
            ownSettings = ownSettings,
            vault = vault,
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
    private fun sourceWith(
        searchUpdate: (() -> Deferred<UpdateSearch>)?,
        same: Flow<SameChannels?> = flowOf(null),
        proposals: Flow<List<VariantProposal>> = emptyFlow(),
        asksWho: Boolean? = null,
        ownSettings: Map<String, Boolean>? = null,
        vault: VaultAccess? = null,
    ) = SettingsSource(
        ListOrganizer(MenuAction.entries.toSet(), flowOf(hidden), same = same, proposals = proposals) { CompletableDeferred<GestureEnd>(GestureEnd.Done) },
        asksWho = flowOf(asksWho),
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
            exportCrash = { _, onEnded -> CompletableDeferred(SettingEnd.DONE).also { onEnded(CrashExport.Done) } },
            crashFilePath = "Android/data/app.example/files/qorvel-crash.txt",
            lastOpening = MutableStateFlow(FilmOpening(FilmKind.MKV, beforeNetworkMs = 120, beginningMs = 610, indexMs = 240, returnMs = 310, pictureMs = 1_180, requests = 4)),
        ),
        renames = flowOf(
            listOf(
                RenameProposal(Channel("s", "80"), "Cinéma Plus", Channel("s", "81"), "Ciné Plus HD", setOf(SameChannelReason.STREAM, SameChannelReason.LOGO)),
                RenameProposal(ProviderGroup("s", "INFOS"), "INFOS", ProviderGroup("s", "FR | Actualités"), "FR | Actualités", setOf(SameChannelReason.STREAM)),
                RenameProposal(Channel("s", "82"), "Kanal Sport", Channel("s", "83"), "DE: Kanal Sport", setOf(SameChannelReason.NAME)),
            ),
        ),
        interfaces = object : InterfaceChoices {
            override val setting = MutableStateFlow(InterfaceSetting(chosen = null, automatic = AppInterface.TV))
            override suspend fun choose(wanted: AppInterface?) = true
        },
        groups = GroupsSource(
            mode = { GroupMode.COUNTRY },
            chooseMode = { _, _ -> },
            origins = {
                mapOf(
                    samples[0].channel to ChannelOrigins(PlaceOrigin.IPTV_ORG, PlaceOrigin.GENERALIST_LIST),
                    samples[1].channel to ChannelOrigins(PlaceOrigin.CHOSEN, PlaceOrigin.GROUP_OR_NAME),
                )
            },
            corrections = { GroupCorrections(name = null, country = "FR", theme = null, deliveredName = "all") },
        ),
        ownSettings = flowOf(ownSettings),
        setOwn = { _, _ -> CompletableDeferred(SettingEnd.DONE) },
        vault = vault,
    )

    @Composable
    private fun Settings(
        level: RenderLevel = RenderLevel.STANDARD,
        language: String = "fr",
        direction: LayoutDirection = LayoutDirection.Ltr,
        scale: Float = 1f,
        isPlaying: Boolean = false,
        source: SettingsSource = this.source,
        over: Over? = null,
        inset: LiveInset? = GUIDE_INSET.takeIf { isPlaying },
    ) = InterfaceLanguage(language) {
        CompositionLocalProvider(LocalLayoutDirection provides direction, LocalDensity provides Density(LocalDensity.current.density, scale)) {
            AppScreen(colors.collectAsState().value) {
                Box {
                    if (isPlaying) Playing(level, if (over == Over.LIST) LIST_INSET else GUIDE_INSET)
                    over?.let { Under(it, level, isPlaying) }
                    SettingsScreen(source, level, onTop = {}, profile = "Léa", onProfiles = {}, isChild = false, onSources = {}, lists = remember { listsOf(if (source === this@SettingsScreenshotTest.source) samples else samplesOfTwo) }, inset = inset)
                }
            }
        }
    }

    /** What the panel is over, as it was left: on its groups, without the remote. */
    private enum class Over { LIST, GUIDE, MOVIES }

    @Composable
    private fun Under(screen: Over, level: RenderLevel, isPlaying: Boolean) {
        val lists = remember { listsOf(GuideSamples.channels, favourites = listOf(12, 4)) }
        val on = GuideSamples.channel(11)
        when (screen) {
            Over.LIST -> ChannelListScreen(
                lists, ChannelListState(ChannelRanking.COUNTRY, ChannelListFocus.GROUPS, on),
                remember {
                    ChannelListSource(
                        onAir = { _, _ -> flowOf(SAMPLE_ON_AIR) },
                        programmes = { channel, _ -> flowOf(GuideSamples.programmesOf(channel)) },
                        logoUrl = { null },
                        logos = { FakeLogoLoader() },
                        clock = object : Clock { override fun now() = SAMPLE_TIME },
                        renderLevel = flowOf(level),
                        organizer = NOTHING_CHANGES,
                        guide = guideOf(GuideSamples::programmesOf),
                    )
                },
                onPlay = { _, _ -> }, onClose = {}, hasRemote = false, inset = LIST_INSET, isWindowEmpty = !isPlaying,
            )
            Over.GUIDE -> GuideScreen(
                lists, ChannelRanking.COUNTRY, on, null, remember { guideSource(level) }, onPlay = { _, _ -> }, onReplay = { _, _, _ -> }, onTop = {},
                inset = GUIDE_INSET, isWindowEmpty = !isPlaying, hasRemote = false, isUnderPanel = true,
            )
            Over.MOVIES -> MoviesScreen(remember { movies() }, level, remember { MoviesPlace() }, onTop = {}, hasRemote = false, onPlay = { _, _ -> })
        }
    }

    private fun movies(): MoviesSource {
        val titles = listOf("Alpha, la suite", "Beta", "Le long voyage", "Delta", "Epsilon", "Zeta au loin", "Eta", "Thêta", "Iota", "Kappa et les siens", "Lambda", "Mu")
            .mapIndexed { at, name -> MovieEntry("$at", name, "1", "mkv") }
        val posters = object : LogoLoader {
            override fun cached(logo: Logo, px: Int) = poster(logo.address.substringAfterLast('/').toInt())
            override suspend fun load(logo: Logo, px: Int, beforeAsking: suspend () -> Unit) = cached(logo, px)
        }
        return MoviesSource(
            catalogue = flowOf(CatalogueState(MoviesHeld.Whole(null), MoviesLoad.LOADED)),
            categories = { listOf(MovieCategory("1", "Action"), MovieCategory("2", "Drame"), MovieCategory("3", "Comédie")) },
            inCategory = { _, _ -> flowOf(MoviePage(titles, isWhole = true)) },
            sorting = null,
            begun = flowOf(emptyList()),
            resumeOf = { null },
            posters = MoviePosters({ posters }) { Logo.of("http://poster.invalid/${it.key}") },
            detailsOf = { null },
            toldOf = { null },
            player = MoviePlayerSource({ FakePlaybackEngine() }, { _, _ -> error("no stream here") }, { _, _, _ -> }, {}, { null }, emptyFlow()),
            leaveBegun = { { true } },
            lists = null,
            organizer = null,
        )
    }

    private fun poster(seed: Int): ImageBitmap {
        val bitmap = Bitmap.createBitmap(200, 300, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.HSVToColor(floatArrayOf(seed * 47f % 360, 0.55f, 0.55f)))
        canvas.drawCircle(100f, 120f, 50f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.HSVToColor(floatArrayOf((seed * 47f + 160) % 360, 0.45f, 0.85f)) })
        return bitmap.asImageBitmap()
    }

    @Composable
    private fun Playing(level: RenderLevel, inset: LiveInset) = LiveScreen(
        remember { listsOf(samples) }, ChannelRanking.COUNTRY, remember { MutableStateFlow(openLive(samples.first().channel)) },
        LiveSource(
            itemOf = { PlaybackItem("http://stream.invalid/1") },
            onAir = { _, _ -> flowOf(SAMPLE_ON_AIR) },
            clock = object : Clock { override fun now() = SAMPLE_TIME },
            renderLevel = flowOf(level),
            engine = { FakePlaybackEngine<Surface>().also { engine = it } },
            watched = NOTHING_WATCHED,
        ),
        onList = {}, onLeave = {}, inset = inset,
    )

    private fun press(keys: List<Key>) = keys.forEach { key ->
        // The screens of the former languages are still there.
        compose.onAllNodes(isFocused()).onLast().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    /**
     * From the sections as they open to the line of [setting], those that show here being counted; [into] goes from the sections to the first entry: OK does
     * right to left, where Right leaves the settings.
     */
    private fun toThe(setting: Setting, into: Key = Key.DirectionRight) {
        val section = SettingsSection.of(setting)
        val shown = section.settings.filter { it == setting || it !in NOT_ALWAYS_THERE }
        press(List(section.ordinal) { Key.DirectionDown } + into + List(shown.indexOf(setting)) { Key.DirectionDown })
    }

    private fun open(setting: Setting, into: Key = Key.DirectionRight) {
        toThe(setting, into)
        press(listOf(Key.DirectionCenter))
    }

    private fun toTheReminders(into: Key = Key.DirectionRight) = open(Setting.REMINDERS, into)

    private fun toTheGaps() = open(Setting.NO_GUIDE)

    /** What [act] brings is read in the background: one more of it than the screens of the former languages have. */
    private fun untilOneMore(of: SemanticsMatcher, act: () -> Unit) {
        fun count() = compose.onAllNodes(of).fetchSemanticsNodes(atLeastOneRootRequired = false).size
        val before = count()
        act()
        compose.waitUntil(TIMEOUT_MS) { count() > before }
    }

    private fun toTheGroups(into: Key = Key.DirectionRight) =
        untilOneMore(hasTestTag(GROUPS_CURSOR_TAG)) { open(Setting.GROUPS, into) }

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

    private fun toTheRenames() = open(Setting.RENAMES)

    private fun toTheInterfaces() = open(Setting.INTERFACE)

    private fun toTheLanguages() = open(Setting.LANGUAGE)

    private fun toTheLevels() = open(Setting.EFFECTS)

    private fun toTheColours(into: Key = Key.DirectionRight) = open(Setting.COLORS, into)

    /** On 3 %. */
    private fun toTheMargins() {
        open(Setting.MARGIN)
        press(List(3) { Key.DirectionDown })
    }

    private fun toTheApplication() = toThe(Setting.UPDATE)

    /** On the row of the red key, under Live. */
    private fun toTheRed(into: Key = Key.DirectionRight) {
        open(Setting.BUTTONS, into)
        press(List(11) { Key.DirectionDown })
    }

    /** The sections, over the list on a channel that plays. */
    @Test
    fun overTheList() = screenshots("settings-over-list", ::settled) { level -> Settings(level, isPlaying = true, over = Over.LIST) }

    @Test
    fun aSectionOverTheList() = screenshots("settings-over-list-section", { settled(); toThe(Setting.AUDIO) }) { level -> Settings(level, isPlaying = true, over = Over.LIST) }

    @Test
    fun overTheListInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language -> screenshot("settings-over-list-$language") { Settings(language = language, over = Over.LIST) } }

    @Test
    fun overTheListInLargeTexts() {
        screenshot("settings-over-list-large") { Settings(language = "de", scale = 2f, over = Over.LIST) }
        screenshot("settings-over-list-section-large", { toThe(Setting.SUBTITLES) }) { Settings(language = "de", scale = 2f, over = Over.LIST) }
    }

    @Test
    fun overTheListRightToLeft() {
        screenshot("settings-over-list-rtl") { Settings(direction = LayoutDirection.Rtl, over = Over.LIST) }
        screenshot("settings-over-list-section-rtl", { toThe(Setting.RANKING, into = Key.DirectionLeft) }) { Settings(direction = LayoutDirection.Rtl, over = Over.LIST) }
    }

    /** Whose help is that of the panel, not another one under it. */
    @Test
    fun overTheGuide() = screenshot("settings-over-guide", ::settled) { Settings(isPlaying = true, over = Over.GUIDE) }

    @Test
    fun overTheMovies() = screenshots("settings-over-movies", {
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasText("Beta"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        compose.mainClock.advanceTimeBy(1_000)
    }) { level -> Settings(level, over = Over.MOVIES) }

    /** The picture is there, and the remote rests. */
    private fun settled() {
        engine.offerVideoSize(VideoSize(1920, 1080))
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
    }

    @Test
    fun onASection() = screenshots("settings") { level -> Settings(level) }

    /** On the tab [number] of what the remote does, and on the line after [lines] others; [into] as for the groups. */
    private fun toTheGestures(number: Int, lines: Int = 0, into: Key = Key.DirectionRight) =
        run { open(Setting.GESTURE_HELP, into); press(List(number) { Key.DirectionRight } + List(lines) { Key.DirectionDown }) }

    @Test
    fun theGestures() = screenshots("settings-help", { toTheGestures(0) }) { level -> Settings(level) }

    @Test
    fun theGesturesFurtherDown() = screenshot("settings-help-live-end", { toTheGestures(0, lines = 40) }) { Settings() }

    @Test
    fun theGesturesOfEachScreen() = listOf("replay", "list", "guide", "movies", "search", "settings").forEachIndexed { index, name ->
        screenshot("settings-help-$name", { toTheGestures(index + 1) }) { Settings() }
    }

    @Test
    fun theGesturesInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("settings-help-$language", { toTheGestures(0, lines = 5) }) { Settings(language = language, isPlaying = true) }
    }

    @Test
    fun theGesturesOfTheListInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("settings-help-list-$language", { toTheGestures(2, lines = 5) }) { Settings(language = language, isPlaying = true) }
    }

    /** With what is said of its bar, where Back is not that of the other screens. */
    @Test
    fun theGesturesOfAReplayInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("settings-help-replay-$language", { toTheGestures(1, lines = 5) }) { Settings(language = language, isPlaying = true) }
    }

    @Test
    fun theGesturesOfAReplayInLargeTexts() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("settings-help-replay-large-$language", { toTheGestures(1, lines = 5) }) { Settings(language = language, scale = 2f, isPlaying = true) }
    }

    /** With what is said of the sheet of a programme. */
    @Test
    fun theGesturesOfTheGuideInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("settings-help-guide-$language", { toTheGestures(3, lines = 5) }) { Settings(language = language, isPlaying = true) }
    }

    @Test
    fun theGesturesOfTheMoviesInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("settings-help-movies-$language", { toTheGestures(4, lines = 5) }) { Settings(language = language, isPlaying = true) }
    }

    @Test
    fun theGesturesOfTheMoviesInLargeTexts() = screenshot("settings-help-movies-large", { toTheGestures(4, lines = 5) }) { Settings(language = "de", scale = 2f, isPlaying = true) }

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

    /** With all they can hold, beside a channel that plays, the remote on their last setting. */
    private fun sections(name: String, language: String, scale: Float = 1f) = SettingsSection.entries.forEach { section ->
        screenshot("settings-section-${section.name.lowercase()}-$name", { toTheLastOf(section) }) { Settings(language = language, scale = scale, isPlaying = true, source = withAll) }
    }

    /** What the sources have in common is looked for in the background. */
    private fun toTheLastOf(section: SettingsSection) {
        press(List(section.ordinal) { Key.DirectionDown })
        press(listOf(Key.DirectionRight))
        if (section == SettingsSection.ORGANISE) awaitTheSame()
        press(List((section.settings - WITH_A_VAULT).size - 1) { Key.DirectionDown })
    }

    @Test
    fun theSectionsInFrench() = sections("fr", "fr")

    @Test
    fun theSectionsInTheLongestLanguages() = listOf("de", "nl").forEach { sections(it, it) }

    @Test
    fun theSectionsInLargeTexts() = listOf("fr", "de").forEach { sections("$it-large", it, scale = 2f) }

    @Test
    fun rightToLeft() = screenshot("settings-rtl", { toThe(Setting.UPDATE, into = Key.DirectionLeft) }) { Settings(direction = LayoutDirection.Rtl) }

    /**
     * Each section, then each setting under the remote in turn, with all they can hold: nothing is to scroll but in large texts, where the line under the remote is whole
     * all the same, no word is cut, and what is said of the setting is whole above the bottom of the panel. Back on the first one, the title above it shows.
     */
    @Test
    fun everySettingShowsInThePanelInEachLanguage() = everyShows(withAll, Setting.entries - WITH_A_VAULT)

    @Test
    fun soDoesWhatComesWithAVault() = everyShows(withAllAndTheVault, Setting.entries)

    private fun everyShows(source: SettingsSource, settings: List<Setting>) {
        for (language in TRANSLATED_LANGUAGES) for (scale in listOf(1f, 2f)) {
            val where = "$language $scale"
            show { Settings(language = language, scale = scale, source = source, inset = GUIDE_INSET) }
            compose.waitForIdle()
            var lines = 0
            for (section in SettingsSection.entries) {
                checkWhole("$where, $section", mayScroll = scale > 1f, hasAbout = false)
                press(listOf(Key.DirectionRight))
                if (section == SettingsSection.ORGANISE) awaitTheSame()
                val seen = mutableSetOf<String>()
                while (true) {
                    val title = compose.onAllNodes(isFocused()).onLast().fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
                    if (!seen.add(title)) break
                    lines++
                    checkWhole("$where, $title", mayScroll = scale > 1f, hasAbout = true)
                    press(listOf(Key.DirectionDown))
                }
                press(List(seen.size - 1) { Key.DirectionUp })
                inThePanel(SCROLLS).forEach { assertEquals("$where, $section: what is above its first line", 0f, it.config[SemanticsProperties.VerticalScrollAxisRange].value()) }
                press(listOf(Key.DirectionLeft, Key.DirectionDown))
            }
            // The small window is that of the phones.
            assertEquals(where, settings.size - 1, lines)
        }
    }

    /** Of the settings that show, those of the former languages being there still. */
    private fun inThePanel(matcher: SemanticsMatcher): List<SemanticsNode> {
        val root = compose.onAllNodes(isRoot()).onLast().fetchSemanticsNode()
        return compose.onAllNodes(matcher and hasAnyAncestor(hasTestTag(SETTINGS_TAG)), useUnmergedTree = true).fetchSemanticsNodes().filter { it.root == root.root && !it.isCovered() }
    }

    /** @param hasAbout the remote is on a setting, and not on a section. */
    private fun checkWhole(where: String, mayScroll: Boolean, hasAbout: Boolean) {
        if (!mayScroll) inThePanel(SCROLLS).forEach {
            assertEquals("$where: it scrolls", 0f, it.config[SemanticsProperties.VerticalScrollAxisRange].maxValue())
        }
        val line = compose.onAllNodes(isFocused()).onLast().fetchSemanticsNode()
        assertEquals("$where: its line is cut", line.size.height.toFloat(), line.boundsInRoot.height, 1f)
        val density = compose.density.density
        val bottom = compose.onAllNodes(isRoot()).onLast().fetchSemanticsNode().size.height - 14 * density
        val about = inThePanel(hasTestTag(SETTING_ABOUT_TAG))
        assertEquals(where, if (hasAbout) 1 else 0, about.size)
        about.forEach { assertTrue("$where: too long", it.children.last().boundsInRoot.bottom <= bottom) }
        inThePanel(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult)).forEach { node ->
            val text = mutableListOf<TextLayoutResult>().also { results -> compose.runOnUiThread { node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results) } }.single()
            val its = text.layoutInput.text.text
            assertFalse("$where: « $its » is cut", text.hasVisualOverflow)
            for (line in 0..<text.lineCount - 1) {
                assertFalse("$where: « $its » is cut", text.isLineEllipsized(line))
                assertTrue("$where: a word of « $its » is cut", its[text.getLineEnd(line) - 1] in " -/")
            }
        }
    }

    /** The remote on the other one, as the user is about to choose it. */
    @Test
    fun theInterfacesInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("settings-interface-$language", { toTheInterfaces(); press(listOf(Key.DirectionDown, Key.DirectionDown)) }) { Settings(language = language) }
    }

    @Test
    fun theInterfacesInLargeTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("settings-interface-large", ::toTheInterfaces) { Settings(language = "de", scale = 2f) }
    }

    @Test
    fun theLanguagesInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("settings-language-$language", ::toTheLanguages) { Settings(language = language) }
    }

    @Test
    fun theLanguagesInLargeTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("settings-language-large", ::toTheLanguages) { Settings(language = "de", scale = 2f) }
    }

    private val toTheAudio = { open(Setting.AUDIO) }

    private val toTheSubtitles = { open(Setting.SUBTITLES) }

    @Test
    fun theAudioInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language -> screenshot("settings-audio-$language", toTheAudio) { Settings(language = language) } }

    @Test
    fun theSubtitlesInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language -> screenshot("settings-subtitles-$language", toTheSubtitles) { Settings(language = language) } }

    @Test
    fun theSubtitlesInLargeTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("settings-subtitles-large", toTheSubtitles) { Settings(language = "de", scale = 2f) }
    }

    private val toTheIdleStop = { open(Setting.IDLE_STOP) }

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
    fun theButtons() = screenshots("settings-remote", ::toTheRed) { level -> Settings(level) }

    @Test
    fun theButtonsInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language -> screenshot("settings-remote-$language", ::toTheRed) { Settings(language = language, isPlaying = true) } }

    @Test
    fun theButtonsRightToLeft() = screenshot("settings-remote-rtl", { toTheRed(Key.DirectionCenter) }) { Settings(direction = LayoutDirection.Rtl) }

    @Test
    fun theButtonsInLargeTexts() = screenshot("settings-remote-large", ::toTheRed) { Settings(language = "de", scale = 2f, isPlaying = true) }

    private val toTheLearning = { toTheRed(); press(List(4) { Key.DirectionDown } + Key.DirectionCenter) }

    private val toTheLearned = { toTheLearning(); press(listOf(Key(RemoteKeys.COLOURS.first())) + List(3) { Key.DirectionDown }) }

    private val toTheProtected = { open(Setting.BUTTONS); press(List(2) { Key.DirectionRight } + Key.DirectionCenter) }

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
        open(Setting.BUTTONS)
        press(listOf(Key.DirectionUp, Key.DirectionRight, Key.DirectionDown))
        press(List(5) { Key.DirectionDown } + listOf(Key.DirectionLeft, Key.DirectionCenter))
    }

    @Test
    fun aLongBackInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language -> screenshot("settings-remote-long-back-$language", toTheLongBack) { Settings(language = language) } }

    @Test
    fun aLongBackInLargeTexts() = screenshot("settings-remote-long-back-large", toTheLongBack) { Settings(language = "de", scale = 2f) }

    private val toTheImport = { toThe(Setting.IMPORT_BUTTONS) }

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
    fun theDelaysInFrench() = screenshot("settings-remote-delay-fr", { open(Setting.DOUBLE_PRESS) }) { Settings() }

    @Test
    fun theExportOfTheChannelsInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("settings-channels-export-$language", { open(Setting.EXPORT_CHANNELS); assertTellsAll(language) }) {
            Settings(language = language)
        }
        show { Settings(language = language, scale = 2f) }
        compose.waitForIdle()
        open(Setting.EXPORT_CHANNELS)
        assertTellsAll("$language, in large texts")
    }

    /** The longest of what is told in the panel, where the file is and what becomes of it. */
    private fun assertTellsAll(where: String) {
        val told = compose.onAllNodes(hasText("qorvel-channels.csv", substring = true), useUnmergedTree = true).onLast().fetchSemanticsNode()
        val text = mutableListOf<TextLayoutResult>().also { results -> compose.runOnUiThread { told.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results) } }.single()
        assertFalse("$where: « ${text.layoutInput.text.text} » is cut", text.hasVisualOverflow)
    }

    @Test
    fun theClearRecentQuestionInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("settings-clear-recent-ask-$language", { open(Setting.CLEAR_RECENT) }) { Settings(language = language) }
    }

    @Test
    fun theHiddenItems() = screenshots("settings-hidden", { open(Setting.HIDDEN_ITEMS) }) { level -> Settings(level) }

    @Test
    fun theHiddenItemsInLargeTexts() = screenshot("settings-hidden-large", { open(Setting.HIDDEN_ITEMS) }) { Settings(language = "de", scale = 2f) }

    @Test
    fun theReminders() = screenshots("settings-reminders", { toTheReminders() }) { level -> Settings(level) }

    @Test
    fun theRemindersInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language -> screenshot("settings-reminders-$language", { toTheReminders() }) { Settings(language = language) } }

    @Test
    fun theRemindersInLargeTexts() = screenshot("settings-reminders-large", { toTheReminders() }) { Settings(language = "de", scale = 2f) }

    private fun toADeletedReminder(into: Key = Key.DirectionRight) {
        toTheReminders(into)
        press(listOf(Key.DirectionDown, Key.DirectionCenter))
    }

    @Test
    fun aReminderThatWasDeleted() = screenshot("settings-reminder-deleted", { toADeletedReminder() }) { Settings() }

    @Test
    fun aReminderThatWasDeletedInLargeTexts() = screenshot("settings-reminder-deleted-large", { toADeletedReminder() }) { Settings(language = "de", scale = 2f) }

    @Test
    fun aReminderThatWasDeletedFromRightToLeft() = screenshot("settings-reminder-deleted-rtl", { toADeletedReminder(into = Key.DirectionCenter) }) { Settings(direction = LayoutDirection.Rtl) }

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

    /** Their entry is there once what the sources have in common was read, in the background; those of the former languages are still there. */
    private fun awaitTheSame() {
        val title = hasText("Chaînes en double") or hasText("Duplicate channels") or hasText("Doppelte Sender") or hasText("Canales duplicados") or hasText("Dubbele zenders")
        val screens = compose.onAllNodes(hasTestTag(SETTINGS_TAG)).fetchSemanticsNodes().size
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(title and hasText("1", substring = true)).fetchSemanticsNodes().size >= screens.coerceAtMost(1) }
        compose.waitForIdle()
    }

    private fun toTheSameEntry() {
        press(List(SettingsSection.ORGANISE.ordinal) { Key.DirectionDown })
        press(listOf(Key.DirectionRight))
        awaitTheSame()
        press(List(SettingsSection.ORGANISE.settings.indexOf(Setting.SAME_CHANNELS)) { Key.DirectionDown })
    }

    private fun toTheSame() {
        toTheSameEntry()
        press(listOf(Key.DirectionCenter))
    }

    /** With a vault: this device keeps two of them for itself. */
    private val shared = sourceWith(searchUpdate = { searched }, ownSettings = mapOf("audio_languages" to true, "ranking" to true))

    /** On the entry that is there with a vault alone, then in it, on what the device keeps; [into] as for the others. */
    private fun toTheShared() = toThe(Setting.OWN_SETTINGS)

    private fun toTheOwn(into: Key = Key.DirectionRight) = open(Setting.OWN_SETTINGS, into)

    @Test
    fun theAccountsWithAVault() = screenshot("settings-accounts-vault", { toTheShared() }) { Settings(source = shared) }

    /** On the entry of the vault, which no version offers yet. */
    @Test
    fun theVaultInEachLanguage() {
        val source = sourceWith(searchUpdate = { searched }, ownSettings = mapOf("audio_languages" to true, "ranking" to true), vault = access)
        TRANSLATED_LANGUAGES.forEach { language ->
            screenshot("settings-vault-$language", { toThe(Setting.VAULT) }) { Settings(language = language, source = source) }
        }
    }

    @Test
    fun whatTheDeviceKeeps() = screenshots("settings-own", { toTheOwn() }) { level -> Settings(level, source = shared) }

    @Test
    fun whatTheDeviceKeepsInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language -> screenshot("settings-own-$language", { toTheOwn() }) { Settings(language = language, source = shared) } }

    @Test
    fun whatTheDeviceSharesFurtherDown() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("settings-own-shared-$language", { toTheOwn(); press(List(4) { Key.DirectionDown } + Key.DirectionCenter) }) { Settings(language = language, source = shared) }
    }

    @Test
    fun whatTheDeviceKeepsInLargeTexts() = screenshot("settings-own-large", { toTheOwn() }) { Settings(language = "de", scale = 2f, source = shared) }

    @Test
    fun whatTheDeviceKeepsRightToLeft() = screenshot("settings-own-rtl", { toTheOwn(into = Key.DirectionCenter) }) { Settings(direction = LayoutDirection.Rtl, source = shared) }

    @Test
    fun theChannelsOfTwoSources() = screenshots("settings-same", { toTheSame() }) { level -> Settings(level, source = withSame) }

    @Test
    fun theChannelsOfTwoSourcesInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("settings-same-$language", { toTheSame() }) { Settings(language = language, source = withSame) }
    }

    @Test
    fun answeringForTwoSourcesInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("settings-same-ask-$language", { toTheSame(); press(listOf(Key.DirectionCenter)) }) { Settings(language = language, source = withSame) }
    }

    @Test
    fun separatingTwoSourcesInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("settings-same-separate-$language", { toTheSame(); press(listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionCenter)) }) { Settings(language = language, source = withSame) }
    }

    @Test
    fun theChannelsOfTwoSourcesInLargeTexts() = screenshot("settings-same-large", { toTheSame() }) { Settings(language = "de", scale = 2f, source = withSame) }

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
        screenshot("settings-copy-$language", { open(Setting.DAMAGED_COPY) }) { Settings(language = language) }
    }

    private fun toTheSearch() = open(Setting.UPDATE)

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
        compose.onNode(hasText("Version installée : 1.2.3 (120).")).assertExists()
        compose.onNode(hasText("Versions de test")).assertDoesNotExist()
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
        val SCROLLS = SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)

        /** The settings that show on some devices, or with some sources, alone. */
        val WITH_A_VAULT = setOf(Setting.VAULT, Setting.OWN_SETTINGS)
        val NOT_ALWAYS_THERE = setOf(Setting.SMALL_WINDOW, Setting.SAME_CHANNELS, Setting.WHO_WATCHES) + WITH_A_VAULT
        val GUIDE = listOf("Hexa HD", "Hexa Plus", "Info 24", "Kanal Sport", "Nuit")
    }
}
