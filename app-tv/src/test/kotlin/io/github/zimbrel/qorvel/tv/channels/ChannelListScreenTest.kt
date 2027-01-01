package io.github.zimbrel.qorvel.tv.channels

import android.app.Application
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.db.ReminderState
import io.github.zimbrel.qorvel.core.db.ShownProgramme
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.DeviceZone
import io.github.zimbrel.qorvel.tv.live.SAMPLE_TIME
import io.github.zimbrel.qorvel.tv.live.SAMPLE_ZONE
import io.github.zimbrel.qorvel.tv.logo.FakeLogoLoader
import io.github.zimbrel.qorvel.tv.logo.LOGO_PICTURE_TAG
import io.github.zimbrel.qorvel.tv.logo.Logo
import io.github.zimbrel.qorvel.tv.reminders.FakeReminders
import io.github.zimbrel.qorvel.tv.reminders.reminderOf
import io.github.zimbrel.qorvel.tv.ui.REMINDER_SIGN_TAG
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.language.LocaleFormats
import io.github.zimbrel.qorvel.tv.ui.language.TRANSLATED_LANGUAGES
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import io.github.zimbrel.qorvel.tv.ui.theme.contrastRatio
import java.util.Locale
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The list of the channels under the remote. Fictive channels only. */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class ChannelListScreenTest {

    @get:Rule(order = 0)
    val zone = DeviceZone(SAMPLE_ZONE)

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val samples = listOf(
        ListedSample(1, "Canal Meuse", "BE", null),
        ListedSample(2, "Arena", "BE", "sport", replayDays = 3),
        ListedSample(11, "Hexa", "FR", null, replayDays = 7),
        ListedSample(12, "Stade", "FR", "sport"),
        ListedSample(13, "Azur", "LATAM", "sport"),
    )
    private var lists by mutableStateOf(listsOf(samples, favourites = listOf(12)))
    private var time = SAMPLE_TIME
    private var onAir: (Channel) -> Flow<OnAir> = { flowOf(OnAir("g", onAirNow("Ici ${it.key}"), emptyList())) }
    private val events = mutableListOf<String>()
    private var playedIn: String? = null
    private var logos: (Channel) -> String? = { null }
    private val level = MutableStateFlow(RenderLevel.STANDARD)
    private var inMemory: Map<Logo, ImageBitmap> = emptyMap()
    private var programmes: (Channel) -> Flow<List<ListedProgramme>> = { channel -> flowOf(if (channel.key == "1") emptyList() else evening()) }

    private fun listed(from: Int, to: Int, title: String?) = ListedProgramme(SAMPLE_TIME + from.minutes, SAMPLE_TIME + to.minutes, title)

    private fun onAirNow(title: String?) = ShownProgramme(SAMPLE_TIME - 11.minutes, SAMPLE_TIME + 19.minutes, title, null, emptyList())

    private fun next(title: String?) = ShownProgramme(SAMPLE_TIME + 19.minutes, SAMPLE_TIME + 49.minutes, title, null, emptyList())

    private fun evening() = listOf(
        listed(-120, -60, "Film de l’après-midi"), listed(-60, -11, "Cuisine"), listed(-11, 19, "Le Quiz du soir"), listed(19, 49, "Les Voisins"), listed(49, 79, null),
    )

    private val reminders = FakeReminders()

    /** What the guides kept have of each channel, for its line. */
    private val guide = MutableStateFlow<(Channel) -> List<ListedProgramme>> { emptyList() }

    private val source = ChannelListSource(
        onAir = { channel, _ -> onAir(channel) },
        programmes = { channel, _ -> programmes(channel) },
        logoUrl = { logos(it) },
        logos = { FakeLogoLoader(inMemory) },
        clock = object : Clock { override fun now() = time },
        renderLevel = level,
        organizer = NOTHING_CHANGES,
        reminders = reminders.source,
        guide = { shown, language -> guide.flatMapLatest { given -> guideOf(given)(shown, language) } },
    )

    private var activity: ActivityController<ComponentActivity>? = null
    private var inWindow by mutableStateOf<InsetShows<Channel>?>(null)

    private fun show(number: Int = 11, ranking: ChannelRanking = ChannelRanking.COUNTRY, skipped: Int = 0, textScale: Float = 1f, language: String = "fr", direction: LayoutDirection = LayoutDirection.Ltr) {
        // The screen shown before would answer as well.
        activity?.pause()?.stop()?.destroy()
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        checkNotNull(activity).get().setContent {
            InterfaceLanguage(language) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, textScale), LocalLayoutDirection provides direction) { QorvelTheme {
                    ChannelListScreen(
                        lists, openChannelList(Channel("s", "$number"), ranking), source,
                        onPlay = { channel, group -> events += "play ${channel.key}"; playedIn = group },
                        onClose = { events += "close" },
                        skipped = skipped,
                        shown = inWindow,
                        onReplay = { channel, group, programme -> events += "replay ${channel.key} ${programme.title} ${programme.start - SAMPLE_TIME}"; playedIn = group },
                        onSearch = { events += "search from ${it.focus}" },
                    )
                } }
            }
        }
        compose.waitForIdle()
        settle()
    }

    /** The rows ask for what they show once the remote rests. */
    private fun settle() {
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
    }

    private fun press(key: Key) {
        compose.onNodeWithTag(CHANNEL_LIST_TAG).performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun press(keys: List<Key>) = keys.forEach(::press)

    /** The texts of the line under the remote but when its programme is on, then the names of its signs. */
    private fun cursor(): String = compose.onNodeWithTag(LIST_CURSOR_TAG).fetchSemanticsNode().config.let { line ->
        (line[SemanticsProperties.Text].map { it.text }.filterNot { " – " in it } + line.getOrNull(SemanticsProperties.ContentDescription).orEmpty()).joinToString(" ")
    }

    private fun assertCursorOn(text: String) = assertTrue("on ${cursor()}", text in cursor())

    private fun assertShown(text: String) = compose.onNodeWithText(text).assertIsDisplayed()

    /** The channels of the column, from the top, as what reads the screen has them. */
    private fun rows() = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected) and hasText("Chaîne", substring = true)).fetchSemanticsNodes()
        .sortedBy { it.positionInRoot.y }

    private fun twenty() = List(20) { ListedSample(it + 1, "Chaîne ${it + 1}", "FR", null) }

    @Test
    fun eightChannelsShowWholeWhereverTheRemoteIs() {
        lists = listsOf(twenty())
        for ((number, first) in listOf(1 to 1, 2 to 1, 3 to 1, 10 to 8, 16 to 13, 20 to 13)) {
            show(number)
            val rows = rows()
            assertEquals("on $number", List(8) { "${first + it}" }, rows.map { it.config[SemanticsProperties.Text].first().text })
            rows.forEach { assertEquals("cut on $number", it.size.height.toFloat(), it.boundsInRoot.height, 0.5f) }
            assertEquals("the card alone is higher", 1, rows.count { it.size.height == 88 })
            assertEquals(7, rows.count { it.size.height == 46 })
        }
        for (number in listOf(1, 10, 20)) {
            show(number, textScale = 2f)
            assertEquals("in large texts", 6, rows().size)
            rows().forEach { assertEquals("cut on $number", it.size.height.toFloat(), it.boundsInRoot.height, 0.5f) }
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theLogosAreLargeAndTheNamesUnderEachOther() {
        lists = listsOf(twenty())
        logos = { "http://logo.invalid/${it.key}" }
        // Number 3 has none.
        inMemory = (1..20).filter { it != 3 }.associate { checkNotNull(Logo.of("http://logo.invalid/$it")) to ImageBitmap(48, 12) }
        for (scale in listOf(1f, 2f)) {
            show(2, textScale = scale)
            // The others are those of the window and above the programmes.
            val pictures = compose.onAllNodesWithTag(LOGO_PICTURE_TAG, useUnmergedTree = true).fetchSemanticsNodes().map { it.size }.filter { it.width == 48 }
            assertEquals("the card alone has a higher one", 1, pictures.count { it.height == 60 })
            assertEquals(rows().size - 2, pictures.count { it.height == 40 })
            val starts = (1..6).map { number -> compose.onAllNodesWithText("Chaîne $number", useUnmergedTree = true).fetchSemanticsNodes().minOf { it.positionInRoot.x } }
            assertEquals("at $scale", 1, starts.toSet().size)
        }
    }

    private fun textsOf(row: SemanticsNode) = row.config[SemanticsProperties.Text].map { it.text }

    /** On one line under the name, for the lines as high as without it; the card keeps what it says. */
    @Test
    fun everyLineTellsWhatIsOnItsChannel() {
        lists = listsOf(twenty())
        guide.value = { channel -> listOf(listed(-60, -11, "Fini ${channel.key}"), listed(-11, 19, "Émission ${channel.key}, au titre bien plus long que la place qu’a la ligne d’une chaîne"), listed(19, 49, "Après ${channel.key}")) }
        for (scale in listOf(1f, 2f)) {
            show(10, textScale = scale)
            val rows = rows()
            assertEquals("in texts of $scale", if (scale == 1f) 8 else 6, rows.size)
            rows.filter { it.config[SemanticsProperties.Selected].not() }.forEach { row ->
                val texts = textsOf(row)
                assertEquals("$texts", 4, texts.size)
                assertEquals(ON_NOW, texts[2])
                assertTrue("$texts", texts[3].startsWith("Émission ${texts[0]},"))
            }
            assertEquals("one height, but for the card", 1, rows.map { it.size.height }.filter { it != rows.maxOf { row -> row.size.height } }.distinct().size)
        }
        assertCursorOn("10 Chaîne 10 Ici 10")
    }

    private fun layoutsOf(text: String) = compose.onAllNodesWithText(text, substring = true, useUnmergedTree = true).let { nodes ->
        nodes.fetchSemanticsNodes().indices.map { index -> mutableListOf<TextLayoutResult>().also { results -> nodes[index].performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) } }.single() }
    }

    /** With an accent over a capital and letters under the line; on the card, what comes next as well. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun whatIsOnIsReadableAndWholeInHeightUnderTheName() {
        lists = listsOf(twenty())
        guide.value = { listOf(listed(-11, 19, "Égypte, le jour J")) }
        onAir = { flowOf(OnAir("g", onAirNow("Égypte, le jour J"), listOf(next("À Québec, jusqu’à l’aube")))) }
        for (language in listOf("fr", "de")) for (scale in listOf(1f, 1.15f, 2f)) {
            show(2, textScale = scale, language = language)
            val shown = rows().size
            val names = layoutsOf("Chaîne 1").onEach { assertFalse("a name is cut in $language at $scale", it.hasVisualOverflow || it.isLineEllipsized(0)) }.map { it.layoutInput.style.fontSize.value }
            for ((text, count) in listOf("Égypte" to shown, ON_NOW to shown, "Québec" to 1)) {
                val layouts = layoutsOf(text)
                assertEquals("$text in $language at $scale", count, layouts.size)
                layouts.forEach {
                    assertEquals("on one line", 1, it.lineCount)
                    assertTrue("$text is cut in $language at $scale", it.multiParagraph.height <= it.size.height)
                    assertTrue(it.layoutInput.style.fontSize.value.let { size -> size >= 13f && size < names.min() })
                }
            }
            // Each line as high as what it says, one under the other, and none out of its row.
            val bottoms = compose.onAllNodesWithText("Égypte", substring = true, useUnmergedTree = true).fetchSemanticsNodes().map { it.positionInRoot.y + it.size.height }.sorted()
            rows().zip(bottoms).forEach { (row, bottom) -> assertTrue("$bottom in $language at $scale", bottom <= row.positionInRoot.y + row.size.height) }
        }
    }

    /** Neither a sentence nor a room for what nobody knows: the name is in the middle of its line. A programme without a title says when it is on alone. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun aLineSaysNothingOfWhatIsNotKnown() {
        lists = listsOf(twenty())
        guide.value = { channel ->
            when (channel.key) {
                "1", "2", "3" -> listOf(listed(-11, 19, null))
                "4", "5" -> listOf(listed(-60, -11, "Fini"), listed(19, 49, "Plus tard"))
                "6" -> listOf(listed(-11, 19, "Le Quiz"))
                else -> emptyList()
            }
        }
        show(1)
        rows().drop(1).forEach { row ->
            val (number, name) = textsOf(row)
            val said = when (number) { "6" -> listOf(ON_NOW, "Le Quiz"); "2", "3" -> listOf(ON_NOW); else -> emptyList() }
            assertEquals("$number", said, textsOf(row).drop(2))
            val at = compose.onNodeWithText(name, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            if (said.isNotEmpty()) assertTrue("above what is on", at.center.y < row.boundsInRoot.center.y - 4f)
            else assertEquals("in the middle, $number", row.boundsInRoot.center.y, at.center.y, 1f)
            assertEquals(46, row.size.height)
        }
    }

    /** One programme after the other, and a guide that comes: no line moves for it. */
    @Test
    fun theTitleOfALineFollowsTheTimeAndTheGuide() {
        lists = listsOf(twenty())
        show(1)
        val before = rows().map { it.size to it.positionInRoot }
        fun titles() = rows().drop(1).map { textsOf(it).drop(2) }.distinct()
        assertEquals(listOf(emptyList<String>()), titles())
        guide.value = { listOf(listed(-11, 19, "Le Quiz"), listed(19, 49, "Les Voisins")) }
        settle()
        assertEquals(listOf(listOf(ON_NOW, "Le Quiz")), titles())
        time += 20.minutes
        compose.mainClock.advanceTimeBy(6_000)
        compose.waitForIdle()
        assertEquals(listOf(listOf("21:00 – 21:30", "Les Voisins")), titles())
        assertEquals(before, rows().map { it.size to it.positionInRoot })
    }

    /** What its line showed does not go for the time the card is read. */
    @Test
    fun theCardKeepsTheTitleOfItsLineUntilItsOwnGuideIsRead() {
        guide.value = { listOf(listed(-11, 19, "Quiz ${it.key}")) }
        onAir = { emptyFlow() }
        show()
        press(Key.DirectionDown)
        assertCursorOn("12 Stade Quiz 12")
    }

    /** No provider is asked for a line; what it said of a channel while the remote was on it stays, until its time. */
    @Test
    fun whatAProviderSaidOfAChannelStaysOnItsLine() {
        val asked = mutableListOf<String>()
        onAir = { channel -> asked += channel.key; flowOf(OnAir(guideChannel = null, onAirNow("Court ${channel.key}"), emptyList())) }
        show()
        press(Key.DirectionDown)
        settle()
        assertEquals(listOf("11", "12"), asked.distinct())
        val line = { compose.onNode(hasText("Hexa") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).fetchSemanticsNode().let(::textsOf) }
        assertEquals(listOf("11", "Hexa", ON_NOW, "Court 11"), line())
        time += 20.minutes
        compose.mainClock.advanceTimeBy(6_000)
        compose.waitForIdle()
        assertEquals(listOf("11", "Hexa"), line())
    }

    /** One line for the qualities of a channel: its card says which it plays and how many it stands for, its line neither. */
    @Test
    fun theCardAloneTellsTheQualityAndHowManyTheLineStandsFor() {
        lists = listsOf(samples, channels = { withQualities(it, 11) })
        show()
        assertCursorOn("11 Hexa FHD Ici 11")
        assertCursorOn("3 qualités")
        assertCursorOn("Replay")
        press(Key.DirectionDown)
        settle()
        assertCursorOn("12 Stade Ici 12")
        compose.onNodeWithText("FHD").assertDoesNotExist()
        compose.onNode(hasContentDescription("3 qualités")).assertDoesNotExist()
        val line = compose.onNode(hasText("Hexa") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).fetchSemanticsNode().config
        assertEquals(listOf("11", "Hexa"), line[SemanticsProperties.Text].map { it.text })
        assertEquals(null, line.getOrNull(SemanticsProperties.ContentDescription))
    }

    @Test
    fun theCardTellsWhatIsOnAndWhatFollows() {
        onAir = { flowOf(OnAir("g", onAirNow("Atelier"), listOf(next("La Grande Évasion"), next("Plus tard")))) }
        show()
        assertCursorOn("11 Hexa Atelier puis 21:00 La Grande Évasion")
        compose.onNodeWithText("Plus tard", substring = true).assertDoesNotExist()
        onAir = { flowOf(OnAir("g", onAirNow(null), listOf(next(null)))) }
        show()
        assertCursorOn("11 Hexa Programme sans titre puis 21:00 Programme sans titre")
        onAir = { flowOf(OnAir("g", null, listOf(next("Bientôt")))) }
        show()
        assertCursorOn("puis 21:00 Bientôt")
    }

    /** Nothing moves under the remote when the guide of the channel comes, or has nothing. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theCardHasOneHeightWhateverTheGuideSays() {
        fun card() = compose.onNodeWithTag(LIST_CURSOR_TAG).fetchSemanticsNode().size
        fun name() = compose.onAllNodesWithText("Hexa", useUnmergedTree = true).onFirst().fetchSemanticsNode().positionInRoot
        val shown = listOf<Flow<OnAir>>(
            emptyFlow(), flowOf(OnAir.NOTHING), flowOf(OnAir("g", onAirNow("Atelier"), emptyList())), flowOf(OnAir("g", onAirNow("Atelier"), listOf(next("Suite")))),
        ).map { read ->
            onAir = { read }
            show()
            card() to name()
        }
        assertEquals("$shown", 1, shown.distinct().size)
    }

    /** The remote goes to them and back, and what is beside them stays as it is. */
    @Test
    fun theGroupsAreAlwaysBesideTheChannels() {
        show()
        fun group() = compose.onAllNodes(isSelected() and hasAnyAncestor(hasTestTag(LIST_GROUPS_TAG))).fetchSemanticsNodes().size
        assertEquals(1, group())
        press(Key.DirectionLeft)
        assertEquals(1, group())
        press(Key.DirectionDown)
        press(Key.DirectionCenter)
        assertCursorOn("13 Azur")
        assertEquals(1, group())
        press(Key.DirectionRight)
        assertEquals(1, group())
        lists = listsOf(emptyList())
        compose.waitForIdle()
        press(Key.DirectionLeft)
        assertEquals("a list without a group", 0, group())
    }

    /** By a point, on its line as on its card, live or replayed. */
    @Test
    fun theChannelInTheWindowIsMarked() {
        fun marked() = compose.onAllNodes(hasContentDescription("à l’écran")).fetchSemanticsNodes().map { node -> node.config[SemanticsProperties.Text].take(2).joinToString(" ") { it.text } }
        show()
        assertEquals(emptyList<String>(), marked())
        inWindow = InsetShows(Channel("s", "12"), replayStart = null)
        compose.waitForIdle()
        assertEquals(listOf("12 Stade"), marked())
        inWindow = InsetShows(Channel("s", "11"), replayStart = 5)
        compose.waitForIdle()
        assertEquals(listOf("11 Hexa"), marked())
    }

    /** Leaving the channels moves nothing: the selected one stays a card. */
    @Test
    fun theSelectedChannelStaysACardWhereverTheRemoteIs() {
        lists = listsOf(twenty())
        show(10)
        val before = rows().map { it.size to it.positionInRoot }
        for (key in listOf(Key.DirectionLeft, Key.DirectionRight, Key.DirectionRight)) {
            press(key)
            assertEquals(before, rows().map { it.size to it.positionInRoot })
        }
    }

    @Test
    fun theSearchKeyOpensItFromAnywhereInTheList() {
        show()
        press(Key.Search)
        assertEquals(listOf("search from CHANNELS"), events)
    }

    /** Whatever room a short list leaves under it, and wherever the remote is in it. */
    @Test
    fun theFirstGroupIsNamedOnceAndTheRowsStay() {
        lists = listsOf(samples)
        show(number = 1)
        fun tops(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().map { it.boundsInRoot }.filter { it.left >= CHANNELS_START }.map { it.top }
        val first = tops("Canal Meuse").first()
        repeat(samples.size) {
            assertEquals("at $it", 1, tops("Belgique").size)
            assertEquals("at $it", first, tops("Canal Meuse").first())
            press(Key.DirectionDown)
        }
    }

    /** A number that lost a digit is the one of another channel. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theNumberOfAChannelIsNeverCut() {
        val numbers = listOf(8, 88, 888, 8_888, 88_888, 888_888, 8_888_888)
        lists = listsOf(numbers.map { ListedSample(it, "Channel", "FR", null) })
        for (scale in listOf(1f, 1.15f, 2f)) {
            // On a card and on lines, those of both ends of the list.
            show(number = numbers.first(), textScale = scale)
            assertEquals("at $scale", emptyList<Int>(), numbers.take(4).filter { isCut("$it") })
            show(number = numbers.last(), textScale = scale)
            assertEquals("at $scale", emptyList<Int>(), numbers.takeLast(4).filter { isCut("$it") })
        }
    }

    /** On a clock of 12 hours a time is longer, and differently in each language. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theTimeOfAProgrammeIsNeverCut() {
        for (clock in listOf("12", "24")) {
            Settings.System.putString(ApplicationProvider.getApplicationContext<Application>().contentResolver, Settings.System.TIME_12_24, clock)
            // Of two digits for the hour, before noon and after.
            for (at in listOf(Instant.parse("2026-07-10T08:48:00Z"), Instant.parse("2026-07-10T20:48:00Z"))) {
                time = at
                programmes = { flowOf(listOf(ListedProgramme(at, at + 30.minutes, "Film"))) }
                for (language in TRANSLATED_LANGUAGES) for (scale in listOf(1f, 1.15f, 2f)) {
                    show(textScale = scale, language = language)
                    val start = LocaleFormats(Locale.forLanguageTag(language), is24Hour = clock == "24").time(at)
                    assertFalse("$start in $language at $scale", isCut(start))
                }
            }
        }
    }

    private fun isCut(text: String): Boolean {
        val results = mutableListOf<TextLayoutResult>()
        compose.onAllNodes(hasText(text), useUnmergedTree = true).onLast().performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        return results.single().hasVisualOverflow
    }

    /** Its group alone: nothing of another one shows in the column of the channels. */
    @Test
    fun theListOpensOnTheChannelUnderTheNameOfItsGroup() {
        show()
        compose.onNodeWithTag(CHANNEL_LIST_TAG).assertIsFocused()
        assertCursorOn("11 Hexa")
        assertCursorOn("Ici 11")
        assertShown("Stade")
        listOf("1", "2", "12", "13").forEach { compose.onNode(hasText("Ici $it")).assertDoesNotExist() }
        assertShown("2 chaînes")
        assertEquals("over its channels and among the groups", 2, compose.onAllNodes(hasText("France")).fetchSemanticsNodes().size)
        assertShown("11 · Hexa")
        assertShown("Replay 7 jours")
    }

    @Test
    fun upAndDownGoRoundTheGroupAndShowNothingOfAnother() {
        show()
        press(Key.DirectionDown)
        assertCursorOn("12 Stade")
        press(Key.DirectionDown)
        assertCursorOn("11 Hexa")
        press(Key.DirectionUp)
        assertCursorOn("12 Stade")
        listOf("Canal Meuse", "Arena", "Azur").forEach { compose.onNode(hasText(it)).assertDoesNotExist() }
        press(Key.DirectionLeft)
        assertCursorOn("France 2")
    }

    /** Another group is chosen in their column: it takes the place of the one shown. */
    @Test
    fun anotherGroupTakesThePlaceOfTheOneShown() {
        show()
        press(listOf(Key.DirectionLeft, Key.DirectionUp, Key.DirectionRight))
        assertCursorOn("1 Canal Meuse")
        assertShown("Arena")
        listOf("Hexa", "Stade", "Azur").forEach { compose.onNode(hasText(it)).assertDoesNotExist() }
        // The group of the channel is marked in its column, in each ranking.
        press(Key.DirectionLeft)
        assertCursorOn("Belgique 2")
    }

    @Test
    fun channelPlusAndMinusGoFromGroupToGroup() {
        show()
        press(Key.ChannelUp)
        assertCursorOn("13 Azur")
        press(listOf(Key.ChannelDown, Key.ChannelDown))
        assertCursorOn("1 Canal Meuse")
        press(Key.ChannelDown)
        assertCursorOn("12 Stade")
    }

    @Test
    fun okPlaysTheChannelAndBackClosesFromItsGroup() {
        show()
        press(Key.DirectionCenter)
        press(Key.Back)
        assertCursorOn("France 2")
        assertEquals(listOf("play 11"), events)
        press(Key.Back)
        assertEquals(listOf("play 11", "close"), events)
    }

    /** The zap goes on from its row. */
    @Test
    fun aChannelPlaysInTheGroupItWasChosenIn() {
        show()
        press(listOf(Key.ChannelDown, Key.ChannelDown, Key.DirectionCenter))
        assertEquals(listOf("play 12"), events)
        assertEquals(lists.of(ChannelRanking.COUNTRY).groups.first { it.favourites }.key, playedIn)
    }

    @Test
    fun theGroupsAreReachedOnTheLeftAndLeadBackToTheirFirstChannel() {
        show()
        press(Key.DirectionLeft)
        assertCursorOn("France 2")
        press(Key.DirectionUp)
        assertCursorOn("Belgique 2")
        assertShown("1 · Canal Meuse")
        press(Key.DirectionRight)
        assertCursorOn("1 Canal Meuse")
    }

    @Test
    fun onAChannelTheHelpSaysThreeThings() {
        show()
        assertShown("OK : regarder ici · OK long : menu · Gauche : groupes")
    }

    @Test
    fun leftAndBackGoFurtherUpFromTheColumnAlone() {
        show()
        press(Key.DirectionLeft)
        assertShown("Droite : chaînes · OK long : menu · Gauche : menu principal")
        assertEquals(emptyList<String>(), events)
        press(Key.DirectionLeft)
        assertEquals(listOf("close"), events)
        assertCursorOn("France 2")
        press(Key.DirectionRight)
        assertCursorOn("11 Hexa")
        press(listOf(Key.DirectionLeft, Key.Back))
        assertEquals(listOf("close", "close"), events)
    }

    /** The groups are on the right of the channels: each arrow goes to what it points at. */
    @Test
    fun rightToLeftTheArrowsAreSwapped() {
        show(direction = LayoutDirection.Rtl)
        press(Key.DirectionRight)
        assertCursorOn("France 2")
        assertShown("Gauche : chaînes · OK long : menu · Droite : menu principal")
        press(Key.DirectionLeft)
        assertCursorOn("11 Hexa")
        press(Key.DirectionLeft)
        assertCursorOn("Le Quiz du soir En direct")
        press(listOf(Key.DirectionRight, Key.DirectionRight, Key.DirectionRight))
        assertEquals(listOf("close"), events)
    }

    /** The groups are ranked in the settings: the first of them tops the column, and Up from it goes round to the last. */
    @Test
    fun theFirstGroupTopsTheColumnAndUpGoesRoundToTheLast() {
        show()
        press(listOf(Key.DirectionLeft, Key.DirectionUp, Key.DirectionUp))
        assertCursorOn("Favoris 1")
        compose.onNodeWithTag(CHANNEL_LIST_TAG).performKeyInput { pressKey(Key.DirectionUp) }
        compose.waitForIdle()
        assertCursorOn("LATAM 1")
        press(Key.DirectionDown)
        assertCursorOn("Favoris 1")
        // Held down, it goes up to the first and stays there.
        press(listOf(Key.DirectionDown, Key.DirectionDown))
        compose.onNodeWithTag(CHANNEL_LIST_TAG).performKeyInput { pressKey(Key.DirectionUp, pressDurationMillis = 1_500) }
        compose.waitForIdle()
        assertCursorOn("Favoris 1")
        compose.onAllNodes(hasText("Classer", substring = true)).assertCountEquals(0)
        assertEquals(emptyList<String>(), events)
    }

    /** By theme, the country of a channel is told, as the groups do not. */
    @Test
    fun byThemeALineTellsItsCountry() {
        show(number = 12, ranking = ChannelRanking.THEME)
        assertCursorOn("12 FR Stade")
    }

    /** Above the channels, the group shown is named with its country. */
    @Test
    fun byCountryAndThemeTheHeadingNamesBoth() {
        show(number = 11, ranking = ChannelRanking.COUNTRY_THEME)
        assertShown("France · Autres")
    }

    @Test
    fun theProgrammesSayWhatCanBeSeenAgainAndWhatIsOn() {
        show()
        press(Key.DirectionRight)
        assertCursorOn("Le Quiz du soir En direct")
        assertEquals(2, compose.onAllNodes(hasContentDescription("Revoir")).fetchSemanticsNodes().size)
        assertShown("Programme sans titre")
        press(Key.DirectionUp)
        assertCursorOn("Cuisine Revoir")
        compose.onAllNodesWithText("Revoir").assertCountEquals(0)
        press(listOf(Key.DirectionDown, Key.DirectionCenter))
        assertEquals(listOf("play 11"), events)
        press(Key.Back)
        assertCursorOn("11 Hexa")
        assertEquals("Back leaves the programmes alone", listOf("play 11"), events)
    }

    private fun told() = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)).fetchSemanticsNodes()
        .single { SemanticsProperties.ContentDescription in it.config }.config[SemanticsProperties.ContentDescription].single()

    @Test
    fun okOnAProgrammeToComeSetsItsReminderThenTakesItOff() {
        show()
        press(listOf(Key.DirectionRight, Key.DirectionDown, Key.DirectionCenter))
        assertEquals(listOf("set 11 Les Voisins"), reminders.written)
        assertCursorOn("Les Voisins Rappel mis")
        assertTrue(told().endsWith("Les Voisins, Rappel mis"))
        compose.onAllNodesWithTag(REMINDER_SIGN_TAG, useUnmergedTree = true).assertCountEquals(1)
        assertShown("Rappel mis : Les Voisins, 21:00 – 21:30. Il ne s’affiche que si QorveL est ouverte à ce moment-là.")
        compose.mainClock.advanceTimeBy(7_000)
        assertShown("Rappel mis : Les Voisins, 21:00 – 21:30. Il ne s’affiche que si QorveL est ouverte à ce moment-là.")
        press(Key.DirectionCenter)
        assertEquals("remove 11 Les Voisins", reminders.written.last())
        assertShown("Rappel retiré : Les Voisins")
        compose.onAllNodesWithText("Rappel mis").assertCountEquals(0)
        compose.onAllNodesWithTag(REMINDER_SIGN_TAG, useUnmergedTree = true).assertCountEquals(0)
        assertEquals("the list stays", emptyList<String>(), events)
    }

    /** Over nothing of the list: where the help was, which comes back after it. */
    @Test
    fun whatBecameOfAReminderIsToldInThePlaceOfTheHelp() {
        show()
        press(listOf(Key.DirectionRight, Key.DirectionDown))
        val help = "OK : revoir, regarder ou rappel · Gauche : chaînes"
        val place = compose.onNodeWithText(help).getUnclippedBoundsInRoot()
        press(Key.DirectionCenter)
        compose.onAllNodesWithText(help).assertCountEquals(0)
        val told = compose.onNodeWithText("Rappel mis : Les Voisins", substring = true).assertIsDisplayed().getUnclippedBoundsInRoot()
        assertEquals("$told at $place", place.left to place.bottom, told.left to told.bottom)
        compose.mainClock.advanceTimeBy(8_500)
        compose.waitForIdle()
        compose.onNodeWithText(help).assertIsDisplayed()
        press(Key.DirectionCenter)
        assertShown("Rappel retiré : Les Voisins")
        press(Key.DirectionUp)
        compose.onAllNodesWithText("Rappel retiré : Les Voisins").assertCountEquals(0)
        compose.onAllNodesWithText(help).assertCountEquals(1)
    }

    /** What the guide changed is told beside it, and what it lost keeps its line. */
    @Test
    fun whatBecameOfTheProgrammeOfAReminderIsTold() {
        val hexa = Channel("s", "11")
        reminders.all.value = listOf(
            reminderOf(hexa, listed(19, 49, "Les Voisins"), ReminderState.MOVED), reminderOf(hexa, listed(49, 79, null), ReminderState.REPLACED),
            reminderOf(hexa, listed(95, 125, "Magazine perdu"), ReminderState.GONE), reminderOf(hexa, listed(-40, -20, "Perdu hier"), ReminderState.GONE),
            reminderOf(Channel("s", "12"), listed(100, 125, "D’ailleurs"), ReminderState.GONE),
        )
        show()
        press(listOf(Key.DirectionRight, Key.DirectionDown))
        assertCursorOn("Les Voisins Heure changée")
        assertTrue(told().endsWith("Les Voisins, Rappel mis, Heure changée"))
        press(Key.DirectionDown)
        assertCursorOn("Programme sans titre Programme changé")
        press(Key.DirectionDown)
        assertCursorOn("22:16 Magazine perdu Plus au guide")
        compose.onAllNodesWithTag(REMINDER_SIGN_TAG, useUnmergedTree = true).assertCountEquals(3)
        listOf("Perdu hier", "D’ailleurs").forEach { compose.onNodeWithText(it).assertDoesNotExist() }
        press(Key.DirectionCenter)
        assertEquals(listOf("remove 11 Magazine perdu"), reminders.written)
        compose.onNodeWithText("Magazine perdu").assertDoesNotExist()
    }

    @Test
    fun aChannelWithoutReplaySaysSo() {
        show(number = 12)
        press(listOf(Key.DirectionRight, Key.DirectionUp))
        assertCursorOn("Cuisine Pas de replay")
        assertShown("Sans replay")
        press(Key.DirectionCenter)
        assertEquals(emptyList<String>(), events)
        compose.onAllNodes(hasContentDescription("Revoir")).assertCountEquals(0)
        assertCursorOn("Cuisine")
    }

    /** Its title alone is faded: the time and the tag are small and grey already. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun whatIsSaidOfAProgrammeThatIsOverIsReadable() {
        show(number = 12)
        val pixels = compose.onAllNodes(isRoot()).onFirst().captureToImage().toPixelMap()
        val tag = compose.onAllNodesWithText("Pas de replay", useUnmergedTree = true).onFirst().fetchSemanticsNode().boundsInRoot
        val drawn = (tag.top.toInt() until tag.bottom.toInt()).flatMap { y -> (tag.left.toInt() until tag.right.toInt()).map { x -> pixels[x, y] } }
        val best = drawn.maxOf { contrastRatio(it, CadranColors.Night) }
        assertTrue("$best", best >= 4.5)
    }

    @Test
    fun okOnWhatCanBeSeenAgainAsksForItInItsGroup() {
        show()
        press(listOf(Key.DirectionRight, Key.DirectionUp))
        assertCursorOn("Cuisine Revoir")
        assertShown("OK : revoir, regarder ou rappel · Gauche : chaînes")
        press(Key.DirectionCenter)
        assertEquals(listOf("replay 11 Cuisine -1h"), events)
        assertEquals(lists.of(ChannelRanking.COUNTRY).groups.single { Channel("s", "11") in it.channels }.key, playedIn)
    }

    @Test
    fun aChannelWithoutAGuideSaysSoAndRightStaysOnIt() {
        show(number = 1)
        assertShown("Aucun programme dans le guide")
        press(Key.DirectionRight)
        assertCursorOn("1 Canal Meuse")
    }

    @Test
    fun programmesNotReadYetAreNotSaidToBeNone() {
        programmes = { emptyFlow() }
        show()
        compose.onNodeWithText("Aucun programme dans le guide").assertDoesNotExist()
        press(listOf(Key.DirectionRight, Key.DirectionLeft))
        assertCursorOn("11 Hexa")
    }

    /** The cursor follows the time as long as no programme was chosen. */
    @Test
    fun theNextProgrammeTakesTheCursorAtItsTime() {
        show()
        press(Key.DirectionRight)
        time += 20.minutes
        compose.mainClock.advanceTimeBy(6_000)
        compose.waitForIdle()
        assertCursorOn("Les Voisins En direct")
        assertEquals(3, compose.onAllNodes(hasContentDescription("Revoir")).fetchSemanticsNodes().size)
    }

    @Test
    fun aNewListShowsUnderTheCursorWhichStays() {
        show()
        lists = listsOf(listOf(ListedSample(7, "Nova", "FR", null), ListedSample(8, "Aube", "BE", null)) + samples.map { if (it.number == 11) ListedSample(11, "Hexa HD", "FR", null) else it })
        compose.waitForIdle()
        assertCursorOn("11 Hexa HD")
        press(Key.DirectionUp)
        assertCursorOn("7 Nova")

        // Its channel gone, it is near its place.
        lists = listsOf(samples)
        compose.waitForIdle()
        press(Key.DirectionDown)
        assertTrue(cursor(), listOf("Hexa", "Arena", "Stade").any { it in cursor() })
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun aNewListBringsTheNewLogosWithoutAKey() {
        inMemory = listOf("old", "new").associate { checkNotNull(Logo.of("http://logo.invalid/$it")) to ImageBitmap(4, 4) }
        fun assertPictures(count: Int) = assertEquals(count, compose.onAllNodesWithTag(LOGO_PICTURE_TAG, useUnmergedTree = true).fetchSemanticsNodes().size)
        logos = { if (it.key == "12") "http://logo.invalid/old" else null }
        show()
        assertPictures(1)

        logos = { if (it.key == "11" || it.key == "12") "http://logo.invalid/new" else null }
        lists = listsOf(samples, favourites = listOf(12))
        settle()
        // Number 12 is now among the favourites too: its country is the group still shown, and number 11 heads the programmes.
        assertPictures(3)
    }

    /** The loader of the former level is closed: it would give nothing any more. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun aNewLevelBringsItsOwnLogosWithoutAKey() {
        fun pictures() = compose.onAllNodesWithTag(LOGO_PICTURE_TAG, useUnmergedTree = true).fetchSemanticsNodes().size
        logos = { if (it.key == "11") "http://logo.invalid/11" else null }
        show()
        assertEquals(0, pictures())

        inMemory = mapOf(checkNotNull(Logo.of("http://logo.invalid/11")) to ImageBitmap(4, 4))
        level.value = RenderLevel.LIGHT
        settle()
        assertEquals("in its row and above its programmes", 2, pictures())
    }

    @Test
    fun anEmptyGroupAndAnEmptyListAreSaid() {
        lists = listsOf(samples, personal = mapOf("Soir" to emptyList()))
        show(number = 1)
        compose.onNode(hasText("Aucune chaîne dans ce groupe")).assertDoesNotExist()
        press(listOf(Key.DirectionLeft, Key.DirectionUp))
        assertCursorOn("Soir 0")
        assertShown("Aucune chaîne dans ce groupe")
        press(Key.DirectionRight)
        assertCursorOn("Soir 0")

        lists = listsOf(emptyList())
        compose.waitForIdle()
        assertShown("Aucune chaîne à afficher")
        press(listOf(Key.DirectionDown, Key.DirectionCenter, Key.ChannelUp))
        assertEquals(emptyList<String>(), events)
    }

    @Test
    fun channelsLeftOutAreSaid() {
        show(skipped = 2)
        assertShown("2 chaînes ignorées, car leurs données sont trop longues")
    }

    /** Under a country and a theme, the countries are folded: the remote goes from one to the next, then into one for its themes alone. */
    @Test
    fun theCountriesAreFoldedAndOpenedOneAtATime() {
        show(number = 1, ranking = ChannelRanking.COUNTRY_THEME)
        // By what is told as the remote moves, and by the line itself.
        fun assertTold(text: String) = assertTrue(text, compose.onAllNodes(hasContentDescription(text)).fetchSemanticsNodes().isNotEmpty())
        fun themes() = compose.onAllNodes(hasText("Sport"), useUnmergedTree = true).fetchSemanticsNodes().size
        press(Key.DirectionLeft)
        assertCursorOn("Autres 1")
        assertTold("Autres, 1 chaîne")
        assertShown("Droite : chaînes · OK long : menu · Gauche : pays")
        press(Key.DirectionLeft)
        assertCursorOn("Belgique 2")
        assertTold("Belgique, 2 thèmes, 2 chaînes")
        compose.onNodeWithTag(LIST_CURSOR_TAG).assert(hasContentDescription("Belgique, 2 thèmes, 2 chaînes"))
        assertShown("Droite : thèmes · OK long : menu · Gauche : menu principal")
        assertEquals("no theme shows", 0, themes())
        press(Key.DirectionDown)
        assertCursorOn("France 2")
        assertEquals("nor any of Belgium", 0, themes())
        // The channels of the theme the remote would enter.
        assertShown("France · Sport")
        press(Key.DirectionRight)
        assertCursorOn("Sport 1")
        assertTold("Sport, 1 chaîne")
        assertShown("France")
        // The country open is told by its name alone.
        assertTold("France")
        assertShown("Autres")
        compose.onNodeWithText("Belgique").assertExists()
        press(Key.Back)
        assertCursorOn("France 2")
        assertEquals(emptyList<String>(), events)
        press(Key.Back)
        assertEquals(listOf("close"), events)
    }

    /** Opened in the theme of its channel, its country open; Left reaches the theme. */
    @Test
    fun theListOpensInTheCountryOfItsChannel() {
        show(number = 12, ranking = ChannelRanking.COUNTRY_THEME)
        assertCursorOn("12 Stade")
        press(Key.DirectionLeft)
        assertCursorOn("Sport 1")
        compose.onNodeWithText("France").assertExists()
        compose.onNodeWithText("Belgique").assertExists()
        assertEquals("the themes of France alone", 1, compose.onAllNodes(hasText("Autres")).fetchSemanticsNodes().size)
    }

    /** The focus of the system stays on the list: what the remote reaches is told by itself. */
    @Test
    fun whatTheRemoteReachesIsReadAloud() {
        show()
        fun assertTold(text: String) = compose.onNode(hasContentDescription(text)).assertExists()
        assertTold("11 Hexa, Ici 11, jusqu’à 21:00")
        onAir = { flowOf(OnAir("g", onAirNow("Atelier"), listOf(next("La suite")))) }
        // The channel at once, what it shows once the remote rests.
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(CHANNEL_LIST_TAG).performKeyInput { pressKey(Key.DirectionDown, pressDurationMillis = 0) }
        compose.mainClock.advanceTimeBy(50)
        assertTold("12 Stade")
        compose.mainClock.autoAdvance = true
        settle()
        assertTold("12 Stade, Atelier, jusqu’à 21:00, puis La suite")
        press(Key.DirectionLeft)
        assertTold("France")
        press(Key.DirectionRight)
        assertTold("12 Stade, Atelier, jusqu’à 21:00, puis La suite")
        press(Key.Back)
        assertTold("France")
        press(listOf(Key.DirectionRight, Key.DirectionRight))
        settle()
        assertTold("${LocaleFormats(Locale.FRENCH, is24Hour = true).time(SAMPLE_TIME - 11.minutes)} Le Quiz du soir, En direct")
    }

    /** On the lines, the card, the name above the programmes and the window, and for who listens; the room it had goes with it. */
    @Test
    fun aProfileThatWantsNoNumberSeesNoneAndHearsNone() {
        show()
        val before = nameStart()
        lists = listsOf(samples, favourites = listOf(12), showsNumbers = false)
        compose.waitForIdle()
        assertCursorOn("Hexa Ici 11")
        assertTrue("the names come nearer to the start: $before, ${nameStart()}", nameStart() <= before - 29f)
        compose.onNode(hasContentDescription("Hexa, Ici 11, jusqu’à 21:00")).assertExists()
        onAir = { flowOf(OnAir("g", onAirNow("Atelier"), emptyList())) }
        show()
        press(Key.DirectionDown)
        settle()
        compose.onNode(hasContentDescription("Stade, Atelier, jusqu’à 21:00")).assertExists()
        assertEquals("the lines, the name above the programmes", emptyList<Int>(), listOf(11, 12, 13).filter { compose.said(it) })
        lists = listsOf(samples, favourites = listOf(12))
        compose.waitForIdle()
        assertTrue("back at once", compose.said(12))
    }

    private fun nameStart() = compose.onNodeWithText("Stade", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.left

    private companion object {
        /** When a programme from eleven minutes ago to nineteen minutes from now is on. */
        const val ON_NOW = "20:30 – 21:00"

        /** Where the column of the channels starts, in pixels of this screen. */
        const val CHANNELS_START = 28f
    }
}
