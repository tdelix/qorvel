package io.github.zimbrel.qorvel.tv.guide

import android.content.Context
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.db.ReminderEnd
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.tv.DeviceZone
import io.github.zimbrel.qorvel.core.remote.Gesture
import io.github.zimbrel.qorvel.core.remote.KeyBinding
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.core.remote.RemoteMapping
import io.github.zimbrel.qorvel.tv.channels.InsetShows
import io.github.zimbrel.qorvel.tv.channels.LOGO_READ_SIZE
import io.github.zimbrel.qorvel.tv.channels.said
import io.github.zimbrel.qorvel.tv.remote.LocalRemoteControls
import io.github.zimbrel.qorvel.tv.remote.RemoteControls
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.live.SAMPLE_TIME
import io.github.zimbrel.qorvel.tv.live.SAMPLE_ZONE
import io.github.zimbrel.qorvel.tv.logo.FakeLogoLoader
import io.github.zimbrel.qorvel.tv.logo.LOGO_PICTURE_TAG
import io.github.zimbrel.qorvel.tv.logo.Logo
import io.github.zimbrel.qorvel.tv.logo.LogoLoader
import io.github.zimbrel.qorvel.tv.reminders.FakeReminders
import io.github.zimbrel.qorvel.tv.reminders.reminderOf
import io.github.zimbrel.qorvel.tv.ui.REMINDER_SIGN_TAG
import io.github.zimbrel.qorvel.tv.ui.ScreenBand
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlin.math.abs
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import androidx.compose.runtime.ExperimentalComposeApi
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors

/** What the guide shows and what its keys lead to, with fictive channels at 20:41. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp-mdpi")
@RunWith(RobolectricTestRunner::class)
class GuideScreenTest {

    @get:Rule(order = 0)
    val zone = DeviceZone(SAMPLE_ZONE)

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    /** Where the times start, and how wide a half hour is: one dp is one pixel here. */
    private val ts = TIMES_START.value
    private val slot = SLOT_WIDTH.value

    private val led = mutableListOf<String>()
    private val asked = mutableListOf<Instant>()
    private var time = SAMPLE_TIME
    private val reminders = FakeReminders()
    private var lists by mutableStateOf(listsOf(GuideSamples.channels, favourites = listOf(12, 4)))

    /** What the window above the guide plays, as the screens that show it tell. */
    private var shown by mutableStateOf<InsetShows<Channel>?>(null)

    /** Whether the guide has the keys, and not what is above it. */
    private var hasRemote by mutableStateOf(true)

    private fun show(
        number: Int = 11,
        group: String? = null,
        ranking: ChannelRanking = ChannelRanking.COUNTRY,
        source: GuideSource = guideSource(clock = object : Clock { override fun now() = time }, asked = { _, start -> asked += start }, reminders = reminders.source),
        direction: LayoutDirection = LayoutDirection.Ltr,
        fontScale: Float = 1f,
        language: String = "fr",
        remote: RemoteControls = RemoteControls(),
    ) {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            InterfaceLanguage(language) {
                QorvelTheme {
                    CompositionLocalProvider(
                        LocalLayoutDirection provides direction,
                        LocalDensity provides Density(LocalDensity.current.density, fontScale),
                        LocalRemoteControls provides remote,
                    ) {
                        GuideScreen(
                            lists, ranking, GuideSamples.channel(number), group, source,
                            onPlay = { channel, inGroup -> led += "play ${channel.key} in $inGroup" },
                            onReplay = { channel, _, programme -> led += "replay ${channel.key} ${programme.title} ${(programme.stop - programme.start).inWholeMinutes}" },
                            onTop = { led += "close" },
                            shown = shown,
                            hasRemote = hasRemote,
                            onFullScreen = { led += "full screen" },
                        )
                    }
                }
            }
        }
        rest()
    }

    private fun rest() {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
    }

    private fun press(key: Key) = press(listOf(key))

    private fun press(keys: List<Key>) = keys.forEach {
        compose.onNodeWithTag(GUIDE_TAG).performKeyInput { pressKey(it) }
        compose.waitForIdle()
    }

    private fun title() = compose.onNodeWithTag(GUIDE_TITLE_TAG).fetchSemanticsNode().config[SemanticsProperties.Text].single().text

    private fun titles(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes()
        .sortedBy { it.boundsInRoot.top }.map { it.config[SemanticsProperties.Text].single().text }

    private fun cell(title: String) = compose.onNode(hasText(title) and !hasTestTag(GUIDE_TITLE_TAG) and !hasAnyAncestor(hasTestTag(GUIDE_SHEET_TAG)))

    private fun bounds(title: String) = cell(title).fetchSemanticsNode().boundsInRoot

    /** The channels, beside their programmes. */
    private fun lines() = compose.onAllNodes(hasText("", substring = true)).fetchSemanticsNodes().map { it.boundsInRoot }.filter { it.left == ScreenBand.WIDTH.value + 12f && it.top > 210f }

    private fun exists(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun told() = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)).fetchSemanticsNodes()
        .single { SemanticsProperties.ContentDescription in it.config }.config[SemanticsProperties.ContentDescription].single()

    private fun pressLong() {
        compose.onNodeWithTag(GUIDE_TAG).performKeyInput { pressKey(Key.DirectionCenter, pressDurationMillis = 700) }
        compose.waitForIdle()
    }

    private val sheet get() = compose.onNodeWithTag(GUIDE_SHEET_TAG)

    /** Whether the column of the groups shows [text]. */
    private fun inColumn(text: String) =
        compose.onAllNodes(hasText(text) and hasAnyAncestor(hasTestTag(GUIDE_GROUPS_TAG)), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /** The loader of the former level is closed: it would give nothing any more. */
    @Test
    fun aNewLevelBringsItsOwnLogos() {
        val levels = MutableStateFlow(RenderLevel.STANDARD)
        var loaders = 0
        show(source = guideSource(levels = levels, logos = { FakeLogoLoader().also { loaders++ } }))
        assertEquals(1, loaders)

        levels.value = RenderLevel.LIGHT
        compose.waitForIdle()
        assertEquals(2, loaders)
    }

    /** France with twelve channels more: a group longer than the screen. */
    private val longer = GuideSamples.channels + List(12) { ListedSample(30 + it, "Rive ${it + 1}", "FR", "news") }

    @Test
    fun sevenLinesOfTheGroupUnderItsNameAndTheHalfHours() {
        lists = listsOf(longer, favourites = listOf(12, 4))
        show(number = 12)
        compose.onNodeWithTag(GUIDE_TAG).assertIsFocused()
        assertEquals("its name alone, above the grid", listOf("France"), titles(GUIDE_GROUP_TAG))
        val tops = listOf("Hexa", "Info 24", "Stade+", "Ciné Rive", "Doc Atlas", "Rive 1")
            .map { name -> compose.onAllNodes(hasText(name)).fetchSemanticsNodes().map { it.boundsInRoot.top }.filter { it > 210f }.min() }
        assertEquals("in the order of the list", tops.sorted(), tops)
        assertTrue("only the channels of the group", !exists("Canal Meuse") && !exists("Albion One"))
        assertEquals(List(7) { 44f }, lines().map { it.height })
        listOf("20:00", "20:30", "21:00", "21:30", "22:00").forEach { compose.onNodeWithText(it).assertExists() }
        compose.onNodeWithText("22:30").assertDoesNotExist()
        assertTrue("its country beside each channel", compose.onAllNodesWithText("FR", useUnmergedTree = true).fetchSemanticsNodes().size >= 4)
    }

    /** Opened from the favourites, it shows them, under their name. */
    @Test
    fun itOpensInTheGroupTheChannelWasWatchedIn() {
        show(number = 12, group = lists.of(ChannelRanking.COUNTRY).groups[0].key)
        assertEquals(listOf("Favoris"), titles(GUIDE_GROUP_TAG))
        assertEquals("Le Journal", title())
        assertTrue(exists("Arena 2") && !exists("Hexa"))
    }

    @Test
    fun theProgrammeOnAirOnTheChannelIsSelectedAndToldAbove() {
        show()
        cell("Le Quiz du soir").assert(isSelected())
        assertEquals("Le Quiz du soir", title())
        compose.onNodeWithText("France · 11 Hexa").assertExists()
        compose.onNodeWithText(" · 20:30 – 21:00").assertExists()
        compose.onNodeWithText(GuideSamples.SUMMARY).assertExists()

        press(Key.DirectionRight)
        cell("Les Voisins").assert(isSelected())
        compose.onNodeWithText(GuideSamples.SUMMARY).assertDoesNotExist()
        rest()
        compose.onNodeWithText(GuideSamples.SUMMARY).assertExists()
    }

    /** What is said of a programme is one more read: those a key held down crosses are not worth it. */
    @Test
    fun theSummaryWaitsForTheRemoteToRest() {
        show()
        asked.clear()
        press(listOf(Key.DirectionRight, Key.DirectionRight, Key.DirectionDown))
        assertEquals(emptyList<Instant>(), asked)
        rest()
        assertEquals(1, asked.size)
    }

    @Test
    fun channelPlusAndMinusShowTheNextAndThePreviousGroupAtTheSameTime() {
        show(number = 1)
        press(Key.DirectionRight)
        assertEquals("Le Grand Soir", title())
        press(Key.ChannelUp)
        assertEquals(listOf("France"), titles(GUIDE_GROUP_TAG))
        assertEquals("on its first channel, at 21:00", "Les Voisins", title())
        compose.onNode(hasText("Hexa") and isSelected()).assertExists()
        press(Key.ChannelUp)
        assertEquals(listOf("Royaume-Uni"), titles(GUIDE_GROUP_TAG))
        assertEquals("Albion One", title())
        press(Key.ChannelDown)
        assertEquals("Les Voisins", title())
        compose.onNodeWithTag(GUIDE_GROUPS_TAG).assertDoesNotExist()
    }

    @Test
    fun aProgrammeIsAsWideAsItLastsAndStopsAtTheEdges() {
        show()
        val half = bounds("Les Voisins")
        assertEquals("half an hour out of two and a half", slot - 3f, half.width, 1f)
        assertEquals(ts + slot * 2, half.left, 1f)
        val started = bounds("Orbitale")
        assertEquals("started at 20:00", ts, started.left, 1f)
        assertEquals("what started before is cut", ts, bounds("Cuisine à quatre").left, 1f)
        assertEquals("what ends after is cut", 940f - 3f, bounds("Questions de famille").right, 1f)
        assertTrue(bounds("Cuisine à quatre").width < slot + 5f)
    }

    private fun drawn() = compose.onAllNodes(isRoot()).onFirst().captureToImage().toPixelMap()

    /** Where the cell of [title] goes from one tone to the other, just above its bottom: under the line of the time, [before] on its left and [after] on its right. */
    private fun edgeOfThePast(title: String, before: Color, after: Color): Int {
        val cell = bounds(title)
        val pixels = drawn()
        val y = cell.bottom.toInt() - 3
        val line = lineOfTheTime(y, cell.left.toInt() until cell.right.toInt()) ?: error("no line on $title")
        fun tones(columns: IntRange) = columns.map { pixels[it, y].toArgb() }.toSet()
        assertEquals("before the line", setOf(before.toArgb()), tones(cell.left.toInt() + 5..line - 3))
        assertEquals("after it", setOf(after.toArgb()), tones(line + 2..cell.right.toInt() - 5))
        return line
    }

    /** The middle of the line of the time at the height [y] in [columns], by default over the first programmes, right above them; null where there is none. */
    private fun lineOfTheTime(y: Int = lines().minOf { it.top }.toInt(), columns: IntRange = ts.toInt() until 940): Int? {
        val pixels = drawn()
        val drawn = columns.filter { x -> pixels[x, y] == CadranColors.DefaultAccent }
        if (drawn.isEmpty()) return null
        assertEquals("one line, two pixels wide", listOf(drawn.first(), drawn.first() + 1), drawn)
        return drawn.last()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theProgrammeOnAirIsFilledUpToTheLineOfTheTimeWhichMovesOn() {
        show()
        val before = edgeOfThePast("Orbitale", CadranColors.ProgrammeElapsed, CadranColors.ProgrammeOnAir)
        assertEquals("two hours and a half in the width of five half hours", ts + slot * 5 * 41 / 150, before.toFloat(), 2f)
        time += 12.minutes
        compose.mainClock.advanceTimeBy(6_000)
        compose.waitForIdle()
        val after = edgeOfThePast("Orbitale", CadranColors.ProgrammeElapsed, CadranColors.ProgrammeOnAir)
        assertEquals(before + slot * 5 * 12 / 150, after.toFloat(), 1f)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun whatStartedBeforeTheWindowIsFilledByWhatItShows() {
        show()
        // From 19:30 to 21:30: a third of it is past at 20:10, but less of what shows.
        assertEquals(lineOfTheTime(), edgeOfThePast("Rugby : le Tournoi", CadranColors.ProgrammeElapsed, CadranColors.ProgrammeOnAir))
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun rightToLeftTheProgrammeOnAirIsFilledFromTheRight() {
        show(direction = LayoutDirection.Rtl)
        val edge = edgeOfThePast("Orbitale", CadranColors.ProgrammeOnAir, CadranColors.ProgrammeElapsed)
        assertEquals(960f - ts - slot * 5 * 41 / 150, edge.toFloat(), 2f)
        assertEquals("the past is on the right", CadranColors.ProgrammeElapsed.toArgb(), drawn()[bounds("Orbitale").right.toInt() - 5, bounds("Orbitale").bottom.toInt() - 3].toArgb())
    }

    /** The one selected is filled with the accent to its edges, without a rounded end. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theSelectedProgrammeIsFilledWithTheAccent() {
        show()
        press(Key.DirectionRight)
        val selected = bounds("Les Voisins")
        val pixels = drawn()
        listOf(selected.left.toInt() + 1, selected.right.toInt() - 2).forEach { x ->
            assertEquals(CadranColors.DefaultAccent.toArgb(), pixels[x, selected.center.y.toInt()].toArgb())
        }
        assertEquals("the end is straight", CadranColors.DefaultAccent.toArgb(), pixels[selected.left.toInt() + 4, selected.top.toInt() + 1].toArgb())
    }

    /**
     * From the first channel to the last one shown, and no further: whatever each of them has, a programme, a hole or no guide at all. The
     * titles are over it: those of the lines take [title] pixels on each side of their middle.
     */
    private fun assertTheTimeCrossesEveryLine(title: Int = 10) {
        val x = lineOfTheTime() ?: error("no line")
        val pixels = drawn()
        val lines = lines()
        val crossed = lines.minOf { it.top }.toInt() until lines.maxOf { it.bottom }.toInt()
        assertEquals("not crossed", emptyList<Int>(), crossed.filter { y -> lines.none { abs(y + 0.5f - it.center.y) < title } && (x - 1..x).any { pixels[it, y] != CadranColors.DefaultAccent } })
        assertTrue("under the last channel", (crossed.last + 1 until 540).none { y -> pixels[x, y] == CadranColors.DefaultAccent })
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theTimeCrossesEveryLineOfAShortGroupAndStopsThere() {
        show()
        assertEquals(5, lines().size)
        assertTheTimeCrossesEveryLine()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theTimeCrossesTheChannelsWithoutAGuide() {
        show(number = 21)
        assertEquals(3, lines().size)
        // No title goes as far as the time.
        assertTheTimeCrossesEveryLine(title = 0)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theTimeCrossesTheSevenLinesAndStaysThereWhenTheyMove() {
        lists = listsOf(longer)
        show()
        assertTheTimeCrossesEveryLine()
        val before = lineOfTheTime()
        press(List(8) { Key.DirectionDown })
        assertEquals(7, lines().size)
        assertTheTimeCrossesEveryLine()
        assertEquals(before, lineOfTheTime())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theTimeCrossesEveryLineInLargerTexts() {
        lists = listsOf(longer)
        show(fontScale = 2f)
        assertTheTimeCrossesEveryLine(title = 14)
    }

    /** From the end of a programme to the start of the next one, over what is between them. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theLineOfTheTimeIsWholeFromAProgrammeToTheNextOne() {
        time = listed(0, 19, null).stop - 40.seconds
        show(source = guideSource(clock = object : Clock { override fun now() = time }) { listOf(listed(-60, 19, "A"), listed(19, 120, "B")) })
        val first = lineOfTheTime() ?: error("no line")
        repeat(16) {
            assertTheTimeCrossesEveryLine(title = 0)
            time += 5.seconds
            compose.mainClock.advanceTimeBy(6_000)
            compose.waitForIdle()
        }
        val moved = (lineOfTheTime() ?: error("no line")) - first
        assertTrue("$moved", moved >= 5)
    }

    /** The letters have their own colour on the line of the time, and something dark around them; the selected title, which is dark, has its accent around. */
    private fun assertTheTitlesAreOverTheLineOfTheTime(columns: IntRange) {
        val programmes = compose.onAllNodes(hasText(LONG_TITLE) and !hasTestTag(GUIDE_TITLE_TAG)).fetchSemanticsNodes().map { it.boundsInRoot }.sortedBy { it.top }
        assertEquals(5, programmes.size)
        val x = lineOfTheTime(programmes.first().top.toInt() - 1, columns) ?: error("no line")
        val pixels = drawn()
        programmes.forEachIndexed { index, line ->
            val middle = line.center.y.toInt()
            val onIt = (middle - 8..middle + 8).flatMap { y -> (x - 1..x).map { pixels[it, y] } }
            if (index == 0) assertTrue("the selected one: $onIt", onIt.any { it.red < 0.5f }) else {
                assertTrue("$index: $onIt", onIt.any { it.blue > 0.5f })
                assertTrue("$index, around: $onIt", onIt.any { it.red < 0.7f })
            }
            val beside = (line.top.toInt() until line.bottom.toInt()).filter { abs(it + 0.5f - line.center.y) >= 10 }
            assertTrue("$index: whole over and under the title", beside.all { y -> (x - 1..x).all { pixels[it, y] == CadranColors.DefaultAccent } })
        }
    }

    private fun longTitles() = guideSource(clock = object : Clock { override fun now() = time }) { listOf(listed(-60, 120, LONG_TITLE)) }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theTitlesAreOverTheLineOfTheTime() {
        show(source = longTitles())
        assertTheTitlesAreOverTheLineOfTheTime(ts.toInt() until 940)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun rightToLeftTheTitlesAreOverTheLineOfTheTimeToo() {
        show(source = longTitles(), direction = LayoutDirection.Rtl)
        assertTheTitlesAreOverTheLineOfTheTime(20 until 960 - ts.toInt())
    }

    /** Both have the accent: what is dark on each side of the line tells it apart. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theLineOfTheTimeShowsOverTheSelectedProgramme() {
        show()
        val x = lineOfTheTime() ?: error("no line")
        val selected = bounds("Le Quiz du soir")
        assertTrue("$selected", x.toFloat() in selected.left..selected.right)
        val pixels = drawn()
        val y = selected.bottom.toInt() - 3
        assertEquals("the line", CadranColors.DefaultAccent, pixels[x, y])
        assertEquals("what is to come of it", CadranColors.DefaultAccent, pixels[x + 2, y])
        assertTrue("the edge", pixels[x + 1, y] != CadranColors.DefaultAccent && pixels[x - 2, y] != CadranColors.DefaultAccent)
    }

    /** Gone as soon as the window is past it, and back with it. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun thereIsNoLineOfTheTimeInAWindowThatDoesNotHoldIt() {
        show()
        val before = lineOfTheTime()
        press(List(3) { Key.DirectionRight })
        compose.onNodeWithText("20:30").assertDoesNotExist()
        assertEquals(null, lineOfTheTime())
        val pixels = drawn()
        // Without the first one, which has the selected programme.
        lines().sortedBy { it.top }.drop(1).forEach { line ->
            val rows = line.top.toInt() + 4..line.bottom.toInt() - 5
            assertEquals("in a programme", emptyList<Int>(), (ts.toInt() until 940).filter { x -> rows.all { pixels[x, it] == CadranColors.DefaultAccent } })
        }
        press(List(3) { Key.DirectionLeft })
        cell("Le Quiz du soir").assertIsSelected()
        assertTrue(before != null && lineOfTheTime() != null)
    }

    /** In the room those of the list have, and read in the size of the list: the same picture is kept for both. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun aLogoHasTheRoomAndThePictureOfTheList() {
        val asked = mutableListOf<Int>()
        val loader = object : LogoLoader {
            override fun cached(logo: Logo, px: Int): ImageBitmap? = ImageBitmap(96, 32).also { asked += px }
            override suspend fun load(logo: Logo, px: Int, beforeAsking: suspend () -> Unit): ImageBitmap? = null
        }
        show(source = guideSource(logos = { loader }, logoUrl = { channel -> "http://logos.invalid/${channel.key}.png".takeIf { channel.key != "13" } }))
        val logos = compose.onAllNodesWithTag(LOGO_PICTURE_TAG, useUnmergedTree = true).fetchSemanticsNodes().filter { it.boundsInRoot.top > 210f }
        assertEquals("all but the one without a logo", List(4) { IntSize(48, 40) }, logos.map { it.size })
        assertEquals("the one without a logo has the same line", List(5) { 44f }, lines().map { it.height })
        assertEquals(setOf(with(compose.density) { LOGO_READ_SIZE.roundToPx() }), asked.toSet())
    }

    /** Three lines of what is said of the programme; two in larger texts. They end over the help, and not right over it. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theSummaryHasThreeLinesOverTheHelp() {
        for ((scale, expected) in listOf(1f to 3, 1.05f to 3, 1.1f to 2, 2f to 2)) {
            val text = "$scale : " + "Une soirée en direct du studio, avec des invités et de la musique. ".repeat(20)
            show(source = guideSource(summary = text), fontScale = scale)
            val node = compose.onNodeWithText(text).fetchSemanticsNode()
            val layouts = mutableListOf<TextLayoutResult>()
            compose.runOnUiThread { node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts) }
            val layout = layouts.single()
            assertEquals("$scale", expected, layout.lineCount)
            assertTrue("$scale: the last line is cut", layout.multiParagraph.height <= node.size.height + 1f)
            // The screens of the other sizes are still there: their help is at the same height.
            val help = compose.onAllNodesWithTag(GUIDE_HELP_TAG).fetchSemanticsNodes().minOf { it.boundsInRoot.top }
            assertTrue("$scale: ${node.boundsInRoot.bottom} against the help, $help", node.boundsInRoot.bottom <= help - if (expected == 3) 4f else 0f)
        }
    }

    /** On the main menu, or in the column of the groups: the programme it comes back to stays selected, framed and no longer filled. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theSelectedProgrammeIsNoLongerFilledWhileTheRemoteIsElsewhere() {
        fun near(edge: Int, title: String): Int {
            val place = bounds(title)
            return drawn()[place.right.toInt() - edge, place.center.y.toInt()].toArgb()
        }
        val accent = CadranColors.DefaultAccent.toArgb()
        show(number = 13)
        press(Key.DirectionRight)
        val title = title()
        assertEquals("filled", listOf(accent, accent), listOf(near(1, title), near(5, title)))
        hasRemote = false
        compose.waitForIdle()
        cell(title).assertIsSelected()
        assertEquals("framed", accent, near(1, title))
        assertTrue("no longer filled", near(5, title) != accent)
        hasRemote = true
        compose.waitForIdle()
        assertEquals("filled again", accent, near(5, title))

        press(listOf(Key.DirectionLeft, Key.DirectionLeft))
        compose.onNodeWithTag(GUIDE_GROUPS_TAG).assertExists()
        cell(title()).assertIsSelected()
        assertTrue("no longer filled beside the groups", near(5, title()) != accent)
    }

    @OptIn(ExperimentalComposeApi::class)
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theTimeThatPassesComposesNoProgramme() {
        show()
        fun changes() = Recomposer.runningRecomposers.value.sumOf { it.changeCount }
        val before = changes()
        time += 1.minutes
        val edge = edgeOfThePast("Orbitale", CadranColors.ProgrammeElapsed, CadranColors.ProgrammeOnAir)
        compose.mainClock.advanceTimeBy(6_000)
        compose.waitForIdle()
        assertTrue("it moved on", edgeOfThePast("Orbitale", CadranColors.ProgrammeElapsed, CadranColors.ProgrammeOnAir) > edge)
        assertEquals("compositions", before, changes())
    }

    /** It is longer than the window on both sides. */
    @Test
    fun aProgrammeLongerThanTheWindowFillsItsLine() {
        show(number = 23)
        with(bounds("A very long match")) {
            assertEquals(ts, left, 1f)
            assertEquals(937f, right, 1f)
        }
    }

    @Test
    fun theSignOfWhatCanBeSeenAgainIsOnThePastOfTheChannelsThatHaveIt() {
        show()
        val signs = compose.onAllNodesWithTag(GUIDE_REPLAY_TAG, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }
        assertTrue("$signs", signs.any { it.overlaps(bounds("Cuisine à quatre")) })
        assertTrue("$signs", listOf("Le Quiz du soir", "Les Voisins", "Basket : Euroligue").none { title -> signs.any { it.overlaps(bounds(title)) } })
    }

    /** The sheet is a long OK away; what it watches has the whole screen at once. */
    @Test
    fun aLongOkOpensTheSheetWhichWatchesOnTheWholeScreen() {
        show()
        pressLong()
        sheet.assertExists()
        compose.onNode(hasText("11 · Hexa · France")).assertExists()
        compose.onNode(hasText("20:30 – 21:00 · 30 min")).assertExists()
        assertTrue(exists("Regarder"))
        press(listOf(Key.DirectionDown, Key.DirectionRight, Key.ChannelUp))
        assertEquals("the sheet has the keys", "Le Quiz du soir", title())
        assertEquals(emptyList<String>(), led)
        press(Key.DirectionCenter)
        sheet.assertDoesNotExist()
        assertEquals(2, led.size)
        assertTrue("$led", led.first().startsWith("play 11 in ") && !led.first().endsWith("null"))
        assertEquals("full screen", led.last())
    }

    /** Its buttons say what they do, and nothing says the summary but the sheet as it opens. */
    @Test
    fun theSummaryOfTheSheetIsReadAloud() {
        show()
        pressLong()
        val summary = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion) and hasAnyAncestor(hasTestTag(GUIDE_SHEET_TAG)))
            .fetchSemanticsNodes().single().config[SemanticsProperties.Text].single().text
        assertTrue(summary, summary.isNotBlank())
    }

    @Test
    fun theSheetOfThePastPlaysItAgainOnTheWholeScreen() {
        show()
        press(Key.DirectionLeft)
        pressLong()
        assertTrue(exists("Revoir"))
        press(Key.DirectionCenter)
        assertEquals(listOf("replay 11 Cuisine à quatre 120", "full screen"), led)
    }

    /**
     * OK puts in the window what it does not show: the channel, live, for what is on or to come; the programme for what can be seen
     * again. On what it shows, OK gives it the whole screen. No sheet opens. What is over without replay: [GuideReducerTest].
     */
    @Test
    fun okPutsInTheWindowThenGivesTheWholeScreenToWhatItShows() {
        show()
        press(Key.DirectionCenter)
        sheet.assertDoesNotExist()
        assertEquals(1, led.size)
        assertTrue("$led", led.single().startsWith("play 11 in ") && !led.single().endsWith("null"))
        shown = InsetShows(GuideSamples.channel(11), null)
        compose.waitForIdle()
        press(Key.DirectionCenter)
        assertEquals("full screen", led.last())

        // What is to come: its channel, which the window shows already.
        led.clear()
        press(listOf(Key.DirectionRight, Key.DirectionCenter))
        sheet.assertDoesNotExist()
        assertEquals(listOf("full screen"), led)
        assertEquals("no reminder without the sheet", emptyList<String>(), reminders.written)

        // The past that can be seen again, in the window first, from its beginning.
        led.clear()
        press(listOf(Key.DirectionLeft, Key.DirectionLeft, Key.DirectionCenter))
        assertEquals(listOf("replay 11 Cuisine à quatre 120"), led)
        shown = InsetShows(GuideSamples.channel(11), listed(-131, -11, null).start.toEpochMilliseconds())
        compose.waitForIdle()
        press(Key.DirectionCenter)
        assertEquals(listOf("replay 11 Cuisine à quatre 120", "full screen"), led)
        // The live of the channel takes the place of its past.
        press(listOf(Key.DirectionRight, Key.DirectionCenter))
        assertTrue("$led", led.last().startsWith("play 11 in "))
        sheet.assertDoesNotExist()
    }

    @Test
    fun theSheetOfWhatIsToComeClosesAndBackToo() {
        show()
        press(Key.DirectionRight)
        pressLong()
        compose.onNodeWithText("Fermer").assertExists()
        compose.onNodeWithText("Regarder").assertDoesNotExist()
        press(listOf(Key.DirectionRight, Key.DirectionCenter))
        sheet.assertDoesNotExist()
        assertEquals(emptyList<String>(), reminders.written)
        pressLong()
        sheet.assertExists()
        press(Key.Back)
        sheet.assertDoesNotExist()
        assertEquals("the grid is there again", "Les Voisins", title())
        compose.onNodeWithTag(GUIDE_GROUPS_TAG).assertDoesNotExist()
        assertEquals(emptyList<String>(), led)
    }

    /** Left goes from button to button, then out of the sheet, and no further in the same press: the grid keeps its programme. */
    @Test
    fun leftOnTheFirstButtonClosesTheSheet() {
        show()
        press(Key.DirectionRight)
        pressLong()
        press(Key.DirectionRight)
        assertTrue("Left goes to the button before", exists("OK : choisir · Retour : fermer"))
        press(Key.DirectionLeft)
        assertTrue(told(), told().endsWith("Me le rappeler"))
        assertTrue(exists("OK : choisir · Gauche ou Retour : fermer"))
        press(Key.DirectionLeft)
        sheet.assertDoesNotExist()
        compose.onNodeWithTag(GUIDE_GROUPS_TAG).assertDoesNotExist()
        assertEquals("Les Voisins", title())
        press(Key.DirectionLeft)
        assertEquals("the next press is the grid's", "Le Quiz du soir", title())
        assertEquals(emptyList<String>(), led)
    }

    /** Kept down, Left stops at the first button, and what repeats the press that closed the sheet is not for the grid under it. */
    @Test
    fun leftKeptDownOverTheSheetGoesNoFurtherThanItsPress() {
        week()
        pressLong()
        hold(Key.DirectionLeft, 3_000)
        sheet.assertDoesNotExist()
        assertEquals("Day 0 hour 0", title())
        press(Key.DirectionRight)
        pressLong()
        press(Key.DirectionRight)
        assertTrue(told(), told().endsWith("Fermer"))
        hold(Key.DirectionLeft, 3_000)
        sheet.assertExists()
        assertTrue(told(), told().endsWith("Me le rappeler"))
        assertEquals("Day 0 hour 1", title())
    }

    /** The time goes to the left there: the arrow that goes back is Right, for the sheet too, which says so. */
    @Test
    fun rightToLeftTheSheetClosesByRight() {
        show(direction = LayoutDirection.Rtl)
        pressLong()
        assertTrue(exists("OK : choisir · Droite ou Retour : fermer"))
        press(Key.DirectionRight)
        sheet.assertDoesNotExist()
        assertEquals("Le Quiz du soir", title())
    }

    @Test
    fun theSheetOfWhatIsToComeSetsItsReminderThenTakesItOff() {
        show()
        press(Key.DirectionRight)
        pressLong()
        assertEquals("11 Hexa, 21:00 Les Voisins, Me le rappeler", told())
        press(Key.DirectionCenter)
        sheet.assertDoesNotExist()
        assertEquals(listOf("set 11 Les Voisins"), reminders.written)
        compose.onNodeWithText("Rappel mis : Les Voisins, 21:00 – 21:30. Il ne s’affiche que si QorveL est ouverte à ce moment-là.").assertExists()
        assertEquals("11 Hexa, 21:00 Les Voisins, Rappel mis", told())

        pressLong()
        assertEquals("a key takes the notice away", false, exists("Il ne s’affiche que si"))
        assertTrue(exists("Retirer le rappel"))
        press(Key.DirectionCenter)
        assertEquals(listOf("set 11 Les Voisins", "remove 11 Les Voisins"), reminders.written)
        assertTrue(exists("Rappel retiré : Les Voisins"))
        assertEquals("11 Hexa, 21:00 Les Voisins", told())
        assertEquals(emptyList<String>(), led)
    }

    /** Over nothing of the grid: where the help was, which comes back after it. */
    @Test
    fun whatBecameOfAReminderIsToldInThePlaceOfTheHelp() {
        show()
        press(Key.DirectionRight)
        val help = compose.onNodeWithText("OK long : fiche", substring = true).assertExists()
        val grid = bounds("Les Voisins").top
        remind()
        help.assertDoesNotExist()
        val told = compose.onNodeWithText("Rappel mis : Les Voisins", substring = true).fetchSemanticsNode().boundsInRoot
        assertTrue("$told ends above the grid, at $grid", told.bottom < grid && told.top > compose.onNodeWithTag(GUIDE_TITLE_TAG).fetchSemanticsNode().boundsInRoot.bottom)
        compose.mainClock.advanceTimeBy(8_500)
        compose.waitForIdle()
        help.assertExists()
    }

    /** Of what is to come alone: what started is told already. */
    @Test
    fun theSignOfAReminderIsOnItsProgrammeForAsLongAsItHasOne() {
        reminders.all.value = listOf(reminderOf(Channel("s", "11"), listed(-11, 19, "Le Quiz du soir")), reminderOf(Channel("s", "666"), listed(19, 49, "Secret")))
        show()
        assertEquals(emptyList<Rect>(), signs())
        press(Key.DirectionRight)
        remind()
        assertTrue(signs().single().overlaps(bounds("Les Voisins").inflate(20f)))
        remind()
        assertEquals(emptyList<Rect>(), signs())
        remind()
        assertEquals(1, signs().size)
        time += 20.minutes
        compose.mainClock.advanceTimeBy(60_000)
        compose.waitForIdle()
        assertEquals("it is on now", emptyList<Rect>(), signs())
    }

    private fun signs() = compose.onAllNodesWithTag(REMINDER_SIGN_TAG, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }

    /** Its first button sets or takes off the reminder. */
    private fun remind() {
        pressLong()
        press(Key.DirectionCenter)
    }

    /** Of any programme; a long OK on it again does nothing, Back closes it. */
    @Test
    fun aLongOkOpensTheSheetOfAnyProgrammeAndSetsNoReminderByItself() {
        show()
        pressLong()
        sheet.assertExists()
        assertTrue(exists("Regarder"))
        press(Key.Back)
        sheet.assertDoesNotExist()
        press(Key.DirectionRight)
        pressLong()
        sheet.assertExists()
        assertTrue(exists("Me le rappeler"))
        assertEquals(emptyList<String>(), reminders.written)
        pressLong()
        sheet.assertExists()
        press(Key.Back)
        sheet.assertDoesNotExist()
        assertEquals(emptyList<String>(), reminders.written)
        assertEquals(emptyList<String>(), led)
    }

    /** A long OK the user gave the reminder keeps it: only the default changed. */
    @Test
    fun aLongOkSetToTheReminderStaysSo() {
        val kept = RemoteMapping(mapOf(KeyBinding(RemoteContext.GUIDE, RemoteKeys.DPAD_CENTER, Gesture.LONG) to RemoteAction.REMINDER_OR_RECORD))
        show(remote = RemoteControls(kept))
        press(Key.DirectionRight)
        pressLong()
        sheet.assertDoesNotExist()
        assertEquals(listOf("set 11 Les Voisins"), reminders.written)
    }

    @Test
    fun aLongOkDoesNothingOnAChannelWithoutAGuide() {
        show(number = 21)
        pressLong()
        sheet.assertDoesNotExist()
        assertEquals(emptyList<String>(), led)
    }

    @Test
    fun aReminderThatCannotBeSetSaysWhy() {
        show()
        reminders.end = ReminderEnd.WRONG_TIME
        press(Key.DirectionRight)
        remind()
        assertTrue(exists("la date et l’heure de cet appareil sont fausses"))
        reminders.end = ReminderEnd.FAILED
        remind()
        assertTrue(exists("Le rappel n’a pas pu être enregistré"))
    }

    /** It ends while its sheet is open: it is then seen again, from its beginning. */
    @Test
    fun theSheetFollowsTheTime() {
        show()
        pressLong()
        time += 30.minutes
        compose.mainClock.advanceTimeBy(6_000)
        compose.waitForIdle()
        assertEquals("Le Quiz du soir", title())
        assertTrue(exists("Revoir"))
        press(Key.DirectionCenter)
        assertEquals(listOf("replay 11 Le Quiz du soir 30", "full screen"), led)
    }

    /** It starts while its sheet is open: watching it does not come under the remote in the place of closing. */
    @Test
    fun theSheetOfWhatStartsKeepsItsWayOutUnderTheRemote() {
        show()
        press(Key.DirectionRight)
        pressLong()
        press(Key.DirectionRight)
        assertTrue(told(), told().endsWith("Fermer"))
        time += 30.minutes
        compose.mainClock.advanceTimeBy(6_000)
        compose.waitForIdle()
        assertTrue(exists("Regarder"))
        assertTrue(told(), told().endsWith("Fermer"))
        press(Key.DirectionCenter)
        sheet.assertDoesNotExist()
        assertEquals(emptyList<String>(), led)

        // Opened again, it is that of what is on.
        pressLong()
        assertEquals(false, exists("Fermer"))
        press(Key.DirectionCenter)
        assertEquals(2, led.size)
    }

    /** It is even over since: seeing it again does not come there either. */
    @Test
    fun theSheetOfWhatStartedAndEndedKeepsItsWayOutUnderTheRemote() {
        show()
        press(Key.DirectionRight)
        pressLong()
        press(Key.DirectionRight)
        time += 90.minutes
        press(Key.DirectionCenter)
        sheet.assertDoesNotExist()
        assertEquals(emptyList<String>(), led)
    }

    @Test
    fun aChannelWithoutAGuideHasAnEmptyLineAndIsWatchedByOk() {
        show(number = 21)
        assertEquals("Albion One", title())
        compose.onNodeWithText("Aucun programme dans le guide").assertExists()
        compose.onNode(hasText("Albion One") and isSelected()).assertExists()
        press(Key.DirectionRight)
        assertEquals("Albion One", title())
        press(Key.DirectionCenter)
        sheet.assertDoesNotExist()
        assertTrue("$led", led.single().startsWith("play 21 in "))
    }

    /** Nothing says what is on: the next one is selected, and no cell stands for the hole. */
    @Test
    fun aHoleOfTheGuideStaysOneAndTheNextProgrammeIsSelected() {
        show(number = 22)
        assertEquals("The Late News", title())
        val next = bounds("The Late News")
        assertEquals(ts + slot * 3, next.left, 1f)
        val line = compose.onNode(hasText("Albion News")).fetchSemanticsNode().boundsInRoot
        val others = compose.onAllNodes(hasText("", substring = true), useUnmergedTree = false).fetchSemanticsNodes().map { it.boundsInRoot }
            .filter { it.top >= line.top && it.bottom <= line.bottom && it.left > ts && it.right < next.left }
        assertEquals(emptyList<Any>(), others)
    }

    @Test
    fun theTimesFollowTheClockOfTheDevice() {
        val resolver = ApplicationProvider.getApplicationContext<Context>().contentResolver
        Settings.System.putString(resolver, Settings.System.TIME_12_24, "12")
        show(language = "en")
        assertTrue(exists("8:30"))
        assertTrue(!exists("20:30"))
        press(Key.DirectionRight)
        pressLong()
        press(Key.DirectionCenter)
        assertTrue(exists("Reminder set: Les Voisins, 9:00"))
    }

    @Test
    fun aProgrammeWithoutATitleSaysSo() {
        show(source = guideSource { listOf(listed(-11, 60, null)) })
        assertEquals("Programme sans titre", title())
        compose.onNode(hasText("Programme sans titre") and isSelected()).assertExists()
    }

    /** The one that started last is on; the other is over, whatever the guide says of its end. */
    @Test
    fun whereProgrammesOverlapOneAloneIsOn() {
        show(source = guideSource { listOf(listed(-41, 19, "The first"), listed(-11, 49, "The second")) })
        assertEquals("The second", title())
        press(Key.DirectionLeft)
        assertEquals("The first", title())
        compose.onNodeWithText(" · 20:00 – 20:30").assertExists()
        press(Key.DirectionCenter)
        assertEquals(listOf("replay 11 The first 30"), led)
    }

    /** It ends while its sheet is open, on a channel without replay. */
    @Test
    fun theSheetOfWhatCannotBeSeenAgainCloses() {
        show(number = 13)
        pressLong()
        time += 30.minutes
        compose.mainClock.advanceTimeBy(6_000)
        compose.waitForIdle()
        assertTrue(exists("Fermer"))
        press(Key.DirectionCenter)
        sheet.assertDoesNotExist()
        assertEquals(emptyList<String>(), led)
    }

    @Test
    fun itsGroupsAreThoseOfTheRankingOfTheList() {
        show(number = 4, ranking = ChannelRanking.THEME)
        assertEquals(listOf("Sport"), titles(GUIDE_GROUP_TAG))
        press(Key.DirectionLeft)
        assertEquals(listOf("Favoris", "Infos", "Sport", "Jeunesse"), listOf("Favoris", "Infos", "Sport", "Jeunesse").filter(::inColumn))
    }

    /** The channels watched last are a group of the column too, right after the favourites; one of them plays in it. */
    @Test
    fun theChannelsWatchedLastAreAGroupOfItsColumn() {
        lists = lists.withRecent(listOf(GuideSamples.channel(11)))
        show(number = 11, group = OrderContainer.Recent.encode())
        assertEquals(listOf("Récent"), titles(GUIDE_GROUP_TAG))
        press(Key.DirectionCenter)
        assertEquals("play 11 in ${OrderContainer.Recent.encode()}", led.single())
        // Left goes back through the past of the line first.
        repeat(8) { if (!inColumn("Favoris")) press(Key.DirectionLeft) }
        assertEquals(listOf("Favoris", "Récent", "Belgique"), listOf("Favoris", "Récent", "Belgique").filter(::inColumn))
    }

    /** The past can be days away: the hours alone would not say which. */
    @Test
    fun theDayIsToldWhenItIsNotToday() {
        show(number = 23, source = guideSource { listOf(listed(-24 * 60 - 11, -23 * 60, "Yesterday"), listed(-11, 60, "Today")) })
        assertTrue(!exists("juil."))
        press(Key.DirectionLeft)
        assertEquals("Yesterday", title())
        assertTrue(exists("jeu. 9 juil. · 20:30 – 21:41"))
    }

    /** The time goes to the left, and each arrow to what it points at. */
    @Test
    fun rightToLeftTheGridIsMirroredAndItsArrowsToo() {
        show(direction = LayoutDirection.Rtl)
        val next = bounds("Les Voisins")
        assertEquals(960f - (ts + slot * 2), next.right, 1f)
        press(Key.DirectionLeft)
        assertEquals("Les Voisins", title())
        press(listOf(Key.DirectionRight, Key.DirectionRight))
        assertEquals("Cuisine à quatre", title())
    }

    @Test
    fun largerTextsHaveHigherLinesAndAllOfThemShow() {
        lists = listsOf(longer)
        show(fontScale = 2f)
        val lines = lines()
        assertEquals(5, lines.size)
        assertTrue(lines.all { abs(it.height - 44f * 1.3f) < 1.5f && it.bottom <= 540f })
        cell("Le Quiz du soir").assert(isSelected())
    }

    @Test
    fun theSelectedChannelStaysWhenTheListChanges() {
        show()
        press(Key.DirectionRight)
        lists = listsOf(GuideSamples.channels.drop(2))
        rest()
        cell("Les Voisins").assert(isSelected())
        assertEquals("Les Voisins", title())
    }

    @Test
    fun anEmptyListSaysSoAndBackLeavesIt() {
        lists = listsOf(emptyList())
        show()
        compose.onNodeWithText("Aucune chaîne à afficher").assertExists()
        press(listOf(Key.DirectionDown, Key.DirectionCenter, Key.Back))
        assertEquals(listOf("close"), led)
    }

    @Test
    fun whatAServiceReadsFollowsTheRemote() {
        show()
        assertEquals("11 Hexa, 20:30 Le Quiz du soir, En direct", told())
        press(Key.DirectionLeft)
        assertEquals("11 Hexa, 18:30 Cuisine à quatre, Revoir", told())
        press(Key.DirectionRight)
        pressLong()
        assertEquals("11 Hexa, 20:30 Le Quiz du soir, Regarder", told())
    }

    /** In the grid, above it and on the sheet, and for who listens. */
    @Test
    fun aProfileThatWantsNoNumberSeesNoneAndHearsNone() {
        show()
        assertTrue(listOf(11, 12).all { compose.said(it) })
        lists = listsOf(GuideSamples.channels, favourites = listOf(12, 4), showsNumbers = false)
        rest()
        compose.onNodeWithText("France · Hexa").assertExists()
        assertEquals("Hexa, 20:30 Le Quiz du soir, En direct", told())
        assertFalse(listOf(11, 12).any { compose.said(it) })
        pressLong()
        compose.onNode(hasText("Hexa · France")).assertExists()
        assertEquals("Hexa, 20:30 Le Quiz du soir, Regarder", told())
        assertFalse(listOf(11, 12).any { compose.said(it) })
    }

    /** The same programme every evening, and one before it, over a week; the channel can be seen again for as long. */
    private fun week(number: Int = 11) = show(number, source = weekSource())

    private fun weekSource() = guideSource(clock = object : Clock { override fun now() = time }) {
        (-3..3).flatMap { day -> (0 until 24).map { hour -> listed((day * 24 + hour) * 60 - 41, (day * 24 + hour) * 60 + 19, "Day $day hour $hour") } }
    }

    /** Keeps [key] down that long: the test repeats it as Android does, after 0.5 s then every 0.05 s. */
    private fun hold(key: Key, millis: Long) {
        compose.onNodeWithTag(GUIDE_TAG).performKeyInput { pressKey(key, pressDurationMillis = millis) }
        compose.waitForIdle()
    }

    private fun dayShown() = title().substringAfter("Day ").substringBefore(" ").toInt()

    private fun hourShown() = title().substringAfter("hour ").toInt()

    @Test
    fun anArrowKeptDownGoesFromDayToDayAtTheSameTime() {
        week()
        assertEquals("Day 0 hour 0", title())
        hold(Key.DirectionRight, 1_400)
        assertEquals("from programme to programme", 20, hourShown())
        assertEquals(0, dayShown())

        press(Key.DirectionRight)
        assertEquals("the next press too", 21, hourShown())
        press(Key.DirectionLeft)
        hold(Key.DirectionLeft, 1_400)
        assertEquals("Day 0 hour 0", title())

        compose.onNodeWithTag(GUIDE_TAG).performKeyInput { pressKey(Key.DirectionRight, pressDurationMillis = 2_300) }
        compose.waitForIdle()
        assertEquals("two days: at 1.5 s and 2.2 s", 2, dayShown())
        assertEquals("from where the first second and a half led", 21, hourShown())
        assertTrue(exists("dim. 12 juil.") || exists("lun. 13 juil."))
        press(Key.DirectionRight)
        assertEquals("let go, it is a programme again", 22, hourShown())
        assertEquals(2, dayShown())
    }

    @Test
    fun keptDownToTheEndItStaysOnTheLastProgramme() {
        week()
        hold(Key.DirectionRight, 10_000)
        assertEquals("Day 3 hour 23", title())
        compose.onNode(hasText("Day 3 hour 23") and isSelected()).assertExists()
        hold(Key.DirectionLeft, 10_000)
        assertEquals("Day -3 hour 0", title())
    }

    @Test
    fun rightToLeftTheDaysGoWhereTheArrowPoints() {
        show(source = weekSource(), direction = LayoutDirection.Rtl)
        hold(Key.DirectionLeft, 1_600)
        assertEquals("Day 1 hour 21", title())
    }

    @Test
    fun upAndDownKeptDownAndTheSheetDoNotChangeTheDay() {
        week(number = 1)
        hold(Key.DirectionDown, 3_000)
        assertEquals("Day 0 hour 0", title())
        press(listOf(Key.ChannelDown, Key.ChannelDown, Key.DirectionRight))
        pressLong()
        hold(Key.DirectionRight, 3_000)
        sheet.assertExists()
        assertEquals("Day 0 hour 1", title())
        assertTrue("its buttons have the remote", told().endsWith("Fermer"))
    }

    @Test
    fun theHelpSaysHowToGoFromDayToDay() {
        show()
        assertTrue(exists("jour par jour"))
    }

    /** Nothing of the column is there while the remote is in the grid: Left at its start unfolds it, on the group shown. */
    @Test
    fun leftFromWhatIsOnWithoutReplayGoesIntoTheColumnOnTheGroupShown() {
        show(number = 13, ranking = ChannelRanking.COUNTRY_THEME)
        compose.onNodeWithTag(GUIDE_GROUPS_TAG).assertDoesNotExist()
        assertEquals("Rugby : le Tournoi", title())
        press(Key.DirectionLeft)
        compose.onNodeWithTag(GUIDE_GROUPS_TAG).assertExists()
        assertTrue("$led", led.isEmpty())
        assertTrue(told(), told().startsWith("Sport, 1 chaîne"))
        assertEquals("its name stays above the grid", listOf("France · Sport"), titles(GUIDE_GROUP_TAG))
        assertTrue("the countries folded, France open", listOf("Belgique", "France", "Infos", "Sport", "Cinéma").all(::inColumn))
        assertTrue("the themes of a country folded", !inColumn("Jeunesse"))
    }

    /** As in the column of the list; the grid shows the group under the remote at once, on its first channel and what is on. */
    @Test
    fun theKeysOfTheColumnAreThoseOfTheListAndTheGridFollowsThem() {
        show(number = 13, ranking = ChannelRanking.COUNTRY_THEME)
        press(listOf(Key.DirectionLeft, Key.DirectionDown))
        assertEquals(listOf("France · Cinéma"), titles(GUIDE_GROUP_TAG))
        assertEquals("Orbitale", title())
        press(Key.DirectionRight)
        compose.onNodeWithTag(GUIDE_GROUPS_TAG).assertDoesNotExist()
        compose.onNode(hasText("Ciné Rive") and isSelected()).assertExists()
        assertEquals("Orbitale", title())

        press(listOf(Key.DirectionLeft, Key.DirectionLeft))
        assertEquals("through the past first", listOf("France · Cinéma"), titles(GUIDE_GROUP_TAG))
        press(Key.DirectionLeft)
        assertTrue("on the country, folded", told().startsWith("France, "))
        press(Key.DirectionDown)
        assertEquals("the grid of its theme of arrival", listOf("Royaume-Uni · Infos"), titles(GUIDE_GROUP_TAG))
        press(Key.DirectionRight)
        compose.onNodeWithTag(GUIDE_GROUPS_TAG).assertExists()
        press(Key.DirectionCenter)
        compose.onNodeWithTag(GUIDE_GROUPS_TAG).assertDoesNotExist()
        assertEquals("The Late News", title())
        assertTrue("$led", led.isEmpty())
    }

    /** The group left: the channel and the time it was left on. */
    @Test
    fun backIntoTheGroupItLeftTheRemoteIsWhereItWas() {
        show(number = 13)
        press(listOf(Key.DirectionDown, Key.DirectionRight, Key.DirectionLeft, Key.DirectionLeft))
        assertEquals("Minuit à Lisbonne", title())
        press(Key.DirectionLeft)
        compose.onNodeWithTag(GUIDE_GROUPS_TAG).assertExists()
        press(Key.DirectionDown)
        assertEquals("the group under the remote, on its first channel", "Albion One", title())
        press(Key.DirectionUp)
        assertEquals("Minuit à Lisbonne", title())
        press(Key.DirectionRight)
        compose.onNode(hasText("Ciné Rive") and isSelected()).assertExists()
        assertEquals("Minuit à Lisbonne", title())

        press(listOf(Key.DirectionLeft, Key.DirectionDown, Key.DirectionRight))
        assertEquals(listOf("Royaume-Uni"), titles(GUIDE_GROUP_TAG))
        assertEquals("another group: its first channel, now", "Albion One", title())
    }

    @Test
    fun backInTheColumnFoldsTheCountryThenClosesTheGuide() {
        show(number = 13, ranking = ChannelRanking.COUNTRY_THEME)
        press(listOf(Key.DirectionLeft, Key.Back))
        assertTrue(told().startsWith("France, "))
        assertTrue("$led", led.isEmpty())
        press(Key.Back)
        assertEquals(listOf("close"), led)
    }

    /** From the past or what is to come as from what is on: Back does not depend on the time. The window plays on. */
    @Test
    fun backInTheGridGoesIntoTheColumnOnTheGroupShown() {
        show(number = 11, ranking = ChannelRanking.COUNTRY_THEME)
        press(Key.DirectionRight)
        compose.onNodeWithText("Retour : groupes", substring = true).assertExists()
        press(Key.Back)
        compose.onNodeWithTag(GUIDE_GROUPS_TAG).assertExists()
        compose.onNodeWithText("Droite : ouvrir", substring = true).assertExists()
        compose.onNodeWithText("Retour : groupes", substring = true).assertDoesNotExist()
        assertTrue(told(), told().startsWith("Autres, "))
        assertEquals("the grid stays as it was", "Les Voisins", title())
        assertTrue("$led", led.isEmpty())
        press(Key.DirectionRight)
        compose.onNodeWithTag(GUIDE_GROUPS_TAG).assertDoesNotExist()
        assertEquals("and is come back to there", "Les Voisins", title())
        press(listOf(Key.Back, Key.Back))
        assertTrue(told(), told().startsWith("France, "))
        assertTrue("$led", led.isEmpty())
        press(Key.Back)
        assertEquals(listOf("close"), led)
    }

    /** The day the grid jumped to is still to be read: Back need not wait for it. */
    @Test
    fun backGoesIntoTheColumnWhileADayIsAwaited() {
        val source = weekSource()
        show(source = GuideSource(
            { shown, language -> source.windows(shown, language).filter { it.window.from < time + 30.hours } },
            source.programme, source.logoUrl, source.logos, source.clock, source.renderLevel, source.reminders,
        ))
        hold(Key.DirectionRight, 1_600)
        assertEquals("the channel alone: nothing is selected yet", "11 Hexa", told())
        press(Key.Back)
        compose.onNodeWithTag(GUIDE_GROUPS_TAG).assertExists()
        assertTrue("$led", led.isEmpty())
    }

    /** Left kept down goes through the past, then from day to day: only its first press may leave the grid. */
    @Test
    fun leftKeptDownStaysInTheGrid() {
        show(number = 11)
        hold(Key.DirectionLeft, 1_000)
        compose.onNodeWithTag(GUIDE_GROUPS_TAG).assertDoesNotExist()
        assertEquals("Cuisine à quatre", title())
    }

    /** What repeats a key that went into the column is not for the column: it stays on the group. */
    @Test
    fun aKeyKeptDownThatLeftTheGridGoesNoFurther() {
        show(number = 13)
        hold(Key.DirectionLeft, 1_000)
        compose.onNodeWithTag(GUIDE_GROUPS_TAG).assertExists()
        assertEquals("France", told())
    }

    /** The long OK and the reminder are for a programme of the grid: in the column they do nothing. */
    @Test
    fun inTheColumnTheSheetAndTheReminderAreNotAtHand() {
        show(number = 13)
        press(Key.DirectionLeft)
        pressLong()
        sheet.assertDoesNotExist()
        compose.onNodeWithTag(GUIDE_GROUPS_TAG).assertExists()
    }

    /** The key the user gave the reminder does nothing in the column either. */
    @Test
    fun inTheColumnTheReminderKeyDoesNothing() {
        val kept = RemoteMapping(mapOf(KeyBinding(RemoteContext.GUIDE, RemoteKeys.DPAD_CENTER, Gesture.LONG) to RemoteAction.REMINDER_OR_RECORD))
        show(number = 13, remote = RemoteControls(kept))
        press(Key.DirectionLeft)
        val before = told()
        pressLong()
        assertEquals(emptyList<String>(), reminders.written)
        sheet.assertDoesNotExist()
        compose.onNodeWithTag(GUIDE_GROUPS_TAG).assertExists()
        assertEquals(before, told())
    }

    /** Right to left, the column is on the right, and Left leads back from it into the grid. */
    @Test
    fun rightToLeftTheColumnUnfoldsOnTheRight() {
        show(number = 13, direction = LayoutDirection.Rtl)
        press(Key.DirectionRight)
        val column = compose.onNodeWithTag(GUIDE_GROUPS_TAG).fetchSemanticsNode().boundsInRoot
        assertEquals(960f, column.right, 1f)
        press(Key.DirectionLeft)
        compose.onNodeWithTag(GUIDE_GROUPS_TAG).assertDoesNotExist()
    }

    /** As in the list: Up from the first group goes round to the last, and stops there under a key held down. */
    @Test
    fun upFromTheFirstGroupGoesRoundToTheLast() {
        show(number = 3)
        press(Key.DirectionLeft)
        val hold = { compose.onNodeWithTag(GUIDE_TAG).performKeyInput { pressKey(Key.DirectionUp, pressDurationMillis = 1_500) }; rest() }
        hold()
        val first = told()
        press(listOf(Key.DirectionDown, Key.DirectionDown))
        hold()
        assertEquals("held, it stays on the first", first, told())
        press(Key.DirectionUp)
        assertTrue(told(), told() != first)
        press(Key.DirectionDown)
        assertEquals(first, told())
        assertTrue("$led", led.isEmpty())
    }

    /** Left goes from a theme to its country, then out of the guide: one press each, however long it is held. */
    @Test
    fun leftHeldInTheColumnGoesUpOneLevelAlone() {
        show(number = 13, ranking = ChannelRanking.COUNTRY_THEME)
        press(Key.DirectionLeft)
        assertTrue(told(), told().startsWith("Sport, "))
        val held = { compose.onNodeWithTag(GUIDE_TAG).performKeyInput { pressKey(Key.DirectionLeft, pressDurationMillis = 1_500) }; rest() }
        held()
        assertTrue(told(), told().startsWith("France, "))
        assertEquals(emptyList<String>(), led)
        held()
        assertEquals(listOf("close"), led)
        press(Key.DirectionLeft)
        assertEquals("asked again, the column being there", listOf("close", "close"), led)
    }

    /** With no channel, no column is there to go up to. */
    @Test
    fun leftAndBackLeaveAnEmptyGuideAtOnce() {
        lists = listsOf(emptyList())
        show()
        press(Key.DirectionLeft)
        assertEquals(listOf("close"), led)
        press(Key.Back)
        assertEquals(listOf("close", "close"), led)
    }

    /** A group emptied under the guide gives way as in the list: the group the channel goes with, else the first one that has channels. */
    @Test
    fun aGroupEmptiedUnderTheGuideGivesWayAsInTheList() {
        show(number = 14, ranking = ChannelRanking.COUNTRY_THEME)
        assertEquals(listOf("France · Cinéma"), titles(GUIDE_GROUP_TAG))
        lists = listsOf(GuideSamples.channels.filter { it.number != 14 }, favourites = listOf(12, 4))
        rest()
        assertEquals(listOf("Favoris"), titles(GUIDE_GROUP_TAG))
        assertEquals("Le Journal", title())
        press(listOf(Key.DirectionLeft, Key.DirectionLeft))
        compose.onNodeWithTag(GUIDE_GROUPS_TAG).assertExists()
        assertEquals("Favoris", told())
    }

    /** The group shown is lost while the remote went down its grid: the guide goes on in the group its channel has now, on that channel. */
    @Test
    fun aGroupLostUnderTheGuideLeadsToTheGroupItsChannelHasNow() {
        lists = listsOf(GuideSamples.channels, favourites = listOf(12))
        show(number = 3, ranking = ChannelRanking.COUNTRY_THEME)
        val group = titles(GUIDE_GROUP_TAG)
        press(Key.DirectionDown)
        val moved = mapOf(3 to null, 4 to "news")
        lists = listsOf(
            GuideSamples.channels.map { if (it.number in moved) ListedSample(it.number, it.name, it.country, moved[it.number], replayDays = it.replayDays) else it },
            favourites = listOf(12),
        )
        rest()
        assertEquals(listOf("Belgique · Infos"), titles(GUIDE_GROUP_TAG))
        assertTrue(group != titles(GUIDE_GROUP_TAG))
        assertTrue(told(), told().startsWith("4 Arena 2"))
    }
}

/** Longer than any programme shows, for letters to be wherever the line of the time is. */
private val LONG_TITLE = "E".repeat(150)
