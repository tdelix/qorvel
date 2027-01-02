package io.github.zimbrel.qorvel.tv.screenshot

import android.app.Application
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.db.HiddenItem
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.db.ReminderState
import io.github.zimbrel.qorvel.core.db.ShownProgramme
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.epg.VariantProposal
import io.github.zimbrel.qorvel.core.epg.VariantReason
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelCorrections
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.EffectivePlaylist
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.PlaylistChannel
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.core.overlay.Variant
import io.github.zimbrel.qorvel.tv.channels.CHANNEL_LIST_TAG
import io.github.zimbrel.qorvel.tv.channels.ChannelListFocus
import io.github.zimbrel.qorvel.tv.channels.ChannelListScreen
import io.github.zimbrel.qorvel.tv.channels.ChannelListSource
import io.github.zimbrel.qorvel.tv.channels.ChannelListState
import io.github.zimbrel.qorvel.tv.channels.InsetShows
import io.github.zimbrel.qorvel.tv.channels.LIST_INSET
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.guideOf
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.channels.withQualities
import io.github.zimbrel.qorvel.tv.live.SAMPLE_TIME
import io.github.zimbrel.qorvel.tv.logo.FakeLogoLoader
import io.github.zimbrel.qorvel.tv.logo.Logo
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.ListOrganizer
import io.github.zimbrel.qorvel.tv.organize.MenuAction
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.organize.SameChannels
import io.github.zimbrel.qorvel.tv.rail.MainRail
import io.github.zimbrel.qorvel.tv.rail.RailEntry
import io.github.zimbrel.qorvel.tv.reminders.FakeReminders
import io.github.zimbrel.qorvel.tv.reminders.reminderOf
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.language.TRANSLATED_LANGUAGES
import io.github.zimbrel.qorvel.tv.ui.theme.ACCENTS
import io.github.zimbrel.qorvel.tv.ui.theme.CadranBackground
import io.github.zimbrel.qorvel.tv.ui.theme.ChosenColors
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.flowOf
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowDialog

/** The list of the channels at each render level, in its three rankings, with a fictive list. */
@OptIn(ExperimentalTestApi::class)
class ChannelListScreenshotTest : ScreenshotTest() {

    private val titles = mapOf(
        1 to "Questions pour tous", 2 to "Le Point éco", 3 to "Rugby : le Tournoi", 4 to "Football : Liège – Gand", 5 to "Mila et le dragon",
        11 to "Le Quiz du soir", 12 to "Le Journal", 13 to "Rugby : le Tournoi", 14 to "Orbitale", 15 to "La Route du sel",
        101 to "Atelier bois", 102 to "Le Journal", 103 to "Rugby : le Tournoi", 104 to "Chez Mila", 106 to "Handball : la finale", 107 to "Jardins secrets", 113 to "Le Point éco", 114 to "Le Point éco, les invités de la semaine et leurs questions en direct", 115 to "Marées hautes", 12_345 to "La Grande Traversée des Alpes à pied, de Nice à Saint-Gingolph",
    )

    private val allTitles get() = titles + EVENING_TITLES.mapIndexedNotNull { rank, (_, title) -> title?.let { 201 + rank to it } }

    private fun programme(from: Int, to: Int, title: String?) = ListedProgramme(SAMPLE_TIME + from.minutes, SAMPLE_TIME + to.minutes, title)

    private val evening = listOf(
        programme(-176, -116, "Le Film du soir"), programme(-116, -71, "Talents"), programme(-71, -11, "Cuisine à quatre"), programme(-11, 19, "Le Quiz du soir"),
        programme(19, 49, "Les Voisins"), programme(49, 139, "Questions pour tous"), programme(139, 200, "Variétés du samedi"),
    )

    @Composable
    private fun Listed(
        ranking: ChannelRanking = ChannelRanking.COUNTRY,
        focus: ChannelListFocus = ChannelListFocus.CHANNELS,
        number: Int = 11,
        programmeStart: Long? = null,
        level: RenderLevel = RenderLevel.STANDARD,
        language: String = "fr",
        samples: List<ListedSample> = SAMPLES,
        programmes: List<ListedProgramme> = evening,
        direction: LayoutDirection = LayoutDirection.Ltr,
        hidden: List<HiddenItem> = emptyList(),
        personal: Map<String, List<Int>> = emptyMap(),
        favourites: List<Int> = listOf(12, 4, 23, 14),
        corrections: ChannelCorrections? = null,
        reminders: FakeReminders = FakeReminders(),
        colors: ChosenColors = ChosenColors(),
        qualitiesOf: Int? = null,
        marks: Map<Int, String> = emptyMap(),
        recent: List<Int> = emptyList(),
        group: String? = null,
        isUnderTheRail: Boolean = false,
        inWindow: Int? = null,
        hasNext: Boolean = true,
        showsNumbers: Boolean = true,
        playlists: List<EffectivePlaylist> = emptyList(),
        logos: Map<Int, ImageBitmap> = emptyMap(),
        same: VariantProposal? = null,
        channels: (Map<Channel, EffectiveChannel>) -> Map<Channel, EffectiveChannel> = { it },
    ) = InterfaceLanguage(language) {
        CompositionLocalProvider(LocalLayoutDirection provides direction) { AppScreen(colors) {
            var watched by remember { mutableStateOf(recent.map { number -> samples.single { it.number == number }.channel }) }
            ChannelListScreen(
                lists = remember(watched) { listsOf(if (playlists.isEmpty()) samples else samples + ORAGE, favourites = favourites, personal = personal, showsNumbers = showsNumbers, playlists = playlists, channels = { withMarks(qualitiesOf?.let { number -> withQualities(it, number) } ?: channels(it), marks).mapValues { (_, its) -> its.copy(isProviderNumber = true) } })
                        .withRecent(watched)
                },
                initial = ChannelListState(ranking, focus, samples.single { it.number == number }.channel, group, programmeStart = programmeStart),
                source = remember {
                    ChannelListSource(
                        onAir = { channel, _ -> flowOf(onAir(channel, hasNext)) },
                        programmes = { _, _ -> flowOf(programmes) },
                        logoUrl = { channel -> channel.key.takeIf { it.toInt() in logos }?.let(::logoAddress) },
                        logos = { FakeLogoLoader(logos.entries.associate { (number, picture) -> checkNotNull(Logo.of(logoAddress("$number"))) to picture }) },
                        clock = object : Clock { override fun now() = SAMPLE_TIME },
                        renderLevel = flowOf(level),
                        organizer = ListOrganizer(MenuAction.entries.toSet(), flowOf(hidden), { corrections }, same = flowOf(same?.let { SameChannels(emptyList(), SOURCE_NAMES) }), proposals = flowOf(listOfNotNull(same))) { gesture ->
                            if (gesture is OrganizeGesture.RemoveFromRecent) watched = watched - gesture.channels
                            CompletableDeferred<GestureEnd>(GestureEnd.Done)
                        },
                        reminders = reminders.source,
                        guide = guideOf { channel -> listOfNotNull(allTitles[channel.key.toInt()]?.let { title -> timesOf(channel).let { (from, to) -> programme(from, to, title) } }) },
                        providers = flowOf(SOURCE_NAMES),
                    )
                },
                onPlay = { _, _ -> },
                onClose = {},
                hasRemote = !isUnderTheRail,
                inset = LIST_INSET,
                shown = inWindow?.let { number -> InsetShows(samples.single { it.number == number }.channel, replayStart = null) },
                // What plays is not drawn here: the window tells the channel under the remote.
                isWindowEmpty = true,
            )
            if (isUnderTheRail) MainRail(RailEntry.TV, "Léa", level, onOpen = {}, onScreen = {}, onQuit = {}, isInBand = true)
        } }
    }

    private fun openMenu() {
        // The screens of the former languages are still there.
        compose.onAllNodesWithTag(CHANNEL_LIST_TAG).onLast().performKeyInput { pressKey(Key.DirectionCenter, pressDurationMillis = 700) }
        compose.waitForIdle()
    }

    private fun choose(index: Int) {
        openMenu()
        goTo(index)
    }

    /** What the sources have in common is looked for in the background, once a menu is open. */
    private fun openMenuOfTwo() {
        fun count() = compose.onAllNodes(hasText("Orage", substring = true)).fetchSemanticsNodes().size
        val before = count()
        openMenu()
        compose.waitUntil(5_000) { count() > before }
    }

    /** OK on the entry at [index] of the open menu. */
    private fun goTo(index: Int) {
        compose.onAllNodesWithTag(CHANNEL_LIST_TAG).onLast().performKeyInput {
            repeat(index) { pressKey(Key.DirectionDown) }
            pressKey(Key.DirectionCenter)
        }
        compose.waitForIdle()
    }

    /** One channel of the list that another source has too. */
    private val elsewhere = ListedSample(9_000, SAMPLES.single { it.number == 11 }.name, "FR", "general", source = "t")
    private val isElsewhere = VariantProposal(listOf(SAMPLES.single { it.number == 11 }.channel, elsewhere.channel), VariantReason.NAME)

    @Test
    fun theMenuOfAChannelOfTwoSourcesInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("list-menu-also-at-$language", ::openMenuOfTwo) { Listed(language = language, samples = SAMPLES + elsewhere, same = isElsewhere) }
    }

    @Test
    fun answeringForAChannelOfTwoSources() = screenshot("list-same-ask", { openMenuOfTwo(); goTo(20) }) { Listed(samples = SAMPLES + elsewhere, same = isElsewhere) }

    private fun chooseFirstEntry() = choose(0)

    /** The entry that hides the channel, after favourites, playlists, new group, name, logo and move. */
    private fun hideChannel() {
        choose(6)
        press(listOf(Key.DirectionCenter))
    }

    /** The entry before it, then a channel moved by [down] places. */
    private fun moveChannel(down: Int) {
        choose(5)
        compose.onAllNodesWithTag(CHANNEL_LIST_TAG).onLast().performKeyInput { repeat(down) { pressKey(Key.DirectionDown) } }
        compose.waitForIdle()
    }

    /** Its last entry, [down] lines below in the panel. */
    private fun openHiddenItems(down: Int = 0) {
        choose(20)
        compose.onAllNodesWithTag(CHANNEL_LIST_TAG).onLast().performKeyInput { repeat(down) { pressKey(Key.DirectionDown) } }
        compose.waitForIdle()
    }

    private fun onAir(channel: Channel, hasNext: Boolean): OnAir {
        val number = channel.key.toInt()
        val title = allTitles[number] ?: return OnAir.NOTHING
        val (from, to) = timesOf(channel)
        val next = ShownProgramme(SAMPLE_TIME + to.minutes, SAMPLE_TIME + (to + 60).minutes, "La Grande Évasion du chat", null, emptyList())
        return OnAir("g", ShownProgramme(SAMPLE_TIME + from.minutes, SAMPLE_TIME + to.minutes, title, null, emptyList()), listOfNotNull(next.takeIf { hasNext }))
    }

    /** Its programme on air, in minutes from now: no two lines that follow each other have the same. */
    private fun timesOf(channel: Channel): Pair<Int, Int> = TIMES[channel.key.toInt() % TIMES.size]

    @Test
    fun inTheColoursTheViewerChose() = screenshot("channel-list-colours") { Listed(colors = ChosenColors(ACCENTS[8], CadranBackground.INK)) }

    @Test
    fun byCountryOnAChannel() = screenshots("list-country") { level -> Listed(level = level) }

    /** Every line says when its programme starts and ends, but the one of a channel without a guide. */
    @Test
    fun anEvening() = screenshot("list-evening") { AnEvening() }

    @Test
    fun anEveningOnTheGroups() = screenshot("list-evening-groups") { AnEvening(ChannelListFocus.GROUPS) }

    @Test
    fun anEveningOnTheMainMenu() = screenshot("list-evening-menu") { AnEvening(ChannelListFocus.GROUPS, isUnderTheRail = true) }

    /** In the language of the longest names of the main menu. */
    @Test
    fun anEveningInLargerTexts() = listOf("fr", "de").forEach { language ->
        screenshot("list-evening-large-$language") { Larger { AnEvening(language = language) } }
        screenshot("list-evening-menu-large-$language") { Larger { AnEvening(ChannelListFocus.GROUPS, language, isUnderTheRail = true) } }
    }

    @Test
    fun anEveningInGerman() = screenshot("list-evening-menu-de") { AnEvening(ChannelListFocus.GROUPS, "de", isUnderTheRail = true) }

    @Test
    fun anEveningFromRightToLeft() {
        screenshot("list-evening-rtl") { AnEvening(direction = LayoutDirection.Rtl) }
        screenshot("list-evening-menu-rtl") { AnEvening(ChannelListFocus.GROUPS, isUnderTheRail = true, direction = LayoutDirection.Rtl) }
    }

    /** The longest times there are. */
    @Test
    fun anEveningOnAClockOfTwelveHours() {
        Settings.System.putString(ApplicationProvider.getApplicationContext<Application>().contentResolver, Settings.System.TIME_12_24, "12")
        screenshot("list-evening-12h") { AnEvening(language = "en") }
        screenshot("list-evening-12h-large") { Larger { AnEvening(language = "en") } }
    }

    @Composable
    private fun Larger(content: @Composable () -> Unit) = CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f), content = content)

    @Composable
    private fun AnEvening(focus: ChannelListFocus = ChannelListFocus.CHANNELS, language: String = "fr", isUnderTheRail: Boolean = false, direction: LayoutDirection = LayoutDirection.Ltr, logos: Map<Int, ImageBitmap> = emptyMap()) =
        Listed(logos = logos, focus = focus, number = 203, samples = EVENING_CHANNELS, favourites = listOf(203, 4), playlists = PLAYLISTS, language = language, isUnderTheRail = isUnderTheRail, direction = direction,
            programmes = evening.map { if (it.title == "Les Voisins") it.copy(title = "La Grande Évasion du chat") else it })

    /** Logos of all shapes, light and dark, and a channel that has none. */
    @Test
    fun anEveningWithLogos() = screenshot("list-evening-logos") { AnEvening(logos = drawnLogos()) }

    /** For a profile that wants no number: the names take their room, and a channel without a logo has its initials. */
    @Test
    fun withoutTheNumbers() = screenshots("list-no-numbers") { level -> Listed(level = level, showsNumbers = false) }

    @Test
    fun withoutTheNumbersInLargerTexts() = screenshot("list-no-numbers-large") {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
            Listed(number = 12_345, samples = NAMES, favourites = listOf(12), qualitiesOf = 12_345, inWindow = 102, showsNumbers = false)
        }
    }

    @Test
    fun withoutTheNumbersFromRightToLeft() = screenshot("list-no-numbers-rtl") {
        Listed(number = 12_345, samples = NAMES, favourites = listOf(12), language = "de", direction = LayoutDirection.Rtl, inWindow = 102, showsNumbers = false)
    }

    /** The boxes to tick come in the place of the numbers. */
    @Test
    fun severalChosenWithoutTheNumbers() = screenshot("list-no-numbers-batch", then = { startSelecting(listOf(Key.DirectionDown, Key.DirectionCenter)) }) { Listed(showsNumbers = false) }

    /** The selected line stands for three qualities of its channel. */
    @Test
    fun onALineOfSeveralQualities() = screenshots("list-qualities") { level -> Listed(level = level, qualitiesOf = 11) }

    /** Two lines of one name in their group, told apart by the mark of their quality, and two by the code of their country. */
    @Test
    fun linesOfTheSameNameToldApart() = screenshots("list-same-names") { level ->
        val samples = SAMPLES.map {
            when (it.number) {
                12 -> ListedSample(12, "Hexa", "FR", null, replayDays = 7)
                13 -> ListedSample(13, "Stade+ · ARG", "FR", "sport")
                14 -> ListedSample(14, "Stade+ · PER", "FR", "sport")
                else -> it
            }
        }
        Listed(level = level, samples = samples, marks = mapOf(11 to "FHD", 12 to "HD"))
    }

    /** The group open alone, at its start, in its middle and once the remote went round it from its first channel to its last. */
    @Test
    fun aLongGroupAtItsStart() = screenshots("list-group-start") { level -> Listed(number = 101, samples = GROUP, favourites = listOf(4, 103), level = level) }

    @Test
    fun aLongGroupInItsMiddle() = screenshots("list-group-middle") { level -> Listed(number = 115, samples = GROUP, favourites = listOf(4, 103), level = level) }

    @Test
    fun aLongGroupAfterARound() = screenshots("list-group-round", then = ::pressUp) { level -> Listed(number = 101, samples = GROUP, favourites = listOf(4, 103), level = level) }

    /** At rest, with names and titles too long for their room. */
    @Test
    fun theChannelsInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("list-rest-$language") { Listed(number = 12_345, samples = NAMES, favourites = listOf(12), language = language, qualitiesOf = 12_345, inWindow = 102) }
    }

    @Test
    fun theChannelsInLargerTexts() = screenshot("list-rest-large") {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
            Listed(number = 12_345, samples = NAMES, favourites = listOf(12), qualitiesOf = 12_345, inWindow = 102)
        }
    }

    @Test
    fun theChannelsFromRightToLeft() = screenshot("list-rest-rtl") {
        Listed(number = 12_345, samples = NAMES, favourites = listOf(12), language = "de", direction = LayoutDirection.Rtl, qualitiesOf = 12_345, inWindow = 12_345)
    }

    @Test
    fun aCardWithoutWhatFollows() = screenshot("list-card-no-next") { Listed(number = 101, samples = GROUP, favourites = listOf(4, 103), hasNext = false, inWindow = 101) }

    /** The groups over the channels, the channel in the window marked behind them. */
    @Test
    fun theGroupsOpen() = screenshots("list-groups-open") { level -> Listed(focus = ChannelListFocus.GROUPS, number = 101, samples = NAMES, inWindow = 102, level = level) }

    @Test
    fun theGroupsOpenInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("list-groups-open-$language") { Listed(focus = ChannelListFocus.GROUPS, number = 101, samples = NAMES, language = language) }
    }

    @Test
    fun theGroupsOpenInLargerTexts() = screenshot("list-groups-open-large") {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Listed(focus = ChannelListFocus.GROUPS, number = 101, samples = NAMES) }
    }

    @Test
    fun theGroupsOpenFromRightToLeft() = screenshot("list-groups-open-rtl") {
        Listed(focus = ChannelListFocus.GROUPS, number = 101, samples = NAMES, language = "de", direction = LayoutDirection.Rtl)
    }

    private fun pressUp() {
        compose.onAllNodesWithTag(CHANNEL_LIST_TAG).onLast().performKeyInput { pressKey(Key.DirectionUp) }
        compose.waitForIdle()
    }

    @Test
    fun byCountryAndThemeOnAGroup() = screenshots("list-country-theme") { level ->
        Listed(ChannelRanking.COUNTRY_THEME, ChannelListFocus.GROUPS, number = 1, level = level)
    }

    /** Under a country and a theme, the countries folded, the remote on one at the start, in the middle and at the end of the column. */
    @Test
    fun theCountriesFoldedAtTheStart() = screenshots("list-countries-start") { level ->
        Listed(ChannelRanking.COUNTRY_THEME, ChannelListFocus.COUNTRIES, number = WORLD.first().number, samples = WORLD, favourites = WORLD_FAVOURITES, level = level)
    }

    @Test
    fun theCountriesFoldedInTheMiddle() = screenshots("list-countries-middle") { level ->
        Listed(ChannelRanking.COUNTRY_THEME, ChannelListFocus.COUNTRIES, number = WORLD[WORLD.size / 2].number, samples = WORLD, favourites = WORLD_FAVOURITES, level = level)
    }

    @Test
    fun theCountriesFoldedAtTheEnd() = screenshots("list-countries-end") { level ->
        Listed(ChannelRanking.COUNTRY_THEME, ChannelListFocus.COUNTRIES, number = WORLD.last().number, samples = WORLD, favourites = WORLD_FAVOURITES, level = level)
    }

    /** One country open, its themes under it, the others folded. */
    @Test
    fun aCountryOpen() = screenshots("list-countries-open") { level ->
        Listed(ChannelRanking.COUNTRY_THEME, ChannelListFocus.GROUPS, number = WORLD[WORLD.size / 2].number, samples = WORLD, favourites = WORLD_FAVOURITES, level = level)
    }

    @Test
    fun aCountryWithALongNameAndManyChannelsInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("list-countries-$language") {
            Listed(ChannelRanking.COUNTRY_THEME, ChannelListFocus.COUNTRIES, number = CROWDED.first().number, samples = CROWDED, language = language, favourites = listOf(12))
        }
    }

    @Test
    fun theCountriesFoldedInLargerTexts() = screenshot("list-countries-large") {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
            Listed(ChannelRanking.COUNTRY_THEME, ChannelListFocus.COUNTRIES, number = CROWDED.first().number, samples = CROWDED, favourites = listOf(12))
        }
    }

    /** The channels watched last, right after the favourites, the last first. */
    @Test
    fun onTheChannelsWatchedLast() = screenshots("list-recent") { level ->
        Listed(level = level, number = 3, recent = listOf(3, 22, 11, 12), group = OrderContainer.Recent.encode())
    }

    @Test
    fun theChannelsWatchedLastInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("list-recent-$language") {
            Listed(focus = ChannelListFocus.GROUPS, number = 3, recent = listOf(3, 22, 11, 12), group = OrderContainer.Recent.encode(), language = language)
        }
    }

    /** What makes a playlist, under the last one. */
    @Test
    fun onWhatMakesAPlaylist() = screenshots("list-new-playlist") { level ->
        Listed(level = level, focus = ChannelListFocus.NEW_PLAYLIST, number = 11, group = EVENING.key, playlists = PLAYLISTS)
    }

    /** Without any yet, after the favourites and the channels watched last. */
    @Test
    fun whatMakesTheFirstPlaylistInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("list-new-playlist-first-$language") {
            Listed(focus = ChannelListFocus.NEW_PLAYLIST, number = 3, recent = listOf(3, 22, 11, 12), group = OrderContainer.Recent.encode(), language = language)
        }
    }

    /** Its first entry takes it out of them. */
    @Test
    fun theMenuOfAChannelWatchedLastInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("list-recent-menu-$language", then = ::openMenu) {
            Listed(number = 3, recent = listOf(3, 22, 11, 12), group = OrderContainer.Recent.encode(), language = language)
        }
    }

    @Test
    fun aChannelTakenOutOfThoseWatchedLast() = screenshot("list-recent-removed", then = { choose(0) }) {
        Listed(number = 3, recent = listOf(3, 22, 11, 12), group = OrderContainer.Recent.encode())
    }

    /** Before the groups, a line parting them. */
    @Test
    fun thePlaylistsInTheColumn() = screenshots("list-playlists") { level ->
        Listed(level = level, focus = ChannelListFocus.GROUPS, number = 11, group = EVENING.key, playlists = PLAYLISTS)
    }

    @Test
    fun thePlaylistsInTheColumnInLargerTexts() = screenshot("list-playlists-large") {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Listed(focus = ChannelListFocus.GROUPS, number = 11, group = EVENING.key, playlists = PLAYLISTS) }
    }

    @Test
    fun thePlaylistsInTheColumnFromRightToLeft() = screenshot("list-playlists-rtl") {
        Listed(focus = ChannelListFocus.GROUPS, number = 11, group = EVENING.key, playlists = PLAYLISTS, direction = LayoutDirection.Rtl)
    }

    /** Whole under the remote, on as many lines as it takes. */
    @Test
    fun aLongNameUnderTheRemote() = screenshots("list-playlists-long", then = { press(listOf(Key.DirectionDown)) }) { level ->
        Listed(level = level, focus = ChannelListFocus.GROUPS, number = 11, group = EVENING.key, playlists = PLAYLISTS)
    }

    @Test
    fun aLongNameUnderTheRemoteInLargerTexts() = screenshot("list-playlists-long-large", then = { press(listOf(Key.DirectionDown)) }) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Listed(focus = ChannelListFocus.GROUPS, number = 11, group = EVENING.key, playlists = PLAYLISTS) }
    }

    @Test
    fun aLongNameUnderTheRemoteFromRightToLeft() = screenshot("list-playlists-long-rtl", then = { press(listOf(Key.DirectionDown)) }) {
        Listed(focus = ChannelListFocus.GROUPS, number = 11, group = EVENING.key, playlists = PLAYLISTS, direction = LayoutDirection.Rtl)
    }

    @Test
    fun anEmptyPlaylistInLargerTexts() = screenshot("list-playlist-empty-large", then = { press(List(2) { Key.DirectionDown }) }) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Listed(focus = ChannelListFocus.GROUPS, number = 11, group = EVENING.key, playlists = PLAYLISTS) }
    }

    @Test
    fun inAPlaylist() = screenshots("list-playlist") { level -> Listed(level = level, number = 11, group = EVENING.key, playlists = PLAYLISTS) }

    @Test
    fun aChannelOfAPlaylistThatIsGoneInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("list-playlist-gone-$language", then = { press(List(2) { Key.DirectionDown }) }) { Listed(number = 11, group = EVENING.key, playlists = PLAYLISTS, language = language) }
    }

    @Test
    fun aPlaylistFromRightToLeft() = screenshot("list-playlist-rtl") { Listed(number = 11, group = EVENING.key, playlists = PLAYLISTS, direction = LayoutDirection.Rtl) }

    @Test
    fun aPlaylistInLargerTexts() = screenshot("list-playlist-large") {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Listed(number = 11, group = EVENING.key, playlists = PLAYLISTS) }
    }

    @Test
    fun anEmptyPlaylistInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("list-playlist-empty-$language", then = { press(List(2) { Key.DirectionDown }) }) { Listed(focus = ChannelListFocus.GROUPS, number = 11, group = EVENING.key, playlists = PLAYLISTS, language = language) }
    }

    @Test
    fun theMenuOfAPlaylist() = screenshot("list-menu-playlist", then = ::openMenu) { Listed(focus = ChannelListFocus.GROUPS, number = 11, group = EVENING.key, playlists = PLAYLISTS) }

    @Test
    fun theFirstNumberOfAPlaylist() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("list-first-number-$language", then = { choose(1) }) { Listed(focus = ChannelListFocus.GROUPS, number = 11, group = EVENING.key, playlists = PLAYLISTS, language = language) }
    }

    /** On its second entry, without which there is nothing to choose from. */
    @Test
    fun theChoiceOfAPlaylist() = screenshots("list-menu-playlists", then = { choose(1) }) { level -> Listed(level = level, playlists = PLAYLISTS) }

    @Test
    fun byThemeInTheColumn() = screenshot("list-theme") { Listed(ChannelRanking.THEME, ChannelListFocus.GROUPS, number = 3) }

    @Test
    fun underTheRail() = screenshots("rail-over-list") { level -> Listed(focus = ChannelListFocus.GROUPS, level = level, isUnderTheRail = true) }

    @Test
    fun aPastProgramme() = screenshot("list-programmes") {
        Listed(focus = ChannelListFocus.PROGRAMMES, programmeStart = evening[1].start.toEpochMilliseconds())
    }

    /** One was just set; the guide changed for the others. */
    @Test
    fun theRemindersInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("list-reminders-$language", then = ::pressOk) { WithReminders(language) }
    }

    @Test
    fun theRemindersInLargeTexts() = screenshot("list-reminders-large", then = ::pressOk) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { WithReminders("de") }
    }

    @Test
    fun theRemindersFromRightToLeft() = screenshot("list-reminders-rtl", then = ::pressOk) { WithReminders("fr", LayoutDirection.Rtl) }

    @Composable
    private fun WithReminders(language: String, direction: LayoutDirection = LayoutDirection.Ltr) {
        val hexa = SAMPLES.single { it.number == 11 }.channel
        val reminders = remember {
            FakeReminders(
                reminderOf(hexa, evening[5], ReminderState.MOVED), reminderOf(hexa, evening[6], ReminderState.REPLACED),
                reminderOf(hexa, programme(215, 260, "Le Tour du lac à la voile, grand format"), ReminderState.GONE),
            )
        }
        Listed(focus = ChannelListFocus.PROGRAMMES, programmeStart = evening[4].start.toEpochMilliseconds(), language = language, direction = direction, reminders = reminders)
    }

    private fun pressOk() {
        compose.onAllNodesWithTag(CHANNEL_LIST_TAG).onLast().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitForIdle()
    }

    /** The longest times of the five languages, in the largest texts. */
    @Test
    fun aClockOfTwelveHours() {
        Settings.System.putString(ApplicationProvider.getApplicationContext<Application>().contentResolver, Settings.System.TIME_12_24, "12")
        screenshot("list-programmes-12-hours") {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                Listed(focus = ChannelListFocus.PROGRAMMES, programmeStart = evening[1].start.toEpochMilliseconds(), language = "es")
            }
        }
    }

    @Test
    fun aChannelWithoutReplay() = screenshot("list-no-replay") { Listed(number = 13) }

    @Test
    fun aChannelWithoutAGuide() = screenshot("list-no-guide") { Listed(number = 21, programmes = emptyList()) }

    @Test
    fun longNamesInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("list-long-$language") {
            Listed(
                ChannelRanking.THEME, ChannelListFocus.PROGRAMMES, number = 12_345, language = language, samples = LONG,
                programmes = evening.map { ListedProgramme(it.start, it.stop, "La Grande Traversée des Alpes à pied, de Nice à Saint-Gingolph") } + programme(200, 230, null),
            )
        }
    }

    @Test
    fun theMenuOfAChannel() = screenshots("list-menu-channel", then = ::openMenu) { level -> Listed(ChannelRanking.COUNTRY_THEME, number = 13, level = level) }

    /** What may be hidden from the channel, behind the one line for it. */
    @Test
    fun whatMayBeHiddenInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("list-menu-hiding-$language", then = { choose(6) }) { Listed(ChannelRanking.COUNTRY_THEME, number = 12_345, language = language, samples = LONG) }
    }

    /** One of which was put with the others by mistake: its mark, then the name it was received with. */
    @Test
    fun theQualitiesToSeparate() {
        val received = listOf("BE| Hexa 4K HDR", "ÉVÉNEMENT 4K| Hexa Grand Tournoi du dimanche 50FPS", "BE| Hexa FHD", "BE| Hexa")
        val hexa = SAMPLES.single { it.number == 11 }.channel
        val qualities = received.mapIndexed { rank, name ->
            Variant(if (rank == 0) hexa else Channel("s", "11-$rank"), "Hexa", 11 + rank, true, listOf("4K", "4K", "FHD", null)[rank], deliveredName = name)
        }

        @Composable
        fun Content(language: String) = Listed(language = language, samples = SAMPLES, channels = { it + (hexa to it.getValue(hexa).copy(variants = qualities)) })
        listOf("fr", "de").forEach { language -> screenshot("list-menu-qualities-$language", then = { choose(6) }) { Content(language) } }
        screenshot("list-menu-qualities-large-de", then = { choose(6) }) { Larger { Content("de") } }
    }

    /** The entry before the last two, once they do not hide it. */
    private fun openEngines() {
        openMenu()
        compose.onAllNodesWithTag(CHANNEL_LIST_TAG).onLast().performKeyInput {
            repeat(MenuAction.entries.size) { pressKey(Key.DirectionDown) }
            repeat(2) { pressKey(Key.DirectionUp) }
            pressKey(Key.DirectionCenter)
        }
        compose.waitForIdle()
    }

    @Test
    fun whatMayReadAChannel() = screenshots("list-menu-engines", then = ::openEngines) { level -> Listed(level = level) }

    @Test
    fun theMenuOfAGroup() = screenshot("list-menu-group", then = ::openMenu) { Listed(focus = ChannelListFocus.GROUPS) }

    @Test
    fun aMenuWithALongNameInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("list-menu-long-$language", then = ::openMenu) { Listed(ChannelRanking.COUNTRY_THEME, number = 12_345, language = language, samples = LONG) }
    }

    @Test
    fun aFavouriteWithALongNameIsConfirmedInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("list-favourite-added-$language", then = ::chooseFirstEntry) {
            Listed(ChannelRanking.COUNTRY_THEME, number = 12_345, language = language, samples = LONG)
        }
    }

    @Test
    fun aHiddenChannelCanBeTakenBack() = screenshot("list-hidden-undo", then = ::hideChannel) { Listed() }

    @Test
    fun aHiddenChannelWithALongNameInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("list-hidden-undo-$language", then = ::hideChannel) { Listed(ChannelRanking.COUNTRY_THEME, number = 12_345, language = language, samples = LONG) }
    }

    @Test
    fun aHiddenChannelInLargerTexts() = screenshot("list-hidden-undo-large", then = ::hideChannel) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Listed(number = 12_345, samples = LONG) }
    }

    @Test
    fun aHiddenChannelFromRightToLeft() = screenshot("list-hidden-undo-rtl", then = ::hideChannel) { Listed(direction = LayoutDirection.Rtl) }

    @Test
    fun theHiddenItems() = screenshots("list-hidden-items", then = { openHiddenItems(down = 1) }) { level -> Listed(level = level, hidden = HIDDEN) }

    /** Three of them ticked. */
    private fun tickHiddenItems() {
        openHiddenItems()
        compose.onAllNodesWithTag(CHANNEL_LIST_TAG).onLast().performKeyInput {
            pressKey(Key.DirectionCenter, pressDurationMillis = 800)
            repeat(2) { pressKey(Key.DirectionDown); pressKey(Key.DirectionCenter) }
        }
        compose.waitForIdle()
    }

    @Test
    fun severalHiddenItemsTicked() {
        TRANSLATED_LANGUAGES.forEach { language -> screenshot("list-hidden-items-ticked-$language", then = ::tickHiddenItems) { Listed(language = language, hidden = HIDDEN) } }
        screenshot("list-hidden-items-actions", then = {
            tickHiddenItems()
            compose.onAllNodesWithTag(CHANNEL_LIST_TAG).onLast().performKeyInput { pressKey(Key.DirectionCenter, pressDurationMillis = 800) }
            compose.waitForIdle()
        }) { Listed(hidden = HIDDEN) }
        screenshot("list-hidden-items-ticked-large", then = ::tickHiddenItems) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Listed(language = "de", hidden = HIDDEN) }
        }
    }

    /** By itself: its dialog would stay over the next capture. */
    @Test
    fun severalHiddenItemsAreShownAgainAfterAQuestion() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("list-hidden-items-question-$language", then = {
            tickHiddenItems()
            compose.onAllNodesWithTag(CHANNEL_LIST_TAG).onLast().performKeyInput { pressKey(Key.DirectionCenter, pressDurationMillis = 800); pressKey(Key.DirectionCenter) }
            compose.waitForIdle()
        }) { Listed(language = language, hidden = HIDDEN) }
    }

    @Test
    fun nothingHidden() = screenshot("list-hidden-items-none", then = ::openHiddenItems) { Listed() }

    @Test
    fun aHiddenChannelGoneForLongInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("list-hidden-items-$language", then = ::openHiddenItems) { Listed(number = 12_345, language = language, samples = LONG, hidden = HIDDEN_LONG) }
    }

    @Test
    fun oneShownAgainIsToldUnderTheHiddenItems() = screenshot("list-hidden-items-shown", then = {
        openHiddenItems(down = 3)
        compose.onAllNodesWithTag(CHANNEL_LIST_TAG).onLast().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitForIdle()
    }) { Listed(hidden = HIDDEN + HIDDEN_LONG) }

    @Test
    fun theHiddenItemsInLargerTexts() = screenshot("list-hidden-items-large", then = ::openHiddenItems) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Listed(number = 12_345, samples = LONG, hidden = HIDDEN_LONG + HIDDEN) }
    }

    @Test
    fun theHiddenItemsFromRightToLeft() = screenshot("list-hidden-items-rtl", then = ::openHiddenItems) { Listed(direction = LayoutDirection.Rtl, hidden = HIDDEN) }

    @Test
    fun aChannelBeingMoved() = screenshots("list-moving", then = { moveChannel(down = 2) }) { level -> Listed(level = level) }

    @Test
    fun aChannelWithALongNameBeingMovedInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("list-moving-$language", then = { moveChannel(down = 0) }) { Listed(number = 12_345, language = language, samples = LONG) }
    }

    @Test
    fun aChannelBeingMovedInLargerTexts() = screenshot("list-moving-large", then = { moveChannel(down = 0) }) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Listed(number = 12_345, samples = LONG) }
    }

    @Test
    fun aChannelBeingMovedFromRightToLeft() = screenshot("list-moving-rtl", then = { moveChannel(down = 1) }) { Listed(direction = LayoutDirection.Rtl) }

    /** The group the remote is on, from its menu. */
    private fun moveGroup(down: Int) {
        choose(0)
        press(List(down) { Key.DirectionDown })
    }

    private fun press(keys: List<Key>) {
        compose.onAllNodesWithTag(CHANNEL_LIST_TAG).onLast().performKeyInput { keys.forEach { pressKey(it) } }
        compose.waitForIdle()
    }

    /** Opens the menu and chooses to tick several, just before its last entry, then presses [keys]. */
    private fun startSelecting(keys: List<Key> = emptyList()) {
        openMenu()
        press(List(25) { Key.DirectionDown } + Key.DirectionUp + Key.DirectionCenter)
        press(keys)
    }

    /** From the panel of the actions: its third entry from the end, once something is ticked. */
    private fun tickAllInGroup() {
        openMenu()
        press(List(20) { Key.DirectionDown } + Key.DirectionUp + Key.DirectionUp + Key.DirectionCenter)
    }

    /** Three channels ticked, the remote on the last one. */
    @Test
    fun severalChannelsTicked() = screenshots("list-selecting", then = { startSelecting(listOf(Key.DirectionDown, Key.DirectionCenter, Key.DirectionDown, Key.DirectionCenter)) }) { level ->
        Listed(level = level)
    }

    /** A theme ticked, its country folded showing it, and another country ticked whole. */
    @Test
    fun countriesFoldedTicked() = screenshot("list-selecting-countries", then = {
        startSelecting(listOf(Key.DirectionLeft, Key.DirectionCenter, Key.DirectionLeft, Key.DirectionDown, Key.DirectionCenter))
    }) { Listed(ChannelRanking.COUNTRY_THEME, number = 1) }

    /** All of a large group, and the group, ticked from a channel with a long name. */
    private fun tickedALot() {
        startSelecting()
        tickAllInGroup()
        press(listOf(Key.DirectionLeft, Key.DirectionCenter))
    }

    @Test
    fun aLargeSelectionInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("list-selecting-$language", then = ::tickedALot) { Listed(number = 12_345, language = language, samples = MANY) }
    }

    @Test
    fun aLargeSelectionInLargerTexts() = screenshot("list-selecting-large", then = ::tickedALot) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Listed(number = 12_345, samples = MANY) }
    }

    @Test
    fun thePanelOfTheActions() = screenshots("list-selecting-panel", then = {
        startSelecting(listOf(Key.DirectionDown, Key.DirectionCenter))
        openMenu()
    }) { level -> Listed(level = level) }

    @Test
    fun theQuestionBeforeGivingUpTheSelection() {
        screenshot("list-selecting-leave", then = { startSelecting(listOf(Key.DirectionDown, Key.DirectionCenter, Key.Back)) }) { Listed() }
        ShadowDialog.getLatestDialog().dismiss()
    }

    /** From the panel of the actions, its entry [index] down. */
    private fun act(index: Int) {
        openMenu()
        press(List(index) { Key.DirectionDown } + Key.DirectionCenter)
    }

    /** Three channels of France ticked, moved together a place down. */
    @Test
    fun aBlockBeingMoved() = screenshots("list-batch-moving", then = {
        startSelecting(listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionCenter, Key.DirectionDown, Key.DirectionDown, Key.DirectionCenter))
        act(1)
        press(listOf(Key.DirectionDown))
    }) { level -> Listed(level = level) }

    /** A large selection hidden: what is said, and that Back takes it all back. */
    private fun hiddenALot() {
        tickedALot()
        act(0)
    }

    @Test
    fun aLargeSelectionHiddenInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("list-batch-undo-$language", then = ::hiddenALot) { Listed(number = 12_345, language = language, samples = MANY) }
    }

    @Test
    fun aLargeSelectionHiddenInLargerTexts() = screenshot("list-batch-large", then = ::hiddenALot) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Listed(number = 12_345, samples = MANY) }
    }

    @Test
    fun thePersonalGroupsToPutTheTickedIn() = screenshot("list-batch-groups", then = {
        startSelecting(listOf(Key.DirectionDown, Key.DirectionCenter))
        act(2)
    }) { Listed(personal = mapOf("Soir" to listOf(12), "Nuit" to emptyList())) }

    /** One of the playlists has the channel ticked already. */
    private fun choosePlaylist() {
        startSelecting()
        act(3)
    }

    @Test
    fun thePlaylistsToPutTheTickedInInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("list-batch-playlists-$language", then = ::choosePlaylist) { Listed(language = language, playlists = PLAYLISTS) }
    }

    @Test
    fun thePlaylistsToPutTheTickedInInLargerTexts() = screenshot("list-batch-playlists-large", then = ::choosePlaylist) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Listed(playlists = PLAYLISTS) }
    }

    /** What makes one of all of a large group, the only choice where there is no playlist yet. */
    private fun makePlaylistOfALot() {
        startSelecting()
        tickAllInGroup()
        act(3)
        press(listOf(Key.DirectionCenter))
    }

    @Test
    fun aNameForAPlaylistOfALotInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("ask-batch-playlist-$language", then = ::makePlaylistOfALot) { Listed(number = 12_345, language = language, samples = MANY) }
        // It would darken the next one.
        ShadowDialog.getLatestDialog().dismiss()
    }

    @Test
    fun aNameForAPlaylistOfALotInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("ask-batch-playlist-large", then = ::makePlaylistOfALot) { Listed(number = 12_345, samples = MANY) }
    }

    @Test
    fun aGroupBeingMoved() = screenshots("list-moving-group", then = { moveGroup(down = 1) }) { level -> Listed(focus = ChannelListFocus.GROUPS, level = level) }

    @Test
    fun aGroupBeingMovedInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("list-moving-group-$language", then = { moveGroup(down = 0) }) {
            Listed(ChannelRanking.COUNTRY_THEME, ChannelListFocus.GROUPS, number = 12_345, language = language, samples = LONG)
        }
    }

    @Test
    fun aGroupBeingMovedInLargerTexts() = screenshot("list-moving-group-large", then = { moveGroup(down = 0) }) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Listed(focus = ChannelListFocus.GROUPS) }
    }

    @Test
    fun aGroupBeingMovedFromRightToLeft() = screenshot("list-moving-group-rtl", then = { moveGroup(down = 1) }) {
        Listed(focus = ChannelListFocus.GROUPS, direction = LayoutDirection.Rtl)
    }

    @Test
    fun anEmptyGroupSaysHowToFillIt() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("list-group-empty-$language", then = { press(listOf(Key.DirectionUp)) }) {
            Listed(focus = ChannelListFocus.GROUPS, number = 1, language = language, personal = mapOf(LONG_GROUP to emptyList()))
        }
    }

    @Test
    fun aNameForANewGroup() = screenshots("ask-new-group", then = { choose(2) }) { level -> Listed(level = level) }

    @Test
    fun aNameForANewGroupInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("ask-new-group-$language", then = {
            choose(2)
            compose.onAllNodes(hasSetTextAction()).onLast().run {
                performTextReplacement(" ")
                performImeAction()
            }
            compose.waitForIdle()
        }) { Listed(number = 12_345, language = language, samples = LONG) }
        // It would darken the next one.
        ShadowDialog.getLatestDialog().dismiss()
    }

    @Test
    fun aNameForANewGroupInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("ask-new-group-large", then = { choose(2) }) { Listed(number = 12_345, samples = LONG) }
    }

    @Test
    fun aNameForANewGroupFromRightToLeft() = screenshot("ask-new-group-rtl", then = { choose(2) }) { Listed(direction = LayoutDirection.Rtl) }

    @Test
    fun anotherNameForAGroup() = screenshot("ask-rename-group", then = {
        press(listOf(Key.DirectionUp))
        choose(0)
    }) { Listed(focus = ChannelListFocus.GROUPS, number = 1, personal = mapOf(LONG_GROUP to emptyList())) }

    @Test
    fun aChannelAddedToAGroupWithALongNameInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("list-group-joined-$language", then = { choose(2) }) {
            Listed(number = 12_345, language = language, samples = LONG, personal = mapOf(LONG_GROUP to emptyList()))
        }
    }

    /** Its fourth entry, then its fifth one. */
    private fun rename() = choose(3)

    private fun changeLogo(typed: String) {
        choose(4)
        compose.onAllNodes(hasSetTextAction()).onLast().run {
            performTextReplacement(typed)
            performImeAction()
        }
        compose.waitForIdle()
    }

    private fun eachLanguage(name: String, then: () -> Unit, corrections: ChannelCorrections) = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("$name-$language", then) { Listed(number = 12_345, language = language, samples = LONG, corrections = corrections) }
        ShadowDialog.getLatestDialog().dismiss()
    }

    @Test
    fun anotherNameForAChannel() = screenshot("ask-rename-channel", then = ::rename) { Listed() }

    @Test
    fun anotherNameForARenamedChannelInEachLanguage() = eachLanguage("ask-rename-channel", ::rename, CORRECTED)

    @Test
    fun anAddressRefusedForALogoInEachLanguage() = eachLanguage("ask-logo", { changeLogo("ftp://logos.invalid/france.png") }, CORRECTED)

    @Test
    fun anotherLogoInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("ask-logo-large", then = { changeLogo("ftp://logos.invalid/france.png") }) { Listed(number = 12_345, samples = LONG, corrections = CORRECTED) }
    }

    @Test
    fun anotherLogoFromRightToLeft() = screenshot("ask-logo-rtl", then = { choose(4) }) { Listed(direction = LayoutDirection.Rtl, corrections = CORRECTED) }

    private companion object {
        val TIMES = listOf(-11 to 19, -41 to 34, -1 to 49, -26 to 4, -71 to 9, -6 to 94, -86 to 14)

        /** An evening on channels of all kinds, in a group longer than the screen. */
        val EVENING_TITLES = listOf(
            "Info 24" to "Le Journal", "Stade+" to "Rugby : le Tournoi", "Hexa" to "Le Quiz du soir", "Ciné Rive" to "Orbitale", "Doc Atlas" to "La Route du sel",
            "Lagune Kids" to "Mila et le dragon", "Musique 9" to null, "Télé Rivage" to "Les Voisins", "Cuisine TV" to "Cuisine à quatre", "Stade+ 2" to "Handball : la finale",
            "Canal Forêt" to "Jardins secrets", "Histoire 5" to "Atelier bois",
        )
        val EVENING_CHANNELS by lazy { EVENING_TITLES.mapIndexed { rank, (name, _) -> ListedSample(201 + rank, name, "FR", null, replayDays = 7.takeIf { rank % 2 == 0 }) } + SAMPLES.filter { it.country != "FR" } }
        val CORRECTED = ChannelCorrections(
            "France Grand Est", "https://logos.invalid/france.png", null, null, null, deliveredName = "FR| France Télévisions Grand Est Alsace HD", deliveredLogoUrl = null,
        )
        val ORAGE = ListedSample(301, "Mosane 1", "BE", null, source = "t")
        val EVENING = EffectivePlaylist(
            "evening", "Soirée",
            listOf(Channel("s", "11") to "Hexa", ORAGE.channel to "Mosane 1", Channel("t", "309") to "Mosane 3", Channel("s", "13") to "Stade+", Channel("s", "3") to "Arena 1")
                .mapIndexed { rank, (channel, name) -> PlaylistChannel(channel, rank + 1, name, listOf(channel), isMissing = name == "Mosane 3") },
        )
        val PLAYLISTS = listOf(EVENING, EffectivePlaylist("sport", "Le sport du dimanche en famille", EVENING.channels.takeLast(2)), EffectivePlaylist("new", "Playlist 1", emptyList()))

        const val LONG_GROUP = "Les chaînes du dimanche soir en famille"

        val HIDDEN = listOf(
            HiddenItem(Channel("s", "90"), "Télé Achat"), HiddenItem(Channel("s", "91"), "Neige TV", isGone = true), HiddenItem(ProviderGroup("s", "v"), "Séries 24 h/24"),
            HiddenItem(CountryTheme("BE", "kids")), HiddenItem(Country("IT")), HiddenItem(Theme("movies")),
        )
        val HIDDEN_LONG = listOf(
            HiddenItem(Channel("s", "92"), "France Télévisions Grand Est Alsace Champagne-Ardenne Lorraine HD", isGone = true),
            HiddenItem(ProviderGroup("s", "w"), "Bouquet découverte des régions françaises et des outre-mer"), HiddenItem(CountryTheme("LATAM", "documentary")),
        )
        val SAMPLES = listOf(
            ListedSample(1, "Canal Meuse", "BE", null, replayDays = 7), ListedSample(2, "Bruxelles Info", "BE", "news", replayDays = 7),
            ListedSample(3, "Arena 1", "BE", "sport", replayDays = 7), ListedSample(4, "Arena 2", "BE", "sport"), ListedSample(5, "Lagune Kids", "BE", "kids", replayDays = 7),
            ListedSample(11, "Hexa", "FR", null, replayDays = 7), ListedSample(12, "Info 24", "FR", "news", replayDays = 7), ListedSample(13, "Stade+", "FR", "sport"),
            ListedSample(14, "Ciné Rive", "FR", "movies", replayDays = 7), ListedSample(15, "Doc Atlas", "FR", "documentary", replayDays = 7),
            ListedSample(21, "Albion One", "GB", null), ListedSample(22, "Albion News", "GB", "news"), ListedSample(23, "Pitch TV", "GB", "sport", replayDays = 3), ListedSample(24, "Toon Bay", "GB", "kids"),
            ListedSample(31, "Rheinland TV", "DE", null), ListedSample(32, "Nachrichten 24", "DE", "news"), ListedSample(33, "Kinderland", "DE", "kids"),
            ListedSample(41, "Canal Sol", "ES", null), ListedSample(42, "Deportes Uno", "ES", "sport"), ListedSample(43, "Cine Plaza", "ES", "movies"), ListedSample(44, "Hola", null, null),
        )
        /** Thirty channels in France, and a few in Belgium. */
        val GROUP = List(30) { ListedSample(101 + it, "Chaîne ${it + 1}", "FR", listOf(null, "news", "sport")[it % 3], replayDays = 7.takeIf { _ -> it % 2 == 0 }) } +
            SAMPLES.filter { it.country == "BE" }
        /** Thirty countries of three themes, two channels in each. */
        val WORLD = listOf("BE", "FR", "LU", "CH", "CA", "MA", "DZ", "TN", "SN", "CI", "CM", "HT", "MC", "GB", "IE", "DE", "AT", "NL", "ES", "PT", "IT", "GR", "PL", "RO", "TR", "US", "BR", "AR", "JP", "IN")
            .flatMapIndexed { country, code ->
                List(6) { ListedSample(1_000 + 10 * country + it, "Chaîne $code ${it + 1}", code, listOf("news", "sport", "kids")[it / 2], replayDays = 7.takeIf { _ -> it % 2 == 0 }) }
            }

        val WORLD_FAVOURITES = listOf(1_000, 1_011)

        /** A country with a long name and more than ten thousand channels, among a few others. */
        val CROWDED = List(12_346) { ListedSample(20_000 + it, "Chaîne ${it + 1}", "VC", listOf("news", "sport", null)[it % 3]) } + SAMPLES

        /** [LONG], with a large country. */
        val MANY by lazy { LONG + List(1_233) { ListedSample(20_000 + it, "Chaîne ${it + 1}", "FR", "news") } }

        val LONG = listOf(
            ListedSample(12_344, "Compagnie", "LATAM", "documentary"),
            ListedSample(12_345, "France Télévisions Grand Est Alsace Champagne-Ardenne Lorraine HD", "FR", "documentary", replayDays = 14),
            ListedSample(12, "Info 24", "FR", "music"), ListedSample(4, "Arena 2", "BE", null), ListedSample(23, "Pitch TV", "GB", "news"), ListedSample(14, "Ciné Rive", null, null),
        )

        /** Channels enough for the column, among them [LONG]. */
        val NAMES by lazy { LONG + List(9) { ListedSample(101 + it, "Chaîne ${it + 1}", "FR", "news", replayDays = 7) } }
    }
}

/** [channels] with the mark of the quality given to those of [marks], by number, as to lines of the same name in a group. */
private fun withMarks(channels: Map<Channel, EffectiveChannel>, marks: Map<Int, String>): Map<Channel, EffectiveChannel> =
    channels.mapValues { (_, its) -> marks[its.number]?.let { its.copy(mark = it) } ?: its }

private val SOURCE_NAMES = mapOf("s" to "Lumen", "t" to "Orage Télévision par internet")

private fun logoAddress(key: String) = "http://logos.invalid/$key.png"

/** Fictive logos by number, of straight edges alone: nothing a machine would draw its own way. */
private fun drawnLogos(): Map<Int, ImageBitmap> {
    val white = Color(0xFFF4F4F4)
    val red = Color(0xFFD63031)
    val blue = Color(0xFF2E86DE)
    val yellow = Color(0xFFF6C945)
    val dark = Color(0xFF2B3440)
    return mapOf(
        201 to drawn(120, 68) { fill(red, 0, 0, 120, 68); letters(white, 14, 18, 32, 3) },
        202 to drawn(120, 30) { letters(white, 0, 0, 30, 4); fill(yellow, 108, 0, 12, 30) },
        203 to drawn(120, 120) { fill(blue, 0, 0, 120, 120); fill(white, 24, 24, 20, 72); fill(white, 76, 24, 20, 72); fill(white, 44, 50, 32, 20) },
        205 to drawn(60, 120) { fill(yellow, 0, 0, 60, 80); fill(dark, 18, 16, 24, 48); fill(white, 0, 90, 60, 30) },
        206 to drawn(120, 60) { letters(dark, 0, 0, 60, 4) },
        207 to drawn(120, 120) { fill(white, 0, 0, 120, 120); fill(dark, 20, 20, 36, 80); fill(red, 64, 20, 36, 80) },
        208 to drawn(120, 72) { fill(white, 0, 0, 120, 46); fill(blue, 0, 52, 120, 20) },
    )
}

private fun drawn(width: Int, height: Int, draw: Canvas.() -> Unit) = ImageBitmap(width, height).also { Canvas(it).draw() }

private fun Canvas.fill(colour: Color, left: Int, top: Int, width: Int, height: Int) =
    drawRect(Rect(Offset(left.toFloat(), top.toFloat()), Size(width.toFloat(), height.toFloat())), Paint().apply { color = colour })

/** [count] shapes in the place of letters, [height] high. */
private fun Canvas.letters(colour: Color, left: Int, top: Int, height: Int, count: Int) = repeat(count) {
    val start = left + it * 26
    fill(colour, start, top, 7, height)
    fill(colour, start + 7, if (it % 2 == 0) top else top + height - 7, 13, 7)
}
