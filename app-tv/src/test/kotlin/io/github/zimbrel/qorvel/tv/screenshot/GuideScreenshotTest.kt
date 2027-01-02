package io.github.zimbrel.qorvel.tv.screenshot

import android.view.Surface
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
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
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectivePlaylist
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.PlaylistChannel
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.guide.GUIDE_INSET
import io.github.zimbrel.qorvel.tv.guide.GUIDE_TAG
import io.github.zimbrel.qorvel.tv.guide.GuideSamples
import io.github.zimbrel.qorvel.tv.guide.GuideScreen
import io.github.zimbrel.qorvel.tv.guide.GuideSource
import io.github.zimbrel.qorvel.tv.guide.guideSource
import io.github.zimbrel.qorvel.tv.guide.listed
import io.github.zimbrel.qorvel.tv.live.LiveScreen
import io.github.zimbrel.qorvel.tv.live.LiveSource
import io.github.zimbrel.qorvel.tv.live.NOTHING_WATCHED
import io.github.zimbrel.qorvel.tv.live.ReplayItem
import io.github.zimbrel.qorvel.tv.live.SAMPLE_ON_AIR
import io.github.zimbrel.qorvel.tv.live.SAMPLE_TIME
import io.github.zimbrel.qorvel.tv.live.openLive
import io.github.zimbrel.qorvel.tv.logo.FakeLogoLoader
import io.github.zimbrel.qorvel.tv.logo.Logo
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.ListOrganizer
import io.github.zimbrel.qorvel.tv.organize.MenuAction
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.VideoSize
import io.github.zimbrel.qorvel.tv.rail.MainRail
import io.github.zimbrel.qorvel.tv.rail.RailEntry
import io.github.zimbrel.qorvel.tv.reminders.FakeReminders
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.language.TRANSLATED_LANGUAGES
import io.github.zimbrel.qorvel.tv.ui.theme.ACCENTS
import io.github.zimbrel.qorvel.tv.ui.theme.CadranBackground
import io.github.zimbrel.qorvel.tv.ui.theme.ChosenColors
import kotlin.time.Clock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Test

/** The guide around the channel that plays, whose picture Robolectric does not draw, with a fictive list. */
@OptIn(ExperimentalTestApi::class)
class GuideScreenshotTest : ScreenshotTest() {

    private var engine: FakePlaybackEngine<Surface>? = null
    private val clock = object : Clock { override fun now() = SAMPLE_TIME }

    @Composable
    private fun Guide(
        number: Int = 11,
        level: RenderLevel = RenderLevel.STANDARD,
        ranking: ChannelRanking = ChannelRanking.COUNTRY,
        language: String = "fr",
        samples: List<ListedSample> = GuideSamples.channels,
        actions: Set<MenuAction> = emptySet(),
        source: () -> GuideSource = { guideSource(level, organizer = ListOrganizer(actions, emptyFlow()) { CompletableDeferred(GestureEnd.Done) }) },
        isPlaying: Boolean = true,
        isWindowEmpty: Boolean = false,
        direction: LayoutDirection = LayoutDirection.Ltr,
        colors: ChosenColors = ChosenColors(),
        margin: Int = 0,
        isUnderTheRail: Boolean = false,
        showsNumbers: Boolean = true,
        playlists: List<EffectivePlaylist> = emptyList(),
        group: String? = null,
        personal: Map<String, List<Int>> = emptyMap(),
        recent: List<Int> = emptyList(),
    ) = InterfaceLanguage(language) {
        AppScreen(colors, margin) {
            Box {
                val lists = remember { listsOf(samples, favourites = listOf(12, 4).filter { number -> samples.any { it.number == number } }, showsNumbers = showsNumbers, personal = personal, playlists = playlists).withRecent(recent.map { watched -> samples.single { it.number == watched }.channel }) }
                val channel = samples.single { it.number == number }.channel
                if (isPlaying) {
                    LiveScreen(
                        lists, ranking, remember { MutableStateFlow(openLive(channel).copy(bannerVisible = false)) },
                        LiveSource(
                            itemOf = { PlaybackItem("http://stream.invalid/1") },
                            onAir = { _, _ -> flowOf(SAMPLE_ON_AIR) },
                            clock, renderLevel = flowOf(level),
                            engine = { FakePlaybackEngine<Surface>().also { engine = it } },
                            watched = NOTHING_WATCHED,
                            replayOf = { _, _, seen -> ReplayItem(PlaybackItem("http://stream.invalid/replay"), seen) },
                        ),
                        onList = {}, onGuide = {}, onLeave = {}, inset = GUIDE_INSET,
                    )
                }
                CompositionLocalProvider(LocalLayoutDirection provides direction) {
                    GuideScreen(
                        lists, ranking, channel, group, remember { source() }, onPlay = { _, _ -> }, onReplay = { _, _, _ -> }, onTop = {},
                        inset = GUIDE_INSET.takeIf { isPlaying || isWindowEmpty },
                        isWindowEmpty = isWindowEmpty,
                        hasRemote = !isUnderTheRail,
                    )
                    if (isUnderTheRail) MainRail(RailEntry.TV, "Léa", level, onOpen = {}, onScreen = {}, onQuit = {}, isInBand = true, showsHelp = false)
                }
            }
        }
    }

    /** The picture is there, and the remote rests. */
    private fun settled() {
        engine?.offerVideoSize(VideoSize(1920, 1080))
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
    }

    private fun press(key: Key, durationMillis: Long = 50) {
        // The screens of the former languages are still there.
        compose.onAllNodesWithTag(GUIDE_TAG).onLast().performKeyInput { pressKey(key, pressDurationMillis = durationMillis) }
        settled()
    }

    /** A long OK: the sheet of the programme. */
    private fun openSheet() = press(Key.DirectionCenter, durationMillis = 700)

    @Test
    fun inTheColoursTheViewerChose() = screenshot("guide-colours", ::settled) { Guide(colors = ChosenColors(ACCENTS[5], CadranBackground.BLACK)) }

    @Test
    fun onWhatPlays() = screenshots("guide", ::settled) { level -> Guide(level = level) }

    /** Seven channels of a longer group, with their logos, square or wide, and one without; three lines of what is said of the programme. */
    @Test
    fun withTheLogosOfTheChannels() = screenshots("guide-logos", ::settled) { level -> Guide(level = level, samples = LONGER, source = { logosSource(level) }) }

    /** The same larger, and from right to left. */
    @Test
    fun theLogosInLargerTexts() = screenshot("guide-logos-large", ::settled) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Guide(samples = LONGER, source = { logosSource(RenderLevel.STANDARD) }) }
    }

    @Test
    fun theLogosRightToLeft() = screenshot("guide-logos-rtl", ::settled) {
        Guide(isPlaying = false, samples = LONGER, direction = LayoutDirection.Rtl, source = { logosSource(RenderLevel.STANDARD) })
    }

    /** Later than what is on: the time is in none of the hours shown. */
    @Test
    fun laterThanNow() = screenshot("guide-later", then = { settled(); repeat(3) { press(Key.DirectionRight) } }) { Guide() }

    private fun logosSource(level: RenderLevel) = guideSource(
        level, summary = LONG_SUMMARY,
        logos = { FakeLogoLoader(LONGER.associate { checkNotNull(Logo.of(logoOf(it.channel))) to bars(120, if (it.number % 2 == 0) 48 else 100) }) },
        logoUrl = { channel -> logoOf(channel).takeIf { channel.key != "13" } },
    )

    private fun logoOf(channel: Channel) = "http://logos.invalid/${channel.key}.png"

    /** Without a curve: nothing a machine would draw its own way. */
    private fun bars(width: Int, height: Int) = ImageBitmap(width, height).also { bitmap ->
        val canvas = Canvas(bitmap)
        listOf(Color(0xFF2E86DE), Color.White, Color(0xFFE74C3C)).forEachIndexed { index, colour ->
            canvas.drawRect(Rect(Offset(width / 3f * index, 0f), Size(width / 3f, height.toFloat())), Paint().apply { color = colour })
        }
    }

    /** For a profile that wants no number, in the grid, above it, in the window and on the sheet. */
    @Test
    fun withoutTheNumbers() = screenshots("guide-no-numbers", ::settled) { level -> Guide(level = level, showsNumbers = false) }

    @Test
    fun anEmptyWindowWithoutTheNumbers() = screenshot("guide-window-empty-no-numbers", ::settled) { Guide(isPlaying = false, isWindowEmpty = true, showsNumbers = false) }

    @Test
    fun theSheetWithoutTheNumbers() = screenshot("guide-sheet-no-numbers", then = { settled(); openSheet() }) { Guide(showsNumbers = false) }

    /** The picture of what plays is not under it. */
    @Test
    fun underTheRail() = screenshot("rail-over-guide", ::settled) { Guide(isUnderTheRail = true) }

    @Test
    fun withinTheWidestMargin() = screenshot("margin-guide", ::settled) { Guide(margin = 5) }

    @Test
    fun theSheetWithinTheWidestMargin() = screenshot("margin-sheet", then = { settled(); openSheet() }) { Guide(margin = 5) }

    @Test
    fun theSheetOfWhatPlays() = screenshot("guide-sheet", then = { settled(); openSheet() }) { Guide() }

    @Test
    fun theSheetOfThePast() = screenshot("guide-sheet-past", then = { settled(); press(Key.DirectionLeft); openSheet() }) { Guide() }

    @Test
    fun theSheetOfWhatIsToComeInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("guide-sheet-to-come-$language", then = { settled(); press(Key.DirectionRight); openSheet() }) { Guide(language = language) }
    }

    @Test
    fun aReminderTakenOffAfterItWasSet() = screenshot(
        "guide-reminder-sheet",
        then = { settled(); press(Key.DirectionRight); openSheet(); press(Key.DirectionCenter); openSheet(); press(Key.DirectionRight) },
    ) { Guide(source = { guideSource(reminders = FakeReminders().source) }) }

    @Test
    fun aReminderThatWasSet() = screenshot("guide-reminder-set", then = { settled(); press(Key.DirectionRight); openSheet(); press(Key.DirectionCenter) }) {
        Guide(source = { guideSource(reminders = FakeReminders().source) })
    }

    @Test
    fun aReminderThatWasSetInLargeTexts() = screenshot("guide-reminder-set-large", then = { settled(); press(Key.DirectionRight); openSheet(); press(Key.DirectionCenter) }) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
            Guide(language = "de", source = { guideSource(reminders = FakeReminders().source) })
        }
    }

    @Test
    fun aReminderThatWasSetFromRightToLeft() = screenshot("guide-reminder-set-rtl", then = { settled(); press(Key.DirectionLeft); openSheet(); press(Key.DirectionCenter) }) {
        Guide(direction = LayoutDirection.Rtl, source = { guideSource(reminders = FakeReminders().source) })
    }

    /** Nothing plays: there is no picture. A channel without a guide, one with a hole, a long programme. */
    @Test
    fun aChannelWithoutAGuide() = screenshot("guide-no-guide", ::settled) { Guide(number = 21, isPlaying = false) }

    /** Nothing plays yet: the window shows the channel under the remote. */
    @Test
    fun anEmptyWindow() = screenshots("guide-window-empty", ::settled) { level -> Guide(level = level, isPlaying = false, isWindowEmpty = true) }

    /** On what can be seen again, that is what it shows. */
    @Test
    fun anEmptyWindowOnAPastProgrammeInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("guide-window-empty-past-$language", then = { settled(); press(Key.DirectionLeft) }) { Guide(language = language, isPlaying = false, isWindowEmpty = true) }
    }

    @Test
    fun byTheme() = screenshot("guide-theme", ::settled) { Guide(number = 3, ranking = ChannelRanking.THEME) }

    @Test
    fun longTextsInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("guide-long-$language", then = { settled(); press(Key.DirectionLeft) }) { Guide(12_345, language = language, samples = LONG, source = ::longSource) }
    }

    @Test
    fun theSheetWithLongTexts() = screenshot("guide-sheet-long", then = { settled(); press(Key.DirectionLeft); openSheet() }) {
        Guide(12_345, language = "de", samples = LONG, source = ::longSource)
    }

    /** A summary that goes far beyond the room of the sheet: it is read on with Down, to the last line. */
    @Test
    fun theSheetWithAVeryLongSummary() = screenshot("guide-sheet-very-long", then = { settled(); openSheet() }) {
        Guide(source = { guideSource(summary = VERY_LONG_SUMMARY) })
    }

    @Test
    fun theSheetWithAVeryLongSummaryReadOn() = screenshot("guide-sheet-very-long-read", then = { settled(); openSheet(); repeat(4) { press(Key.DirectionDown) } }) {
        Guide(source = { guideSource(summary = VERY_LONG_SUMMARY) })
    }

    @Test
    fun theSheetWithAVeryLongSummaryAtTheEnd() = screenshot("guide-sheet-very-long-end", then = { settled(); openSheet(); repeat(40) { press(Key.DirectionDown) } }) {
        Guide(source = { guideSource(summary = VERY_LONG_SUMMARY) })
    }

    @Test
    fun theSheetWithAVeryLongSummaryInLargerTexts() = screenshot("guide-sheet-very-long-large", then = { settled(); openSheet() }) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 1.3f)) {
            Guide(source = { guideSource(summary = VERY_LONG_SUMMARY) })
        }
    }

    @Test
    fun theSheetWithAVeryLongSummaryInLargerTextsAtTheEnd() = screenshot("guide-sheet-very-long-large-end", then = { settled(); openSheet(); repeat(40) { press(Key.DirectionDown) } }) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 1.3f)) {
            Guide(source = { guideSource(summary = VERY_LONG_SUMMARY) })
        }
    }

    @Test
    fun theSheetWithAVeryLongSummaryAndTitle() = screenshot("guide-sheet-very-long-title", then = { settled(); press(Key.DirectionLeft); openSheet() }) {
        Guide(12_345, language = "fr", samples = LONG, source = { guideSource(summary = VERY_LONG_SUMMARY) { _ -> listOf(listed(-24 * 60, -60, "Championnat du monde d'endurance : la course de vingt-quatre heures, résumé et analyses complètes de tous les équipages engagés cette année"), listed(-60, 3, "Le Journal"), listed(3, 8, "Météo")) } })
    }

    @Test
    fun largerTexts() = screenshot("guide-large", ::settled) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Guide() }
    }

    @Test
    fun rightToLeft() = screenshot("guide-rtl", ::settled) { Guide(isPlaying = false, direction = LayoutDirection.Rtl) }

    /** Left from what is on, on a channel without replay: the column of the groups over the start of the grid, France open. */
    private fun intoTheColumn() {
        settled()
        press(Key.DirectionLeft)
    }

    @Test
    fun theColumnOfTheGroups() = screenshots("guide-groups", ::intoTheColumn) { level ->
        Guide(number = 13, level = level, ranking = ChannelRanking.COUNTRY_THEME)
    }

    @Test
    fun theColumnOfTheGroupsInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("guide-groups-$language", ::intoTheColumn) { Guide(number = 13, ranking = ChannelRanking.COUNTRY_THEME, language = language) }
    }

    /** At the level of the countries, the grid of the theme the remote would arrive on. */
    @Test
    fun theColumnOnTheCountries() = screenshot("guide-groups-countries", then = { intoTheColumn(); press(Key.DirectionLeft); press(Key.DirectionDown) }) {
        Guide(number = 13, ranking = ChannelRanking.COUNTRY_THEME)
    }

    @Test
    fun theColumnOfTheGroupsInLargerTexts() = screenshot("guide-groups-large", ::intoTheColumn) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
            Guide(number = 13, ranking = ChannelRanking.COUNTRY_THEME)
        }
    }

    /** Right to left, the column is on the right, unfolded by the arrow that points there. */
    @Test
    fun theColumnOfTheGroupsRightToLeft() = screenshot("guide-groups-rtl", then = { settled(); press(Key.DirectionRight) }) {
        Guide(number = 13, ranking = ChannelRanking.COUNTRY_THEME, direction = LayoutDirection.Rtl)
    }

    /** Its channels in its order, with its numbers; the remote on the one that is gone. */
    @Test
    fun aPlaylist() = screenshots("guide-playlist", then = { settled(); press(Key.DirectionDown) }) { level ->
        Guide(number = 13, level = level, playlists = PLAYLISTS, group = EVENING.key)
    }

    @Test
    fun aPlaylistInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("guide-playlist-$language", then = { settled(); press(Key.DirectionDown); press(Key.DirectionCenter) }) {
            Guide(number = 13, language = language, playlists = PLAYLISTS, group = EVENING.key)
        }
    }

    /** The playlists first in the column, parted from the groups. */
    @Test
    fun theColumnWithPlaylists() = screenshots("guide-playlists-column", then = { settled(); press(Key.DirectionLeft) }) { level ->
        Guide(number = 13, level = level, playlists = PLAYLISTS, group = EVENING.key)
    }

    @Test
    fun onWhatMakesAPlaylist() = screenshot("guide-new-playlist", then = { settled(); press(Key.DirectionLeft); repeat(PLAYLISTS.size) { press(Key.DirectionDown) } }) {
        Guide(number = 13, playlists = PLAYLISTS, group = EVENING.key, actions = ALL)
    }

    @Test
    fun anEmptyPlaylistInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("guide-playlist-empty-$language", then = { settled(); press(Key.DirectionLeft); press(Key.DirectionDown) }) {
            Guide(number = 13, language = language, playlists = PLAYLISTS, group = EVENING.key)
        }
    }

    /** The sheet with its way to the playlists, from one that is to come: it has the most buttons. */
    @Test
    fun theSheetWithPlaylistsInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("guide-sheet-playlists-$language", then = { settled(); press(Key.DirectionRight); openSheet(); press(Key.DirectionRight) }) {
            Guide(language = language, playlists = PLAYLISTS, actions = ALL)
        }
    }

    /** The one with the most buttons: of the channels watched last, on what is to come. */
    @Test
    fun theSheetOfARecentChannelInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("guide-sheet-recent-$language", then = { settled(); press(Key.DirectionRight); openSheet(); repeat(2) { press(Key.DirectionRight) } }) {
            Guide(language = language, playlists = PLAYLISTS, actions = ALL, recent = listOf(13, 11), group = OrderContainer.Recent.encode())
        }
    }

    @Test
    fun theChoiceOfAPlaylist() = screenshots("guide-menu-playlists", then = { settled(); openSheet(); press(Key.DirectionRight); press(Key.DirectionCenter) }) { level ->
        Guide(level = level, playlists = PLAYLISTS, actions = ALL)
    }

    @Test
    fun theMenuOfAChannelOfAPlaylist() = screenshot("guide-menu-in-playlist", then = { settled(); openSheet(); press(Key.DirectionRight); press(Key.DirectionCenter) }) {
        Guide(number = 13, playlists = PLAYLISTS, group = EVENING.key, actions = ALL)
    }

    @Test
    fun theMenuOfAPlaylistInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("guide-menu-playlist-$language", then = { settled(); press(Key.DirectionLeft); openSheet() }) {
            Guide(number = 13, language = language, playlists = PLAYLISTS, group = EVENING.key, actions = ALL)
        }
    }

    /** A group of the source has that menu too, for a playlist to be made from there. */
    @Test
    fun theMenuOfAGroup() = screenshots("guide-menu-group", then = { intoTheColumn(); openSheet() }) { level ->
        Guide(number = 13, level = level, playlists = PLAYLISTS, actions = ALL)
    }

    @Test
    fun anEmptyGroupInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("guide-group-empty-$language", then = { settled(); press(Key.DirectionLeft); repeat(4) { press(Key.DirectionDown) } }) {
            Guide(number = 13, language = language, playlists = PLAYLISTS, group = EVENING.key, personal = mapOf("Dimanche" to emptyList()), actions = ALL)
        }
    }

    @Test
    fun aPlaylistInLargerTexts() = screenshot("guide-playlist-large", then = { settled(); press(Key.DirectionDown) }) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Guide(number = 13, playlists = PLAYLISTS, group = EVENING.key) }
    }

    private fun longSource() = guideSource(summary = LONG_SUMMARY) {
        // Yesterday's, so that its day shows too.
        listOf(listed(-24 * 60, -60, "Championnat du monde d'endurance : la course de vingt-quatre heures, résumé et analyses"), listed(-60, 3, "Le Journal de la rédaction nationale"), listed(3, 8, "Météo"), listed(8, 200, null))
    }

    private companion object {
        val ALL = MenuAction.entries.toSet()

        /** France with more channels than the screen has lines. */
        val LONGER = GuideSamples.channels + List(6) { ListedSample(30 + it, "Rive ${it + 1}", "FR", "news") }
        val EVENING = EffectivePlaylist(
            "evening", "Soirée",
            listOf(13 to "Stade+", 404 to "Mosane 3", 3 to "Arena 1", 1 to "Canal Meuse", 14 to "Ciné Rive").mapIndexed { rank, (number, name) ->
                val channel = Channel("s", "$number")
                PlaylistChannel(channel, rank + 1, name, listOf(channel), isMissing = number == 404)
            },
        )
        val PLAYLISTS = listOf(EVENING, EffectivePlaylist("sport", "Playlist 1", emptyList()))
        val LONG = listOf(
            ListedSample(12_345, "France Télévisions Grand Est Alsace Champagne-Ardenne Lorraine HD", "FR", "documentary", replayDays = 14),
            ListedSample(99_999, "Donaudampfschifffahrtsgesellschaft", null, "entertainment"),
            ListedSample(7, "Nachrichten rund um die Uhr", "DE", "news", replayDays = 7),
        )
        val VERY_LONG_SUMMARY = (1..6).joinToString(" ") { "Paragraphe $it : $LONG_SUMMARY" } + " Fin."
        const val LONG_SUMMARY = "Une course hors du commun, racontée par celles et ceux qui la préparent toute l'année : mécaniciens, ingénieures, pilotes et " +
            "bénévoles se relaient nuit et jour au bord de la piste. Le film suit trois équipages, de la première séance d'essais jusqu'au drapeau à damier, " +
            "dans la pluie, le brouillard et la fatigue. Avec des images d'archives restaurées et des entretiens inédits, il revient aussi sur cent ans de records, " +
            "de drames et de victoires, et sur ce que l'épreuve a changé dans les voitures de tous les jours."
    }

    /** The digits typed over the grid, and the channel they lead to, over the corner of the picture. */
    private fun typeOverTheGrid() {
        settled()
        listOf(Key.One, Key.Four).forEach { key -> compose.onAllNodesWithTag(GUIDE_TAG).onLast().performKeyInput { pressKey(key) } }
        compose.waitForIdle()
    }

    @Test
    fun aNumberTyped() = screenshots("guide-number", ::typeOverTheGrid) { level -> Guide(level = level) }

    @Test
    fun aNumberTypedInLargerTexts() = screenshot("guide-number-large", ::typeOverTheGrid) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { Guide() }
    }
}
